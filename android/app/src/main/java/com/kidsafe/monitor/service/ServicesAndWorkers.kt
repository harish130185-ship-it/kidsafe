package com.kidsafe.monitor.service

import android.Manifest
import android.app.ActivityManager
import android.app.AlarmManager
import android.app.admin.DevicePolicyManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.net.Uri
import android.os.BatteryManager
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.provider.Settings
import android.text.TextUtils
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import androidx.work.*
import com.kidsafe.monitor.MainActivity
import com.kidsafe.monitor.UsageCollector
import com.kidsafe.monitor.data.local.AppDatabase
import com.kidsafe.monitor.data.local.DailyReportEntity
import com.kidsafe.monitor.data.local.SecurePrefs
import com.kidsafe.monitor.data.local.TimelineEventEntity
import com.kidsafe.monitor.data.remote.*
import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.*

enum class SyncOutcome {
    SUCCESS,
    RETRY,
    PERMANENT_FAILURE
}

object MonitorManager {
    private const val CHANNEL_ID = "kidsafe_persistent_monitoring"
    private const val NOTIFICATION_ID = 2001
    private const val ALARM_REQUEST_CODE = 2002
    private const val WORK_NAME = "kidsafe_periodic_sync_work"
    internal const val FOREGROUND_NOTIFICATION_ID = NOTIFICATION_ID

    private val syncInFlight = AtomicBoolean(false)
    private val backgroundScope = CoroutineScope(
        SupervisorJob() + Dispatchers.IO + CoroutineExceptionHandler { _, _ -> }
    )
    @Volatile
    internal var lastSyncSuccessAt: Long = 0L
    @Volatile
    internal var lastLimitsSyncAt: Long = 0L

    fun isDeviceRevoked(context: Context): Boolean {
        return context.getSharedPreferences("kidsafe_prefs", Context.MODE_PRIVATE)
            .getBoolean("device_revoked", false)
    }

    fun isDeviceConnected(context: Context): Boolean {
        val prefs = context.getSharedPreferences("kidsafe_prefs", Context.MODE_PRIVATE)
        val token = SecurePrefs.getSecret(context, "device_token").trim()
        val childId = prefs.getString("child_id", "")?.trim() ?: ""
        return token.isNotBlank() && childId.isNotBlank() && !prefs.getBoolean("device_revoked", false)
    }

    private fun setDeviceRevoked(context: Context, revoked: Boolean) {
        context.getSharedPreferences("kidsafe_prefs", Context.MODE_PRIVATE)
            .edit()
            .putBoolean("device_revoked", revoked)
            .apply()
    }

    fun isBatteryOptimizationIgnored(context: Context): Boolean {
        return try {
            val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return true
            pm.isIgnoringBatteryOptimizations(context.packageName)
        } catch (_: Exception) {
            true
        }
    }

    fun isBackgroundRestricted(context: Context): Boolean {
        return try {
            val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager ?: return false
            am.isBackgroundRestricted
        } catch (_: Exception) {
            false
        }
    }

    fun isBatteryStepSatisfied(context: Context): Boolean {
        if (isBatteryOptimizationIgnored(context)) return true
        val prefs = context.getSharedPreferences("kidsafe_prefs", Context.MODE_PRIVATE)
        return prefs.getBoolean("battery_step_confirmed", false) && !isBackgroundRestricted(context)
    }

