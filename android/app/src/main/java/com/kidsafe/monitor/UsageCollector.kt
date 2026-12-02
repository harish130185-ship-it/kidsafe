package com.kidsafe.monitor

import android.app.AppOpsManager
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Process
import com.kidsafe.monitor.data.remote.InstalledAppInfo
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import org.json.JSONArray
import org.json.JSONObject

object UsageCollector {
    private val dateFmt = SimpleDateFormat("yyyy-MM-dd", Locale.US)

    @Synchronized 
    fun dayString(ms: Long = System.currentTimeMillis()): String = dateFmt.format(Date(ms))

    fun granted(context: Context): Boolean {
        val ops = context.getSystemService(Context.APP_OPS_SERVICE) as AppOpsManager
        return ops.checkOpNoThrow(
            AppOpsManager.OPSTR_GET_USAGE_STATS,
            Process.myUid(),
            context.packageName
        ) == AppOpsManager.MODE_ALLOWED
    }

    fun getAppMetadata(context: Context, packageName: String): Pair<String, String> {
        val pm = context.packageManager
        val cleanName = try {
            val appInfo = pm.getApplicationInfo(packageName, 0)
            pm.getApplicationLabel(appInfo).toString()
        } catch (_: Exception) {
            val split = packageName.split(".")
            split.lastOrNull()?.replaceFirstChar { it.uppercase() } ?: packageName
        }

        val lower = packageName.toLowerCase(Locale.US)
        val category = when {
            lower.contains("youtube") || lower.contains("netflix") || lower.contains("video") || lower.contains("music") || lower.contains("spotify") -> "Entertainment"
            lower.contains("khan") || lower.contains("duolingo") || lower.contains("school") || lower.contains("edu") || lower.contains("learn") -> "Education"
            lower.contains("game") || lower.contains("roblox") || lower.contains("minecraft") || lower.contains("play") -> "Games"
            lower.contains("whatsapp") || lower.contains("instagram") || lower.contains("facebook") || lower.contains("snapchat") || lower.contains("chat") || lower.contains("social") -> "Social"
            lower.contains("chrome") || lower.contains("browser") || lower.contains("drive") || lower.contains("docs") || lower.contains("office") -> "Productivity"
            lower.startsWith("com.android.") || lower.startsWith("com.google.android.apps.nexuslauncher") -> "System"
            else -> "Other"
        }

        return Pair(cleanName, category)
    }

    fun collect(context: Context, start: Long, end: Long): JSONObject {
        val usm = context.getSystemService(Context.USAGE_STATS_SERVICE) as UsageStatsManager
        val event = UsageEvents.Event()
        val events = usm.queryEvents(start, end)

        val opened = mutableMapOf<String, Long>()
        val totals = mutableMapOf<String, Long>()
        val timeline = JSONArray()
        var unlocks = 0

        while (events.hasNextEvent()) {
            events.getNextEvent(event)
            val pkg = event.packageName ?: continue

            // Filter out system UI noise
            if (pkg == "com.android.systemui") continue

            val t = event.timeStamp.coerceIn(start, end)
            val (name, category) = getAppMetadata(context, pkg)

            when (event.eventType) {
                UsageEvents.Event.ACTIVITY_RESUMED -> {
                    if (!opened.containsKey(pkg)) opened[pkg] = t
                    if (timeline.length() < 2000) {
                        timeline.put(
                            JSONObject()
                                .put("id", "evt-$t-${pkg.hashCode()}")
                                .put("time", t)
                                .put("event", "opened")
                                .put("package", pkg)
                                .put("name", name)
                                .put("category", category)
                                .put("confidence", "high")
                                .put("source", "UsageStats")
                        )
                    }
                }
                UsageEvents.Event.ACTIVITY_PAUSED, UsageEvents.Event.ACTIVITY_STOPPED -> {
                    val began = opened.remove(pkg)
                    val duration = if (began != null) (t - began).coerceAtLeast(0L) else 0L
                    if (began != null) {
                        totals[pkg] = (totals[pkg] ?: 0L) + duration
                    }
                    if (timeline.length() < 2000) {
                        timeline.put(
                            JSONObject()
                                .put("id", "evt-$t-${pkg.hashCode()}")
                                .put("time", t)
                                .put("event", "closed")
                                .put("package", pkg)
                                .put("name", name)
                                .put("durationMs", duration)
                                .put("category", category)
                                .put("confidence", "high")
                                .put("source", "UsageStats")
                        )
                    }
                }
                UsageEvents.Event.KEYGUARD_HIDDEN -> {
                    unlocks++
                    if (timeline.length() < 2000) {
                        timeline.put(
                            JSONObject()
                                .put("id", "evt-unlock-$t")
                                .put("time", t)
                                .put("event", "screen_unlocked")
                                .put("package", "system.device")
                                .put("name", "Screen Unlocked")
                                .put("category", "System")
                                .put("confidence", "high")
                                .put("source", "UsageStats")
                        )
                    }
                }
            }
        }

        // Close any app still in foreground at snapshot end
        for ((pkg, began) in opened) {
            totals[pkg] = (totals[pkg] ?: 0L) + (end - began).coerceAtLeast(0L)
        }

        val apps = JSONArray()
        var totalScreenTimeMs = 0L
        totals.entries.sortedByDescending { it.value }.forEach { (pkg, millis) ->
            totalScreenTimeMs += millis
            val (name, category) = getAppMetadata(context, pkg)
            apps.put(
                JSONObject()
                    .put("package", pkg)
                    .put("name", name)
                    .put("category", category)
                    .put("durationMs", millis)
            )
        }

        return JSONObject()
            .put("day", dayString(start))
            .put("generatedAt", System.currentTimeMillis())
            .put("totalScreenTimeMs", totalScreenTimeMs)
            .put("screenUnlocksApprox", unlocks)
            .put("apps", apps)
            .put("timeline", timeline)
            .put("note", "Transparent parental activity metrics. No private communications, keystrokes or camera data logged.")
    }

