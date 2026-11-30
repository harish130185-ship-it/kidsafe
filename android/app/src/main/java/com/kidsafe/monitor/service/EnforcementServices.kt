package com.kidsafe.monitor.service

import android.accessibilityservice.AccessibilityService
import android.app.admin.DeviceAdminReceiver
import android.content.Context
import android.content.Intent
import android.os.PowerManager
import android.view.accessibility.AccessibilityEvent
import android.widget.Toast
import com.kidsafe.monitor.UsageCollector
import com.kidsafe.monitor.data.local.AppDatabase
import com.kidsafe.monitor.ui.BlockedAppActivity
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

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var monitorJob: Job? = null
    @Volatile
    private var lastForegroundPackage: String = ""
    @Volatile
    private var lastBlockedLaunchAt: Long = 0L
    @Volatile
    private var lastOverlimitSyncAt: Long = 0L

    private fun isIgnoredPackage(packageName: String): Boolean {
        if (packageName == applicationContext.packageName) return true
        if (packageName.startsWith("com.android.systemui")) return true
        if (packageName == "com.google.android.inputmethod.latin") return true
        if (packageName.contains("launcher", ignoreCase = true)) return true
        if (packageName == "com.miui.home") return true
        return false
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        if (monitorJob?.isActive == true) return
        // Watch active foreground app every 10s so overlimit or remote Lock triggers mid-session
        monitorJob = serviceScope.launch {
            while (isActive) {
                delay(10_000L)
                val pm = getSystemService(Context.POWER_SERVICE) as? PowerManager
                val isInteractive = pm?.isInteractive ?: false
                val pkg = lastForegroundPackage
                if (isInteractive && pkg.isNotBlank() && !isIgnoredPackage(pkg)) {
                    checkAndEnforce(pkg)
                }
            }
        }
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event?.eventType != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) return
        val packageName = event.packageName?.toString() ?: return
        if (isIgnoredPackage(packageName)) return

        lastForegroundPackage = packageName
        serviceScope.launch {
            checkAndEnforce(packageName)
        }
    }

    private suspend fun checkAndEnforce(packageName: String) {
        if (!MonitorManager.isConsentGranted(applicationContext)) return
        val db = AppDatabase.getInstance(applicationContext)
        val limit = db.activityDao().getAppLimit(packageName) ?: return

        val prefs = applicationContext.getSharedPreferences("kidsafe_prefs", Context.MODE_PRIVATE)
        val tempUnlockUntil = prefs.getLong("temp_unlock_$packageName", 0L)
        if (System.currentTimeMillis() < tempUnlockUntil) {
            return
        }

        var usedMs = UsageCollector.getPackageUsageTodayMs(applicationContext, packageName)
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

        if (!limit.isBlocked && !isOverlimit) return

        val now = System.currentTimeMillis()
        if (now - lastBlockedLaunchAt < 1200L) return
        lastBlockedLaunchAt = now

        if (isOverlimit && now - lastOverlimitSyncAt > 60_000L) {
            lastOverlimitSyncAt = now
            MonitorManager.syncNow(applicationContext)
        }

        withContext(Dispatchers.Main) {
            val blockIntent = Intent(applicationContext, BlockedAppActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                putExtra(BlockedAppActivity.EXTRA_PACKAGE, packageName)
                putExtra(BlockedAppActivity.EXTRA_APP_NAME, limit.appName.ifBlank { packageName })
                putExtra(BlockedAppActivity.EXTRA_REASON, if (limit.isBlocked) "locked" else "overlimit")
                putExtra(BlockedAppActivity.EXTRA_USED_MINS, usedMins)
                putExtra(BlockedAppActivity.EXTRA_LIMIT_MINS, limit.dailyLimitMinutes)
            }
            startActivity(blockIntent)
        }
    }

    override fun onInterrupt() {}

    override fun onDestroy() {
        monitorJob?.cancel()
        serviceScope.cancel()
        super.onDestroy()
    }
}