    fun openUsageAccessSettings(context: Context) {
        val targeted = Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS).apply {
            data = Uri.fromParts("package", context.packageName, null)
            flags = Intent.FLAG_ACTIVITY_NEW_TASK
        }
        try {
            if (targeted.resolveActivity(context.packageManager) != null) {
                context.startActivity(targeted)
                return
            }
        } catch (_: Exception) {}
        try {
            context.startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK
            })
        } catch (_: Exception) {
            openAppInfoSettings(context)
        }
    }

    fun openAccessibilitySettings(context: Context) {
        try {
            context.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK
            })
        } catch (_: Exception) {
            openAppInfoSettings(context)
        }
    }

    fun openOverlaySettings(context: Context) {
        try {
            context.startActivity(
                Intent(
                    Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    Uri.parse("package:${context.packageName}")
                ).apply { flags = Intent.FLAG_ACTIVITY_NEW_TASK }
            )
        } catch (_: Exception) {
            try {
                context.startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION).apply {
                    flags = Intent.FLAG_ACTIVITY_NEW_TASK
                })
            } catch (_: Exception) {
                openAppInfoSettings(context)
            }
        }
    }

    fun suggestedDailyLimitForAge(age: Int): Int {
        return when {
            age <= 7 -> 60
            age <= 12 -> 120
            else -> 180
        }
    }

    fun sha256(text: String): String {
        val md = MessageDigest.getInstance("SHA-256")
        return md.digest(text.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }
    }

    private fun getOrCreateAppGuid(context: Context): String {
        val prefs = context.getSharedPreferences("kidsafe_prefs", Context.MODE_PRIVATE)
        var appGuid = prefs.getString("app_guid", null)
        if (appGuid == null) {
            appGuid = UUID.randomUUID().toString()
            prefs.edit().putString("app_guid", appGuid).apply()
        }
        return appGuid
    }

    private fun getCurrentBatteryPercent(context: Context): Int? {
        val bm = context.getSystemService(Context.BATTERY_SERVICE) as? BatteryManager
        val bat = bm?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY) ?: -1
        return if (bat in 1..100) bat else null
    }

    private fun persistLinkedChild(
        context: Context,
        cleanUrl: String,
        body: ClaimPairingResponse
    ): Pair<Boolean, String> {
        val token = body.deviceToken?.trim().orEmpty()
        val cId = body.childId?.trim().orEmpty()
        val cName = body.childName?.trim().orEmpty().ifBlank { "Child" }
        val cAge = body.childAge ?: 0
        if (token.isBlank() || cId.isBlank()) {
            return Pair(false, "Invalid pairing response from server")
        }

        val prefs = context.getSharedPreferences("kidsafe_prefs", Context.MODE_PRIVATE)
        val editor = prefs.edit()
            .putString("server_url", cleanUrl)
            .putString("child_id", cId)
            .putString("child_name", cName)
            .putString("device_mode", "child")
            .putBoolean("device_revoked", false)
        if (cAge in 3..18) {
            editor.putInt("child_age", cAge)
        }
        editor.apply()

        SecurePrefs.putSecret(context, "device_token", token)
        syncNow(context)
        return Pair(true, "Linked with $cName!")
    }

    suspend fun claimPairingCode(
        context: Context,
        rawServerUrl: String,
        pairingCode: String
    ): Pair<Boolean, String> = withContext(Dispatchers.IO) {
        val code = pairingCode.trim()
        if (code.length < 4) {
            return@withContext Pair(false, "Please enter a valid pairing code")
        }
        val cleanUrl = rawServerUrl.trim().trimEnd('/').ifBlank { "https://kidsafe.railplus.in" }
        if (!cleanUrl.startsWith("https://")) {
            return@withContext Pair(false, "Server URL must use HTTPS (https://...)")
        }

        try {
            val resp = ApiClient.create(cleanUrl).claimPairing(
                ClaimPairingRequest(
                    pairingCode = code,
                    deviceName = "${Build.MANUFACTURER} ${Build.MODEL}",
                    deviceModel = Build.MODEL,
                    androidVersion = Build.VERSION.RELEASE,
                    appGuid = getOrCreateAppGuid(context),
                    batteryLevel = getCurrentBatteryPercent(context)
                )
            )
            if (resp.isSuccessful && resp.body()?.ok == true) {
                persistLinkedChild(context, cleanUrl, resp.body()!!)
            } else {
                Pair(false, resp.body()?.error ?: "Invalid or expired pairing code")
            }
        } catch (e: Exception) {
            Pair(false, "Connection failed: ${e.message ?: "Network error"}")
        }
    }

    suspend fun linkDeviceDirectly(
        context: Context,
        rawServerUrl: String,
        parentSessionToken: String,
        childId: String? = null,
        childName: String? = null,
        childAge: Int? = null,
        dailyLimitMinutes: Int? = null
    ): Pair<Boolean, String> = withContext(Dispatchers.IO) {
        val cleanUrl = rawServerUrl.trim().trimEnd('/').ifBlank { "https://kidsafe.railplus.in" }
        if (!cleanUrl.startsWith("https://")) {
            return@withContext Pair(false, "Server URL must use HTTPS (https://...)")
        }
        val authToken = parentSessionToken.trim()
        if (authToken.isBlank()) {
            return@withContext Pair(false, "Parent sign-in required")
        }

        try {
            val resp = ApiClient.create(cleanUrl).linkDirect(
                "Bearer $authToken",
                DirectLinkRequest(
                    childId = childId,
                    childName = childName?.trim(),
                    childAge = childAge,
                    dailyLimitMinutes = dailyLimitMinutes,
                    deviceName = "${Build.MANUFACTURER} ${Build.MODEL}",
                    deviceModel = Build.MODEL,
                    androidVersion = Build.VERSION.RELEASE,
                    appGuid = getOrCreateAppGuid(context),
                    batteryLevel = getCurrentBatteryPercent(context)
                )
            )
            if (resp.isSuccessful && resp.body()?.ok == true) {
                persistLinkedChild(context, cleanUrl, resp.body()!!)
            } else {
                Pair(false, resp.body()?.error ?: "Unable to link child device (${resp.code()})")
            }
        } catch (e: Exception) {
            Pair(false, "Connection failed: ${e.message ?: "Network error"}")
        }
    }

    fun openAppInfoSettings(context: Context) {
        try {
            context.startActivity(
                Intent(
                    Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.parse("package:${context.packageName}")
                ).apply { flags = Intent.FLAG_ACTIVITY_NEW_TASK }
            )
        } catch (_: Exception) {
            openBatteryOptimizationList(context)
        }
    }

    fun openBatteryUnrestrictedSettings(context: Context) {
        // Direct App Battery Usage screen (Android 12+ / Vivo Funtouch 5.0 AdvancedPowerUsageDetailActivity)
        val detailIntent = Intent("android.settings.VIEW_ADVANCED_POWER_USAGE_DETAIL").apply {
            data = Uri.fromParts("package", context.packageName, null)
            flags = Intent.FLAG_ACTIVITY_NEW_TASK
        }
        try {
            if (detailIntent.resolveActivity(context.packageManager) != null) {
                context.startActivity(detailIntent)
                return
            }
        } catch (_: Exception) {}
        openBatteryOptimizationList(context)
    }

    fun openBatteryOptimizationList(context: Context) {
        try {
            context.startActivity(
                Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS).apply {
                    flags = Intent.FLAG_ACTIVITY_NEW_TASK
                }
            )
        } catch (_: Exception) {
            openAppInfoSettings(context)
        }
    }

    fun hasOemAutostartSetting(context: Context): Boolean {
        val m = (Build.MANUFACTURER ?: "").lowercase()
        return m.contains("xiaomi") || m.contains("redmi") || m.contains("poco") ||
            m.contains("oppo") || m.contains("realme") || m.contains("vivo") ||
            m.contains("iqoo") || m.contains("oneplus") || m.contains("huawei") ||
            m.contains("honor") || m.contains("tecno") || m.contains("infinix") || m.contains("itel")
    }

    fun openOemAutostartSettings(context: Context) {
        val candidates = listOf(
            Intent().setComponent(ComponentName("com.miui.securitycenter", "com.miui.permcenter.autostart.AutoStartManagementActivity")),
            Intent().setComponent(ComponentName("com.coloros.safecenter", "com.coloros.safecenter.permission.startup.StartupAppListActivity")),
            Intent().setComponent(ComponentName("com.oplus.safecenter", "com.oplus.safecenter.permission.startup.StartupAppListActivity")),
            Intent().setComponent(ComponentName("com.coloros.safecenter", "com.coloros.safecenter.startupapp.StartupAppListActivity")),
            Intent().setComponent(ComponentName("com.iqoo.secure", "com.iqoo.secure.ui.phoneoptimize.AddWhiteListActivity")),
            Intent().setComponent(ComponentName("com.iqoo.secure", "com.iqoo.secure.ui.phoneoptimize.BgStartUpManager")),
            Intent().setComponent(ComponentName("com.vivo.permissionmanager", "com.vivo.permissionmanager.activity.BgStartUpManagerActivity")),
            Intent().setComponent(ComponentName("com.vivo.imanager", "com.iqoo.secure.MainGuideActivity")),
            Intent().setComponent(ComponentName("com.huawei.systemmanager", "com.huawei.systemmanager.startupmgr.ui.StartupNormalAppListActivity"))
        )
        for (intent in candidates) {
            try {
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                if (context.packageManager.resolveActivity(intent, PackageManager.MATCH_DEFAULT_ONLY) != null) {
                    context.startActivity(intent)
                    return
                }
            } catch (_: Exception) {}
        }
        openBatteryOptimizationList(context)
    }

    fun isAccessibilityServiceEnabled(context: Context): Boolean {
        return try {
            val enabledServices = Settings.Secure.getString(
                context.contentResolver,
                Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
            ) ?: return false
            val expected = ComponentName(context, KidSafeAccessibilityService::class.java)
            val splitter = TextUtils.SimpleStringSplitter(':')
            splitter.setString(enabledServices)
            while (splitter.hasNext()) {
                val comp = ComponentName.unflattenFromString(splitter.next())
                if (comp == expected) return true
            }
            false
        } catch (_: Exception) {
            false
        }
    }

    fun isDeviceAdminEnabled(context: Context): Boolean {
        return try {
            val dpm = context.getSystemService(Context.DEVICE_POLICY_SERVICE) as? DevicePolicyManager
                ?: return false
            dpm.isAdminActive(ComponentName(context, KidSafeDeviceAdminReceiver::class.java))
        } catch (_: Exception) {
            false
        }
    }

    fun openDeviceAdminActivation(context: Context) {
        try {
            val adminComponent = ComponentName(context, KidSafeDeviceAdminReceiver::class.java)
            val intent = Intent(DevicePolicyManager.ACTION_ADD_DEVICE_ADMIN).apply {
                putExtra(DevicePolicyManager.EXTRA_DEVICE_ADMIN, adminComponent)
                putExtra(
                    DevicePolicyManager.EXTRA_ADD_EXPLANATION,
                    "Optional KidSafe Uninstall Guard (Dedicated Child Phone Only). Prevents uninstalling KidSafe or disabling protection without Parent MPIN / Password."
                )
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
        } catch (_: Exception) {
            openAppInfoSettings(context)
        }
    }

    fun setLocalPreventUninstall(context: Context, enabled: Boolean) {
        context.getSharedPreferences("kidsafe_prefs", Context.MODE_PRIVATE)
            .edit()
            .putBoolean("prevent_uninstall", enabled)
            .apply()
    }

    fun isUninstallProtectionActive(context: Context): Boolean {
        val prefs = context.getSharedPreferences("kidsafe_prefs", Context.MODE_PRIVATE)
        return prefs.getBoolean("prevent_uninstall", false)
    }

    fun hasLocalMpin(context: Context): Boolean {
        val prefs = context.getSharedPreferences("kidsafe_prefs", Context.MODE_PRIVATE)
        if (!prefs.getBoolean("parent_mpin_enabled", false)) return false
        val salt = SecurePrefs.getSecret(context, "parent_mpin_salt").trim()
        val hash = SecurePrefs.getSecret(context, "parent_mpin_hash").trim()
        return salt.isNotBlank() && hash.isNotBlank()
    }

    fun saveLocalMpinFromPlain(context: Context, plainMpin: String) {
        val clean = plainMpin.trim()
        if (!Regex("^\\d{4,6}$").matches(clean)) return
        val salt = UUID.randomUUID().toString().replace("-", "").take(16)
        val hash = sha256("$salt:$clean")
        saveSyncedMpin(context, true, salt, hash)
    }

    fun saveSyncedMpin(context: Context, enabled: Boolean, salt: String?, hash: String?) {
        val prefs = context.getSharedPreferences("kidsafe_prefs", Context.MODE_PRIVATE)
        if (enabled && !salt.isNullOrBlank() && !hash.isNullOrBlank()) {
            prefs.edit().putBoolean("parent_mpin_enabled", true).apply()
            SecurePrefs.putSecret(context, "parent_mpin_salt", salt.trim())
            SecurePrefs.putSecret(context, "parent_mpin_hash", hash.trim())
        } else {
            clearLocalMpin(context)
        }
    }

    fun clearLocalMpin(context: Context) {
        context.getSharedPreferences("kidsafe_prefs", Context.MODE_PRIVATE)
            .edit()
            .putBoolean("parent_mpin_enabled", false)
            .apply()
        SecurePrefs.putSecret(context, "parent_mpin_salt", "")
        SecurePrefs.putSecret(context, "parent_mpin_hash", "")
    }

    fun verifyLocalMpin(context: Context, pin: String): Boolean {
        val clean = pin.trim()
        if (!Regex("^\\d{4,6}$").matches(clean)) return false
        val prefs = context.getSharedPreferences("kidsafe_prefs", Context.MODE_PRIVATE)
        if (!prefs.getBoolean("parent_mpin_enabled", false)) return false
        val salt = SecurePrefs.getSecret(context, "parent_mpin_salt").trim()
        val hash = SecurePrefs.getSecret(context, "parent_mpin_hash").trim()
        if (salt.isBlank() || hash.isBlank()) return false
        return sha256("$salt:$clean").equals(hash, ignoreCase = true)
    }

    suspend fun applyRemoteLimitsToLocalDb(
        context: Context,
        remoteLimits: List<RemoteLimitItem>,
        serverTime: Long = 0L
    ) {
        val localNow = System.currentTimeMillis()
        val serverOffset = if (serverTime > 0L) (localNow - serverTime) else 0L
        val limitsEntities = remoteLimits
            .filter { !UsageCollector.isProtectedEssentialPackage(context, it.packageName) }
            .map {
                val adjustedLockUntil = if (it.lockUntil > 0L) (it.lockUntil + serverOffset).coerceAtLeast(0L) else 0L
                com.kidsafe.monitor.data.local.AppLimitEntity(
                    packageName = it.packageName,
                    appName = it.name,
                    category = it.category,
                    dailyLimitMinutes = it.dailyLimitMinutes.coerceAtLeast(0),
                    isBlocked = it.isBlocked,
                    lockUntil = adjustedLockUntil,
                    scheduleStart = it.scheduleStart,
                    scheduleEnd = it.scheduleEnd
                )
            }
        AppDatabase.getInstance(context).activityDao().replaceAppLimits(limitsEntities)
    }

    fun isConsentGranted(context: Context): Boolean {
        return context.getSharedPreferences("kidsafe_prefs", Context.MODE_PRIVATE)
            .getBoolean("guardian_consent_granted", false)
    }

    fun setConsentGranted(context: Context, granted: Boolean) {
        context.getSharedPreferences("kidsafe_prefs", Context.MODE_PRIVATE)
            .edit()
            .putBoolean("guardian_consent_granted", granted)
            .apply()

        if (granted) {
            showPersistentNotification(context)
            schedulePeriodicSync(context)
            scheduleBackgroundHeartbeat(context)
            syncNow(context)
        } else {
            stopMonitoring(context)
        }
    }

    fun buildMonitoringNotification(context: Context): Notification {
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "KidSafe Activity Monitoring",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Shows ongoing transparency status for parental screen time monitoring."
                setShowBadge(false)
            }
            nm.createNotificationChannel(channel)
        }

        val launchIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        val pendingIntent = PendingIntent.getActivity(
            context,
            0,
            launchIntent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        return NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_menu_info_details)
            .setContentTitle("KidSafe Monitoring is Active")
            .setContentText("App usage is synced in background for parent dashboard.")
            .setOngoing(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setContentIntent(pendingIntent)
            .build()
    }

    fun showPersistentNotification(context: Context) {
        if (!isConsentGranted(context)) return

        val notification = buildMonitoringNotification(context)

        try {
            val svcIntent = Intent(context, KidSafeMonitoringService::class.java)
            ContextCompat.startForegroundService(context, svcIntent)
            return
        } catch (_: Exception) {}

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            return
        }

        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.notify(NOTIFICATION_ID, notification)
    }

    fun schedulePeriodicSync(context: Context) {
        if (!isConsentGranted(context)) return

        val constraints = Constraints.Builder()
            .setRequiredNetworkType(NetworkType.CONNECTED)
            .build()

        val syncRequest = PeriodicWorkRequestBuilder<KidSafeSyncWorker>(15, TimeUnit.MINUTES)
            .setConstraints(constraints)
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 1, TimeUnit.MINUTES)
            .build()

        WorkManager.getInstance(context).enqueueUniquePeriodicWork(
            WORK_NAME,
            ExistingPeriodicWorkPolicy.KEEP,
            syncRequest
        )
    }

    fun scheduleBackgroundHeartbeat(context: Context, delayMs: Long = 120_000L) {
        if (!isConsentGranted(context) && !isAccessibilityServiceEnabled(context)) return
        try {
            val am = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
            val alarmIntent = Intent(context, SyncAlarmReceiver::class.java)
            val pi = PendingIntent.getBroadcast(
                context,
                ALARM_REQUEST_CODE,
                alarmIntent,
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            )
            val triggerAt = System.currentTimeMillis() + delayMs.coerceAtLeast(5_000L)
            am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, pi)
        } catch (_: Exception) {}
    }

    fun cancelBackgroundHeartbeat(context: Context) {
        try {
            val am = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
            val pi = PendingIntent.getBroadcast(
                context,
                ALARM_REQUEST_CODE,
                Intent(context, SyncAlarmReceiver::class.java),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_NO_CREATE
            )
            if (pi != null) {
                am.cancel(pi)
                pi.cancel()
            }
        } catch (_: Exception) {}
    }

    fun syncNow(context: Context) {
        if (!isConsentGranted(context) && !isAccessibilityServiceEnabled(context)) return

        backgroundScope.launch {
            performSync(context.applicationContext)
        }

        val constraints = Constraints.Builder()
            .setRequiredNetworkType(NetworkType.CONNECTED)
            .build()

        val oneTimeRequest = OneTimeWorkRequestBuilder<KidSafeSyncWorker>()
            .setConstraints(constraints)
            .setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
            .build()

        WorkManager.getInstance(context).enqueueUniqueWork(
            "kidsafe_instant_sync_work",
            ExistingWorkPolicy.REPLACE,
            oneTimeRequest
        )
    }

    fun stopMonitoring(context: Context) {
        WorkManager.getInstance(context).cancelUniqueWork(WORK_NAME)
        cancelBackgroundHeartbeat(context)
        try {
            context.stopService(Intent(context, KidSafeMonitoringService::class.java))
        } catch (_: Exception) {}
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.cancel(NOTIFICATION_ID)
    }

    suspend fun shouldSyncRemote(context: Context): Boolean {
        return withContext(Dispatchers.IO) {
            try {
                val prefs = context.getSharedPreferences("kidsafe_prefs", Context.MODE_PRIVATE)
                val rawUrl = prefs.getString("server_url", "https://kidsafe.railplus.in")?.trim()?.trimEnd('/') ?: "https://kidsafe.railplus.in"
                val serverUrl = if (rawUrl.isBlank()) "https://kidsafe.railplus.in" else rawUrl
                val deviceToken = SecurePrefs.getSecret(context, "device_token").trim()
                val childId = prefs.getString("child_id", "")?.trim() ?: ""

                if (deviceToken.isBlank() || childId.isBlank() || !serverUrl.startsWith("https://")) {
                    return@withContext false
                }

                val resp = ApiClient.create(serverUrl).pingDevice("Bearer $deviceToken")
                if (resp.code() == 401) {
                    setDeviceRevoked(context, true)
                    return@withContext false
                }
                if (resp.isSuccessful) {
                    setDeviceRevoked(context, false)
                    return@withContext resp.body()?.shouldSyncNow == true
                }
                false
            } catch (_: Exception) {
                false
            }
        }
    }

    suspend fun syncLimitsFromServer(context: Context): Boolean = withContext(Dispatchers.IO) {
        try {
            val prefs = context.getSharedPreferences("kidsafe_prefs", Context.MODE_PRIVATE)
            val rawUrl = prefs.getString("server_url", "https://kidsafe.railplus.in")?.trim()?.trimEnd('/') ?: "https://kidsafe.railplus.in"
            val serverUrl = if (rawUrl.isBlank()) "https://kidsafe.railplus.in" else rawUrl
            val deviceToken = SecurePrefs.getSecret(context, "device_token").trim()
            val childId = prefs.getString("child_id", "")?.trim() ?: ""
            if (deviceToken.isBlank() || childId.isBlank() || !serverUrl.startsWith("https://")) {
                return@withContext false
            }

            val limitsRes = ApiClient.create(serverUrl).fetchLimits("Bearer $deviceToken", childId)
            if (limitsRes.code() == 401) {
                setDeviceRevoked(context, true)
                return@withContext false
            }
            if (limitsRes.isSuccessful && limitsRes.body() != null) {
                setDeviceRevoked(context, false)
                val resBody = limitsRes.body()!!
                setLocalPreventUninstall(context, resBody.preventUninstall)
                saveSyncedMpin(context, resBody.mpinEnabled, resBody.mpinSalt, resBody.mpinHash)
                applyRemoteLimitsToLocalDb(context, resBody.limits, resBody.serverTime)
                lastLimitsSyncAt = System.currentTimeMillis()
                true
            } else {
                false
            }
        } catch (_: Exception) {
            false
        }
    }

    suspend fun performSync(context: Context): SyncOutcome = withContext(Dispatchers.IO) {
        val consent = isConsentGranted(context)
        val usageGranted = UsageCollector.granted(context)
        if (!consent || !usageGranted) {
            if (consent || isAccessibilityServiceEnabled(context)) {
                syncLimitsFromServer(context)
            }
            return@withContext SyncOutcome.SUCCESS
        }
        if (!syncInFlight.compareAndSet(false, true)) {
            return@withContext SyncOutcome.SUCCESS
        }

        try {
            // 1. Collect real UsageStats
            val todayReport = UsageCollector.collectToday(context)
            val day = todayReport.getString("day")
            val rawUnlocks = todayReport.getInt("screenUnlocksApprox")
            val rawScreenTime = todayReport.optLong("totalScreenTimeMs", 0L)

            // 2. Cache in Room Database with Lock/Idle Preservation
            val db = AppDatabase.getInstance(context)
            val cachedReport = db.activityDao().getReport(day)

            var activeReportJson = todayReport
            var finalScreenTime = rawScreenTime
            var finalUnlocks = rawUnlocks

            if (rawScreenTime == 0L && cachedReport != null && cachedReport.totalScreenTimeMs > 0L) {
                try {
                    activeReportJson = org.json.JSONObject(cachedReport.payloadJson)
                    finalScreenTime = cachedReport.totalScreenTimeMs
                    finalUnlocks = Math.max(rawUnlocks, cachedReport.screenUnlocksApprox)
                } catch (_: Exception) {}
            } else {
                val entity = DailyReportEntity(
                    day = day,
                    totalScreenTimeMs = finalScreenTime,
                    screenUnlocksApprox = finalUnlocks,
                    payloadJson = activeReportJson.toString(),
                    updatedAt = System.currentTimeMillis()
                )
                db.activityDao().insertReport(entity)
            }

            // Cache timeline events
            val timelineArray = activeReportJson.optJSONArray("timeline") ?: org.json.JSONArray()
            val timelineList = mutableListOf<TimelineEventEntity>()
            for (i in 0 until timelineArray.length()) {
                val obj = timelineArray.getJSONObject(i)
                timelineList.add(
                    TimelineEventEntity(
                        id = obj.optString("id", "$day-$i"),
                        day = day,
                        packageName = obj.getString("package"),
                        appName = obj.optString("name", obj.getString("package")),
                        eventType = obj.getString("event"),
                        timestamp = obj.getLong("time"),
                        durationMs = obj.optLong("durationMs", 0L),
                        category = obj.optString("category", "Other"),
                        confidence = obj.optString("confidence", "high"),
                        source = obj.optString("source", "UsageStats")
                    )
                )
            }
            if (timelineList.isNotEmpty()) {
                db.activityDao().insertTimelineEvents(timelineList)
            }

            // 3. Sync to Backend
            val prefs = context.getSharedPreferences("kidsafe_prefs", Context.MODE_PRIVATE)
            val rawUrl = prefs.getString("server_url", "https://kidsafe.railplus.in")?.trim()?.trimEnd('/') ?: "https://kidsafe.railplus.in"
            val serverUrl = if (rawUrl.isBlank()) "https://kidsafe.railplus.in" else rawUrl

            val deviceToken = SecurePrefs.getSecret(context, "device_token").trim()
            val childId = prefs.getString("child_id", "")?.trim() ?: ""

            if (deviceToken.isNotBlank() && childId.isNotBlank() && serverUrl.startsWith("https://")) {
                val api = ApiClient.create(serverUrl)

                val bm = context.getSystemService(Context.BATTERY_SERVICE) as? BatteryManager
                val cap = bm?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY) ?: -1
                val batteryLevel = if (cap in 1..100) cap else {
                    val bFilter = IntentFilter(Intent.ACTION_BATTERY_CHANGED)
                    val bIntent = context.registerReceiver(null, bFilter)
                    val level = bIntent?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
                    val scale = bIntent?.getIntExtra(BatteryManager.EXTRA_SCALE, -1) ?: -1
                    if (level >= 0 && scale > 0) ((level / scale.toFloat()) * 100).toInt().coerceIn(1, 100) else 75
                }

                val appsArray = activeReportJson.optJSONArray("apps") ?: org.json.JSONArray()
                val remoteApps = mutableListOf<RemoteAppUsage>()
                for (i in 0 until appsArray.length()) {
                    val a = appsArray.getJSONObject(i)
                    remoteApps.add(
                        RemoteAppUsage(
                            packageName = a.getString("package"),
                            name = a.optString("name", a.getString("package")),
                            category = a.optString("category", "Other"),
                            durationMs = a.getLong("durationMs")
                        )
                    )
                }

                val remoteTimeline = timelineList.map {
                    RemoteTimelineEvent(
                        id = it.id,
                        packageName = it.packageName,
                        name = it.appName,
                        event = it.eventType,
                        time = it.timestamp,
                        durationMs = it.durationMs,
                        category = it.category,
                        confidence = it.confidence,
                        source = it.source
                    )
                }

                val installedApps = UsageCollector.collectInstalledLauncherApps(context)
                val request = SyncReportRequest(
                    childId = childId,
                    day = day,
                    screenUnlocksApprox = finalUnlocks,
                    batteryLevel = batteryLevel,
                    apps = remoteApps,
                    timeline = remoteTimeline,
                    installedApps = installedApps
                )

                val response = api.uploadReport("Bearer $deviceToken", request)
                if (response.code() == 401 || response.code() == 404) {
                    if (response.code() == 401) setDeviceRevoked(context, true)
                    return@withContext SyncOutcome.PERMANENT_FAILURE
                }
                if (!response.isSuccessful) {
                    return@withContext SyncOutcome.RETRY
                }

                setDeviceRevoked(context, false)
                lastSyncSuccessAt = System.currentTimeMillis()

                // Fetch updated limits from backend
                syncLimitsFromServer(context)
            }

            SyncOutcome.SUCCESS
        } catch (e: Exception) {
            e.printStackTrace()
            SyncOutcome.RETRY
        } finally {
            syncInFlight.set(false)
        }
    }
}