    fun collectToday(context: Context): JSONObject {
        val c = Calendar.getInstance().apply {
            set(Calendar.HOUR_OF_DAY, 0)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }
        return collect(context, c.timeInMillis, System.currentTimeMillis())
    }

    fun getPackageUsageTodayMs(context: Context, targetPkg: String): Long {
        if (!granted(context) || targetPkg.isBlank()) return 0L
        return try {
            val c = Calendar.getInstance().apply {
                set(Calendar.HOUR_OF_DAY, 0)
                set(Calendar.MINUTE, 0)
                set(Calendar.SECOND, 0)
                set(Calendar.MILLISECOND, 0)
            }
            val start = c.timeInMillis
            val end = System.currentTimeMillis()
            val usm = context.getSystemService(Context.USAGE_STATS_SERVICE) as UsageStatsManager
            val events = usm.queryEvents(start, end)
            val event = UsageEvents.Event()
            var began: Long? = null
            var total = 0L

            while (events.hasNextEvent()) {
                events.getNextEvent(event)
                if (event.packageName != targetPkg) continue
                val t = event.timeStamp.coerceIn(start, end)
                when (event.eventType) {
                    UsageEvents.Event.ACTIVITY_RESUMED -> if (began == null) began = t
                    UsageEvents.Event.ACTIVITY_PAUSED, UsageEvents.Event.ACTIVITY_STOPPED -> {
                        if (began != null) {
                            total += (t - began).coerceAtLeast(0L)
                            began = null
                        }
                    }
                }
            }
            if (began != null) {
                total += (end - began).coerceAtLeast(0L)
            }
            total
        } catch (_: Exception) {
            0L
        }
    }

    private val protectedExactPackages = setOf(
        "net.one97.paytm",
        "com.phonepe.app",
        "com.google.android.apps.nbu.paisa.user",
        "in.org.npci.upiapp",
        "com.dreamplug.androidapp",
        "com.axis.mobile",
        "com.sbi.lotusintouch",
        "com.sbi.SBIFreedomPlus",
        "com.snapwork.hdfc",
        "com.csam.icici.bank.imobile",
        "com.msf.kbank.mobile",
        "com.bankofbaroda.mconnect",
        "com.fss.pnbpsp",
        "com.android.dialer",
        "com.google.android.dialer",
        "com.vivo.dialer",
        "com.samsung.android.dialer",
        "com.android.phone",
        "com.android.contacts",
        "com.google.android.contacts",
        "com.android.emergency",
        "com.android.settings",
        "com.android.systemui",
        "com.google.android.inputmethod.latin",
        "com.google.android.packageinstaller",
        "com.android.packageinstaller",
        "com.miui.home"
    )

    fun isProtectedEssentialPackage(context: Context, packageName: String): Boolean {
        val pkg = packageName.trim()
        val lower = pkg.lowercase(Locale.US)
        if (lower.isBlank() || lower == context.packageName.lowercase(Locale.US)) return true
        if (protectedExactPackages.contains(lower)) return true
        if (lower.startsWith("com.android.systemui") || lower.contains("launcher") || lower.contains("inputmethod")) return true
        if (lower.contains(".paytm") || lower.contains("phonepe") || lower.contains("paisa.user") || lower.contains("npci.upi")) return true
        if (lower.contains("hdfc") || lower.contains("icici") || lower.contains("axis.mobile") || lower.contains("lotusintouch")) return true
        if (lower.contains("dialer") || lower.contains("emergency")) return true
        return false
    }

    fun collectInstalledLauncherApps(context: Context): List<InstalledAppInfo> {
        return try {
            val pm = context.packageManager
            val launcherIntent = Intent(Intent.ACTION_MAIN).apply {
                addCategory(Intent.CATEGORY_LAUNCHER)
            }
            val resolved = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.queryIntentActivities(launcherIntent, PackageManager.ResolveInfoFlags.of(0L))
            } else {
                @Suppress("DEPRECATION")
                pm.queryIntentActivities(launcherIntent, 0)
            }
            val seen = LinkedHashMap<String, InstalledAppInfo>()
            for (ri in resolved) {
                val pkg = ri.activityInfo?.packageName ?: continue
                if (seen.containsKey(pkg) || isProtectedEssentialPackage(context, pkg)) continue
                val (label, cat) = getAppMetadata(context, pkg)
                seen[pkg] = InstalledAppInfo(
                    packageName = pkg,
                    name = label,
                    category = cat
                )
            }
            seen.values.sortedBy { it.name.lowercase(Locale.US) }.take(250)
        } catch (_: Exception) {
            emptyList()
        }
    }
}
