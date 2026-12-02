package com.kidsafe.monitor.service

import android.accessibilityservice.AccessibilityService
import android.app.admin.DeviceAdminReceiver
import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.view.accessibility.AccessibilityEvent
import android.widget.Toast
import com.kidsafe.monitor.UsageCollector
import com.kidsafe.monitor.data.local.AppDatabase
import com.kidsafe.monitor.ui.BlockedAppActivity
import java.util.Calendar
import kotlinx.coroutines.*
import org.json.JSONObject

class KidSafeDeviceAdminReceiver : DeviceAdminReceiver() {
    override fun onEnabled(context: Context, intent: Intent) {
        super.onEnabled(context, intent)
        Toast.makeText(context, "KidSafe protection enabled with guardian authority", Toast.LENGTH_SHORT).show()
    }

    override fun onDisableRequested(context: Context, intent: Intent): CharSequence {
        return "Disabling device administrator will stop parental monitoring protection. Enter guardian password to proceed."
    }
}

class KidSafeAccessibilityService : AccessibilityService() {

    private val serviceExceptionHandler = CoroutineExceptionHandler { _, _ -> }
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO + serviceExceptionHandler)
    private var monitorJob: Job? = null
    @Volatile
    private var lastForegroundPackage: String = ""
    @Volatile
    private var lastBlockedLaunchAt: Long = 0L
    @Volatile
    private var lastOverlimitSyncAt: Long = 0L

    private fun isIgnoredPackage(packageName: String): Boolean {
        return UsageCollector.isProtectedEssentialPackage(applicationContext, packageName)
    }

    private fun isWithinScheduleWindow(startStr: String?, endStr: String?): Boolean {
        if (startStr.isNullOrBlank() || endStr.isNullOrBlank()) return false
        return try {
            val sParts = startStr.trim().split(":")
            val eParts = endStr.trim().split(":")
            if (sParts.size != 2 || eParts.size != 2) return false
            val startMin = sParts[0].toInt() * 60 + sParts[1].toInt()
            val endMin = eParts[0].toInt() * 60 + eParts[1].toInt()
            val cal = Calendar.getInstance()
            val nowMin = cal.get(Calendar.HOUR_OF_DAY) * 60 + cal.get(Calendar.MINUTE)
            if (startMin == endMin) return false
            if (startMin < endMin) {
                nowMin in startMin until endMin
            } else {
                // Overnight schedule (e.g. 22:00 to 07:00)
                nowMin >= startMin || nowMin < endMin
            }
        } catch (_: Exception) {
            false
        }
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        serviceScope.launch {
            try {
                MonitorManager.schedulePeriodicSync(applicationContext)
                MonitorManager.scheduleBackgroundHeartbeat(applicationContext)
                MonitorManager.syncLimitsFromServer(applicationContext)
                if (MonitorManager.isConsentGranted(applicationContext)) {
                    MonitorManager.performSync(applicationContext)
                }
            } catch (_: Throwable) {}
        }
        if (monitorJob?.isActive == true) return
        // Watch active foreground app every 10s so overlimit, remote Lock, and background sync work reliably
        monitorJob = serviceScope.launch {
            var lastHeartbeatEnsureAt = 0L
            while (isActive) {
                delay(10_000L)
                try {
                    val now = System.currentTimeMillis()
                    if (now - lastHeartbeatEnsureAt >= 120_000L) {
                        lastHeartbeatEnsureAt = now
                        MonitorManager.scheduleBackgroundHeartbeat(applicationContext)
                    }
                    val pm = getSystemService(Context.POWER_SERVICE) as? PowerManager
                    val isInteractive = pm?.isInteractive ?: false
                    if (isInteractive) {
                        val remoteSync = MonitorManager.shouldSyncRemote(applicationContext)
                        val syncAge = now - MonitorManager.lastSyncSuccessAt
                        if (MonitorManager.isConsentGranted(applicationContext) && (syncAge >= 45_000L || remoteSync)) {
                            MonitorManager.performSync(applicationContext)
                        } else {
                            val limitAge = now - MonitorManager.lastLimitsSyncAt
                            if (limitAge >= 15_000L || remoteSync) {
                                MonitorManager.syncLimitsFromServer(applicationContext)
                            }
                        }
                        val pkg = lastForegroundPackage
                        if (pkg.isNotBlank() && !isIgnoredPackage(pkg)) {
                            checkAndEnforce(pkg)
                        }
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Throwable) {}
            }
        }
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        try {
            if (event?.eventType != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) return
            val packageName = event.packageName?.toString() ?: return
            if (packageName == applicationContext.packageName ||
                packageName.contains("launcher", ignoreCase = true) ||
                packageName == "com.miui.home"
            ) {
                lastForegroundPackage = ""
                return
            }
            if (isIgnoredPackage(packageName)) return

            lastForegroundPackage = packageName
            serviceScope.launch {
                try {
                    checkAndEnforce(packageName)
                    if (MonitorManager.isConsentGranted(applicationContext) &&
                        System.currentTimeMillis() - MonitorManager.lastSyncSuccessAt >= 45_000L
                    ) {
                        MonitorManager.performSync(applicationContext)
                    }
                } catch (_: Throwable) {}
            }
        } catch (_: Throwable) {}
    }

    private suspend fun checkAndEnforce(packageName: String) {
        try {
        if (isIgnoredPackage(packageName)) return
        val db = AppDatabase.getInstance(applicationContext)
        var limit = db.activityDao().getAppLimit(packageName)
        if (limit == null && System.currentTimeMillis() - MonitorManager.lastLimitsSyncAt >= 10_000L) {
            MonitorManager.syncLimitsFromServer(applicationContext)
            limit = db.activityDao().getAppLimit(packageName)
        }
        limit ?: return

        val now = System.currentTimeMillis()
        val isTimeLockActive = limit.lockUntil > now
        val isScheduleActive = isWithinScheduleWindow(limit.scheduleStart, limit.scheduleEnd)

        if (!limit.isBlocked && !isTimeLockActive && !isScheduleActive && !MonitorManager.isConsentGranted(applicationContext)) return

        val prefs = applicationContext.getSharedPreferences("kidsafe_prefs", Context.MODE_PRIVATE)
        val tempUnlockUntil = prefs.getLong("temp_unlock_$packageName", 0L)
        if (now < tempUnlockUntil) {
            return
        }

        var usedMs = if (limit.dailyLimitMinutes > 0 && UsageCollector.granted(applicationContext)) {
            UsageCollector.getPackageUsageTodayMs(applicationContext, packageName)
        } else {
            0L
        }
        if (usedMs == 0L && limit.dailyLimitMinutes > 0) {
            // Fallback to today's cached Room report if UsageStats returned 0 transiently
            try {
                val cached = db.activityDao().getReport(UsageCollector.dayString())
                if (cached != null) {
                    val apps = JSONObject(cached.payloadJson).optJSONArray("apps")
                    if (apps != null) {
                        for (i in 0 until apps.length()) {
                            val a = apps.getJSONObject(i)
                            if (a.optString("package") == packageName) {
                                usedMs = a.optLong("durationMs", 0L)
                                break
                            }
                        }
                    }
                }
            } catch (_: Exception) {}
        }

        val usedMins = (usedMs / 60_000L).toInt()
        val isOverlimit = limit.dailyLimitMinutes > 0 && usedMs >= limit.dailyLimitMinutes * 60_000L

        if (!limit.isBlocked && !isTimeLockActive && !isScheduleActive && !isOverlimit) return

        val reason = when {
            limit.isBlocked -> "locked"
            isTimeLockActive -> "timelock"
            isScheduleActive -> "schedule"
            else -> "overlimit"
        }
        val lockRemainingMins = if (isTimeLockActive) {
            kotlin.math.max(1, ((limit.lockUntil - now + 59_999L) / 60_000L).toInt())
        } else {
            0
        }
        val scheduleWindow = if (isScheduleActive && !limit.scheduleStart.isNullOrBlank() && !limit.scheduleEnd.isNullOrBlank()) {
            "${limit.scheduleStart} – ${limit.scheduleEnd}"
        } else {
            ""
        }

        if (now - lastBlockedLaunchAt < 1200L) return
        lastBlockedLaunchAt = now

        if (isOverlimit && now - lastOverlimitSyncAt > 60_000L) {
            lastOverlimitSyncAt = now
            MonitorManager.syncNow(applicationContext)
        }

        lastForegroundPackage = ""
        withContext(Dispatchers.Main) {
            performGlobalAction(GLOBAL_ACTION_HOME)
            Handler(Looper.getMainLooper()).postDelayed({
                try {
                    val blockIntent = Intent(applicationContext, BlockedAppActivity::class.java).apply {
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                        putExtra(BlockedAppActivity.EXTRA_PACKAGE, packageName)
                        putExtra(BlockedAppActivity.EXTRA_APP_NAME, limit.appName.ifBlank { packageName })
                        putExtra(BlockedAppActivity.EXTRA_REASON, reason)
                        putExtra(BlockedAppActivity.EXTRA_USED_MINS, usedMins)
                        putExtra(BlockedAppActivity.EXTRA_LIMIT_MINS, limit.dailyLimitMinutes)
                        putExtra(BlockedAppActivity.EXTRA_LOCK_REMAINING_MINS, lockRemainingMins)
                        putExtra(BlockedAppActivity.EXTRA_SCHEDULE_WINDOW, scheduleWindow)
                    }
                    startActivity(blockIntent)
                } catch (_: Exception) {
                    Toast.makeText(
                        applicationContext,
                        "${limit.appName.ifBlank { packageName }} is locked by Parent",
                        Toast.LENGTH_SHORT
                    ).show()
                }
            }, 120L)
        }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {}
    }

    override fun onInterrupt() {}

    override fun onDestroy() {
        monitorJob?.cancel()
        serviceScope.cancel()
        super.onDestroy()
    }
}