class KidSafeMonitoringService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var syncJob: Job? = null
    private var receiverRegistered = false

    private val screenReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            val act = intent?.action ?: return
            if (act == Intent.ACTION_SCREEN_ON || act == Intent.ACTION_USER_PRESENT || act == Intent.ACTION_SCREEN_OFF) {
                serviceScope.launch {
                    MonitorManager.performSync(applicationContext)
                }
            }
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        try {
            val filter = IntentFilter().apply {
                addAction(Intent.ACTION_SCREEN_ON)
                addAction(Intent.ACTION_USER_PRESENT)
                addAction(Intent.ACTION_SCREEN_OFF)
            }
            ContextCompat.registerReceiver(this, screenReceiver, filter, ContextCompat.RECEIVER_EXPORTED)
            receiverRegistered = true
        } catch (_: Exception) {}
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (!MonitorManager.isConsentGranted(this)) {
            stopSelf()
            return START_NOT_STICKY
        }

        val notification = MonitorManager.buildMonitoringNotification(this)
        val serviceType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
        } else {
            0
        }
        ServiceCompat.startForeground(this, MonitorManager.FOREGROUND_NOTIFICATION_ID, notification, serviceType)

        MonitorManager.schedulePeriodicSync(applicationContext)
        MonitorManager.scheduleBackgroundHeartbeat(applicationContext)
        startBackgroundLoop()
        return START_STICKY
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        if (MonitorManager.isConsentGranted(applicationContext)) {
            MonitorManager.scheduleBackgroundHeartbeat(applicationContext, 10_000L)
            MonitorManager.syncNow(applicationContext)
        }
        super.onTaskRemoved(rootIntent)
    }

    private fun startBackgroundLoop() {
        if (syncJob?.isActive == true) return

        syncJob = serviceScope.launch {
            // Immediate sync when service starts
            MonitorManager.performSync(applicationContext)

            var lastIdlePingAt = System.currentTimeMillis()
            while (isActive && MonitorManager.isConsentGranted(applicationContext)) {
                val pm = getSystemService(Context.POWER_SERVICE) as? PowerManager
                val isInteractive = pm?.isInteractive ?: true

                if (isInteractive) {
                    delay(10_000L) // Check every 10s while screen is active
                    val now = System.currentTimeMillis()
                    val age = now - MonitorManager.lastSyncSuccessAt
                    if (age >= 45_000L || MonitorManager.shouldSyncRemote(applicationContext)) {
                        MonitorManager.performSync(applicationContext)
                    }
                } else {
                    delay(15_000L) // Zero-network local wake check while screen is off
                    val now = System.currentTimeMillis()
                    if (now - lastIdlePingAt >= 360_000L) { // Every 6 mins when locked so cloud DB can scale to zero
                        lastIdlePingAt = now
                        if (MonitorManager.shouldSyncRemote(applicationContext)) {
                            MonitorManager.performSync(applicationContext)
                        }
                    }
                }
            }
        }
    }

    override fun onTimeout(startId: Int, fgsType: Int) {
        // Android 15 (API 35) dataSync 6-hour runtime limit safety: schedule alarm & WorkManager before stopping
        MonitorManager.schedulePeriodicSync(applicationContext)
        MonitorManager.scheduleBackgroundHeartbeat(applicationContext, 60_000L)
        stopSelf()
    }

    override fun onDestroy() {
        syncJob?.cancel()
        serviceScope.cancel()
        if (receiverRegistered) {
            try {
                unregisterReceiver(screenReceiver)
            } catch (_: Exception) {}
            receiverRegistered = false
        }
        if (MonitorManager.isConsentGranted(applicationContext)) {
            MonitorManager.scheduleBackgroundHeartbeat(applicationContext, 15_000L)
        }
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        super.onDestroy()
    }
}

class KidSafeSyncWorker(
    context: Context,
    workerParams: WorkerParameters
) : CoroutineWorker(context, workerParams) {

    override suspend fun getForegroundInfo(): ForegroundInfo {
        val notification = MonitorManager.buildMonitoringNotification(applicationContext)
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ForegroundInfo(
                MonitorManager.FOREGROUND_NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
            )
        } else {
            ForegroundInfo(MonitorManager.FOREGROUND_NOTIFICATION_ID, notification)
        }
    }

    override suspend fun doWork(): Result {
        val context = applicationContext
        val hasConsent = MonitorManager.isConsentGranted(context)
        val hasAccess = MonitorManager.isAccessibilityServiceEnabled(context)
        if (!hasConsent && !hasAccess) {
            return Result.success()
        }

        MonitorManager.scheduleBackgroundHeartbeat(context)
        val outcome = MonitorManager.performSync(context)
        if (hasConsent) {
            val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
            if (pm?.isInteractive == true) {
                MonitorManager.showPersistentNotification(context)
            }
        }

        return when (outcome) {
            SyncOutcome.SUCCESS -> Result.success()
            SyncOutcome.RETRY -> Result.retry()
            SyncOutcome.PERMANENT_FAILURE -> Result.failure()
        }
    }
}

class SyncAlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        val appCtx = context.applicationContext
        val hasConsent = MonitorManager.isConsentGranted(appCtx)
        val hasAccess = MonitorManager.isAccessibilityServiceEnabled(appCtx)
        if (!hasConsent && !hasAccess) return

        val pm = appCtx.getSystemService(Context.POWER_SERVICE) as? PowerManager
        val isInteractive = pm?.isInteractive ?: false
        MonitorManager.scheduleBackgroundHeartbeat(
            appCtx,
            if (isInteractive) 120_000L else 360_000L
        )
        if (hasConsent && isInteractive) {
            MonitorManager.showPersistentNotification(appCtx)
        }

        val pendingResult = goAsync()
        CoroutineScope(SupervisorJob() + Dispatchers.IO + CoroutineExceptionHandler { _, _ -> }).launch {
            try {
                withTimeoutOrNull(8_500L) {
                    MonitorManager.performSync(appCtx)
                }
            } catch (_: Throwable) {
            } finally {
                try {
                    pendingResult.finish()
                } catch (_: Exception) {}
            }
        }
    }
}

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val act = intent.action ?: return
        if (act == Intent.ACTION_BOOT_COMPLETED ||
            act == Intent.ACTION_MY_PACKAGE_REPLACED ||
            act == "android.intent.action.QUICKBOOT_POWERON" ||
            act == "com.htc.intent.action.QUICKBOOT_POWERON"
        ) {
            MonitorManager.showPersistentNotification(context)
            MonitorManager.schedulePeriodicSync(context)
            MonitorManager.scheduleBackgroundHeartbeat(context, 15_000L)
            MonitorManager.syncNow(context)
        }
    }
}
