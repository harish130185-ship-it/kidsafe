package com.kidsafe.monitor.ui

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.BatteryManager
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.kidsafe.monitor.UsageCollector
import com.kidsafe.monitor.data.local.AppDatabase
import com.kidsafe.monitor.data.remote.ApiClient
import com.kidsafe.monitor.service.MonitorManager
import com.kidsafe.monitor.ui.theme.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class AppUsageUi(
    val name: String,
    val packageName: String,
    val category: String,
    val durationText: String,
    val limitMinutes: Int? = null,
    val isBlocked: Boolean = false
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ParentDashboardScreen(
    onNavigateTimeline: () -> Unit,
    onNavigateLimits: () -> Unit,
    onSwitchParentMode: () -> Unit = {}
) {
    val context = LocalContext.current
    val coroutineScope = rememberCoroutineScope()
    val prefs = remember { context.getSharedPreferences("kidsafe_prefs", Context.MODE_PRIVATE) }
    val childName = remember { prefs.getString("child_name", "Child") ?: "Child" }

    val currentPInfo = remember {
        try {
            context.packageManager.getPackageInfo(context.packageName, 0)
        } catch (_: Exception) { null }
    }
    val currentVersionName = remember { currentPInfo?.versionName ?: "1.0.5" }
    val currentVersionCode = remember {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            currentPInfo?.longVersionCode?.toInt() ?: 6
        } else {
            @Suppress("DEPRECATION")
            currentPInfo?.versionCode ?: 6
        }
    }

    var isCheckingUpdate by remember { mutableStateOf(false) }
    var isMonitoringActive by remember { mutableStateOf(MonitorManager.isConsentGranted(context)) }
    var hasUsageAccess by remember { mutableStateOf(UsageCollector.granted(context)) }
    var hasAccessibilityAccess by remember { mutableStateOf(MonitorManager.isAccessibilityServiceEnabled(context)) }
    var hasOverlayAccess by remember { mutableStateOf(Settings.canDrawOverlays(context)) }
    var hasBatteryUnrestricted by remember { mutableStateOf(MonitorManager.isBatteryOptimizationIgnored(context)) }
    var hasNotificationPermission by remember {
        mutableStateOf(
            Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
                ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        )
    }
    var setupPromptDismissed by remember { mutableStateOf(false) }
    var batteryLevel by remember { mutableStateOf(85) }
    var screenTimeMs by remember { mutableStateOf(0L) }
    var unlocksCount by remember { mutableStateOf(0) }
    var appUsageList by remember { mutableStateOf<List<AppUsageUi>>(emptyList()) }
    var isDataLoaded by remember { mutableStateOf(false) }

    suspend fun reloadStatsAndSync() {
        withContext(Dispatchers.IO) {
            isMonitoringActive = MonitorManager.isConsentGranted(context)

            // Read actual device battery
            val bm = context.getSystemService(Context.BATTERY_SERVICE) as? BatteryManager
            val bat = bm?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY) ?: -1
            batteryLevel = if (bat in 1..100) bat else {
                val bIntent = context.registerReceiver(null, android.content.IntentFilter(Intent.ACTION_BATTERY_CHANGED))
                val lvl = bIntent?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
                val scl = bIntent?.getIntExtra(BatteryManager.EXTRA_SCALE, -1) ?: -1
                if (lvl >= 0 && scl > 0) ((lvl / scl.toFloat()) * 100).toInt().coerceIn(1, 100) else 80
            }

            // Collect real UsageStats from Android OS
            val db = AppDatabase.getInstance(context)
            val todayReport = try {
                UsageCollector.collectToday(context)
            } catch (_: Exception) { null }

            var finalScreenTime = todayReport?.optLong("totalScreenTimeMs", 0L) ?: 0L
            var finalUnlocks = todayReport?.optInt("screenUnlocksApprox", 0) ?: 0
            val day = todayReport?.optString("day", "") ?: ""

            // Fallback to local Room cache if device is locked / returned 0ms
            if (finalScreenTime == 0L && day.isNotBlank()) {
                val cached = db.activityDao().getReport(day)
                if (cached != null && cached.totalScreenTimeMs > 0L) {
                    finalScreenTime = cached.totalScreenTimeMs
                    finalUnlocks = Math.max(finalUnlocks, cached.screenUnlocksApprox)
                }
            }

            val appsArray = todayReport?.optJSONArray("apps")
            val loadedApps = mutableListOf<AppUsageUi>()
            if (appsArray != null && appsArray.length() > 0) {
                for (i in 0 until appsArray.length()) {
                    val a = appsArray.getJSONObject(i)
                    val durMs = a.optLong("durationMs", 0L)
                    val mins = (durMs / 60000L).toInt()
                    val durText = if (mins >= 60) "${mins / 60}h ${mins % 60}m" else "${mins}m"
                    loadedApps.add(
                        AppUsageUi(
                            name = a.optString("name", a.getString("package")),
                            packageName = a.getString("package"),
                            category = a.optString("category", "App"),
                            durationText = durText
                        )
                    )
                }
            }

            screenTimeMs = finalScreenTime
            unlocksCount = finalUnlocks
            appUsageList = loadedApps
            isDataLoaded = true

            // Trigger immediate background sync & limits refresh
            try {
                MonitorManager.syncLimitsFromServer(context)
                MonitorManager.syncNow(context)
            } catch (_: Exception) {}
        }
    }

    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        hasNotificationPermission = granted || Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU
        prefs.edit().putBoolean("user_accepted_setup_prompt", true).apply()
        if (hasUsageAccess && !MonitorManager.isConsentGranted(context)) {
            MonitorManager.setConsentGranted(context, true)
            isMonitoringActive = true
        }
    }

    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                hasUsageAccess = UsageCollector.granted(context)
                hasAccessibilityAccess = MonitorManager.isAccessibilityServiceEnabled(context)
                hasOverlayAccess = Settings.canDrawOverlays(context)
                hasBatteryUnrestricted = MonitorManager.isBatteryOptimizationIgnored(context)
                hasNotificationPermission = Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
                    ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

                val acceptedPrompt = prefs.getBoolean("user_accepted_setup_prompt", false)
                if ((acceptedPrompt || hasAccessibilityAccess) && hasUsageAccess && !MonitorManager.isConsentGranted(context)) {
                    MonitorManager.setConsentGranted(context, true)
                }
                isMonitoringActive = MonitorManager.isConsentGranted(context)
                coroutineScope.launch {
                    reloadStatsAndSync()
                }
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    LaunchedEffect(Unit) {
        reloadStatsAndSync()
    }

    val totalMins = (screenTimeMs / 60000L).toInt()
    val screenTimeText = if (totalMins >= 60) "${totalMins / 60}h ${totalMins % 60}m" else "${totalMins}m"
    val missingAnyPermission = !hasUsageAccess || !hasAccessibilityAccess || !hasOverlayAccess || !hasBatteryUnrestricted || !hasNotificationPermission || !isMonitoringActive

    if (!setupPromptDismissed && missingAnyPermission) {
        when {
            !hasUsageAccess -> {
                AlertDialog(
                    onDismissRequest = { setupPromptDismissed = true },
                    title = { Text("Enable Usage Access?", fontWeight = FontWeight.Bold, fontSize = 17.sp) },
                    text = {
                        Text(
                            text = "To track daily screen time and enforce app limits (Instagram, YouTube, Facebook), KidSafe needs Android Usage Access.\n\nData stays encrypted for your Parent Dashboard and is never sold or shared.\n\nTap 'Yes, Enable', select KidSafe Activity Monitor, and turn ON Permit usage access.",
                            fontSize = 13.sp,
                            lineHeight = 19.sp
                        )
                    },
                    confirmButton = {
                        Button(
                            onClick = {
                                prefs.edit().putBoolean("user_accepted_setup_prompt", true).apply()
                                context.startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS).apply {
                                    flags = Intent.FLAG_ACTIVITY_NEW_TASK
                                })
                            },
                            colors = ButtonDefaults.buttonColors(containerColor = IndigoPrimary)
                        ) {
                            Text("Yes, Enable")
                        }
                    },
                    dismissButton = {
                        OutlinedButton(onClick = { setupPromptDismissed = true }) {
                            Text("Later")
                        }
                    }
                )
            }
            !hasAccessibilityAccess -> {
                AlertDialog(
                    onDismissRequest = { setupPromptDismissed = true },
                    title = { Text("Enable App Lock Service?", fontWeight = FontWeight.Bold, fontSize = 17.sp) },
                    text = {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(
                                text = "To lock Instagram, YouTube, and Facebook when time runs out or when you tap 'Lock Now' in the Parent Dashboard, please turn ON KidSafe App Blocking.\n\nKidSafe ONLY checks the open app package name — it never reads messages, passwords, or keystrokes.\n\nTap 'Yes, Enable Lock' -> Installed / Downloaded Apps -> KidSafe Activity Monitor -> Turn ON.",
                                fontSize = 13.sp,
                                lineHeight = 19.sp
                            )
                            Text(
                                text = "Toggle grayed out ('Restricted setting')? Open App Info below -> tap top-right menu (⋮) -> Allow restricted settings.",
                                fontSize = 12.sp,
                                color = WarningAmber,
                                fontWeight = FontWeight.Medium
                            )
                            TextButton(
                                onClick = {
                                    context.startActivity(
                                        Intent(
                                            Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                            Uri.parse("package:${context.packageName}")
                                        ).apply { flags = Intent.FLAG_ACTIVITY_NEW_TASK }
                                    )
                                },
                                contentPadding = PaddingValues(0.dp)
                            ) {
                                Text("If Grayed Out: Open App Info", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = IndigoPrimary)
                            }
                        }
                    },
                    confirmButton = {
                        Button(
                            onClick = {
                                prefs.edit().putBoolean("user_accepted_setup_prompt", true).apply()
                                if (hasUsageAccess && !MonitorManager.isConsentGranted(context)) {
                                    MonitorManager.setConsentGranted(context, true)
                                    isMonitoringActive = true
                                }
                                context.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).apply {
                                    flags = Intent.FLAG_ACTIVITY_NEW_TASK
                                })
                            },
                            colors = ButtonDefaults.buttonColors(containerColor = IndigoPrimary)
                        ) {
                            Text("Yes, Enable Lock")
                        }
                    },
                    dismissButton = {
                        OutlinedButton(onClick = { setupPromptDismissed = true }) {
                            Text("Later")
                        }
                    }
                )
            }
            !hasOverlayAccess -> {
                AlertDialog(
                    onDismissRequest = { setupPromptDismissed = true },
                    title = { Text("Allow Lock Screen Overlay?", fontWeight = FontWeight.Bold, fontSize = 17.sp) },
                    text = {
                        Text(
                            text = "Please allow 'Display over other apps' so the KidSafe Lock Screen opens reliably over blocked apps on all phones (Xiaomi, Realme, Vivo, Samsung).\n\nTap 'Yes, Allow Overlay' and turn it ON for KidSafe.",
                            fontSize = 13.sp,
                            lineHeight = 19.sp
                        )
                    },
                    confirmButton = {
                        Button(
                            onClick = {
                                try {
                                    context.startActivity(
                                        Intent(
                                            Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                                            Uri.parse("package:${context.packageName}")
                                        ).apply { flags = Intent.FLAG_ACTIVITY_NEW_TASK }
                                    )
                                } catch (_: Exception) {
                                    context.startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION).apply {
                                        flags = Intent.FLAG_ACTIVITY_NEW_TASK
                                    })
                                }
                            },
                            colors = ButtonDefaults.buttonColors(containerColor = IndigoPrimary)
                        ) {
                            Text("Yes, Allow Overlay")
                        }
                    },
                    dismissButton = {
                        OutlinedButton(onClick = { setupPromptDismissed = true }) {
                            Text("Later")
                        }
                    }
                )
            }
            !hasBatteryUnrestricted -> {
                AlertDialog(
                    onDismissRequest = { setupPromptDismissed = true },
                    title = { Text("Keep Protection Always On?", fontWeight = FontWeight.Bold, fontSize = 17.sp) },
                    text = {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(
                                text = "Without 'Battery: Unrestricted', your phone kills KidSafe when you close the app — which turns OFF App Lock (Accessibility) automatically and stops background Parent sync.\n\nTap 'Yes, Set Unrestricted' -> Battery (or Battery Saver) -> choose 'Unrestricted' / 'No restrictions'.",
                                fontSize = 13.sp,
                                lineHeight = 19.sp
                            )
                            TextButton(
                                onClick = { MonitorManager.openBatteryOptimizationList(context) },
                                contentPadding = PaddingValues(0.dp)
                            ) {
                                Text("Open Battery Optimization List", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = IndigoPrimary)
                            }
                            if (MonitorManager.hasOemAutostartSetting(context)) {
                                TextButton(
                                    onClick = { MonitorManager.openOemAutostartSettings(context) },
                                    contentPadding = PaddingValues(0.dp)
                                ) {
                                    Text("Enable Autostart (Recommended for Xiaomi/Realme/Vivo)", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = WarningAmber)
                                }
                            }
                        }
                    },
                    confirmButton = {
                        Button(
                            onClick = { MonitorManager.openBatteryUnrestrictedSettings(context) },
                            colors = ButtonDefaults.buttonColors(containerColor = IndigoPrimary)
                        ) {
                            Text("Yes, Set Unrestricted")
                        }
                    },
                    dismissButton = {
                        OutlinedButton(onClick = { setupPromptDismissed = true }) {
                            Text("Later")
                        }
                    }
                )
            }
            !hasNotificationPermission -> {
                AlertDialog(
                    onDismissRequest = { setupPromptDismissed = true },
                    title = { Text("Allow Background Notification?", fontWeight = FontWeight.Bold, fontSize = 17.sp) },
                    text = {
                        Text(
                            text = "Allow notifications so KidSafe stays active in the background and receives instant Lock & Refresh commands from your Parent Dashboard.",
                            fontSize = 13.sp,
                            lineHeight = 19.sp
                        )
                    },
                    confirmButton = {
                        Button(
                            onClick = {
                                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                    notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                                }
                            },
                            colors = ButtonDefaults.buttonColors(containerColor = IndigoPrimary)
                        ) {
                            Text("Yes, Allow")
                        }
                    },
                    dismissButton = {
                        OutlinedButton(onClick = { setupPromptDismissed = true }) {
                            Text("Later")
                        }
                    }
                )
            }
            !isMonitoringActive -> {
                AlertDialog(
                    onDismissRequest = { setupPromptDismissed = true },
                    title = { Text("Activate KidSafe Protection?", fontWeight = FontWeight.Bold, fontSize = 17.sp) },
                    text = {
                        Text(
                            text = "All required permissions are granted. Tap 'Yes, Activate' to start background syncing and app limit enforcement now.",
                            fontSize = 13.sp,
                            lineHeight = 19.sp
                        )
                    },
                    confirmButton = {
                        Button(
                            onClick = {
                                prefs.edit().putBoolean("user_accepted_setup_prompt", true).apply()
                                MonitorManager.setConsentGranted(context, true)
                                isMonitoringActive = true
                            },
                            colors = ButtonDefaults.buttonColors(containerColor = SuccessGreen)
                        ) {
                            Text("Yes, Activate")
                        }
                    },
                    dismissButton = {
                        OutlinedButton(onClick = { setupPromptDismissed = true }) {
                            Text("Later")
                        }
                    }
                )
            }
        }
    }

    fun checkAppUpdate() {
        if (isCheckingUpdate) return
        isCheckingUpdate = true
        coroutineScope.launch {
            try {
                val rawUrl = prefs.getString("server_url", "https://kidsafe.railplus.in") ?: "https://kidsafe.railplus.in"
                val serverUrl = if (rawUrl.startsWith("https://")) rawUrl else "https://kidsafe.railplus.in"
                val api = ApiClient.create(serverUrl)
                val resp = api.checkAppVersion()
                if (resp.isSuccessful && resp.body() != null) {
                    val ver = resp.body()!!
                    val isVersionChanged = ver.versionCode > currentVersionCode

                    if (isVersionChanged) {
                        android.widget.Toast.makeText(
                            context,
                            "New update (v${ver.versionName}) available on Google Play!",
                            android.widget.Toast.LENGTH_LONG
                        ).show()
                        val pkg = context.packageName
                        try {
                            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("market://details?id=$pkg")).apply {
                                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                            })
                        } catch (_: Exception) {
                            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://play.google.com/store/apps/details?id=$pkg")).apply {
                                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                            })
                        }
                    } else {
                        android.widget.Toast.makeText(
                            context,
                            "✅ App is up to date (v$currentVersionName)",
                            android.widget.Toast.LENGTH_SHORT
                        ).show()
                    }
                } else {
                    android.widget.Toast.makeText(
                        context,
                        "Unable to check update (${resp.code()})",
                        android.widget.Toast.LENGTH_SHORT
                    ).show()
                }
            } catch (e: Exception) {
                android.widget.Toast.makeText(
                    context,
                    "Update check failed: ${e.message ?: "Network error"}",
                    android.widget.Toast.LENGTH_SHORT
                ).show()
            } finally {
                isCheckingUpdate = false
            }
        }
    }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
        contentPadding = PaddingValues(vertical = 16.dp)
    ) {
        // 1. Header with Device Info & Status Pill
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column {
                    Text(
                        text = "KidSafe Activity Monitor",
                        fontSize = 20.sp,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onBackground
                    )
                    Text(
                        text = "This Device: ${Build.MODEL} • App v$currentVersionName",
                        fontSize = 12.sp,
                        color = MutedText
                    )
                }

                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    IconButton(
                        onClick = {
                            MonitorManager.syncNow(context)
                            android.widget.Toast.makeText(context, "⚡ Syncing live activity to web dashboard...", android.widget.Toast.LENGTH_SHORT).show()
                        }
                    ) {
                        Icon(
                            imageVector = Icons.Default.Refresh,
                            contentDescription = "Sync Now",
                            tint = IndigoPrimary
                        )
                    }

                    Surface(
                        color = if (isMonitoringActive) SuccessGreen.copy(alpha = 0.15f) else DangerRed.copy(alpha = 0.15f),
                        shape = RoundedCornerShape(20.dp)
                    ) {
                        Text(
                            text = if (isMonitoringActive) "● Active" else "● Inactive",
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                            color = if (isMonitoringActive) SuccessGreen else DangerRed
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(12.dp))

            // Dual Action Buttons: Switch to Parent Mode & Check for Update
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Button(
                    onClick = onSwitchParentMode,
                    colors = ButtonDefaults.buttonColors(containerColor = IndigoPrimary),
                    shape = RoundedCornerShape(12.dp),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 10.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(
                        imageVector = Icons.Default.SupervisorAccount,
                        contentDescription = null,
                        modifier = Modifier.size(17.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Parent Mode", fontSize = 13.sp, fontWeight = FontWeight.Bold)
                }

                OutlinedButton(
                    onClick = { checkAppUpdate() },
                    shape = RoundedCornerShape(12.dp),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 10.dp),
                    modifier = Modifier.weight(1f),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = IndigoPrimary),
                    enabled = !isCheckingUpdate
                ) {
                    if (isCheckingUpdate) {
                        CircularProgressIndicator(
                            color = IndigoPrimary,
                            modifier = Modifier.size(16.dp),
                            strokeWidth = 2.dp
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Checking...", fontSize = 13.sp, fontWeight = FontWeight.Bold)
                    } else {
                        Icon(
                            imageVector = Icons.Default.SystemUpdate,
                            contentDescription = null,
                            modifier = Modifier.size(17.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Update App", fontSize = 13.sp, fontWeight = FontWeight.Bold)
                    }
                }
            }
        }

        if (missingAnyPermission) {
            item {
                Card(
                    shape = RoundedCornerShape(16.dp),
                    colors = CardDefaults.cardColors(containerColor = WarningAmber.copy(alpha = 0.14f)),
                    elevation = CardDefaults.cardElevation(0.dp)
                ) {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "Permissions Needed for App Lock",
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 14.sp,
                                    color = MaterialTheme.colorScheme.onBackground
                                )
                                Text(
                                    text = buildString {
                                        append("Usage: ${if (hasUsageAccess) "OK" else "Missing"}")
                                        append(" • Lock: ${if (hasAccessibilityAccess) "OK" else "Off"}")
                                        append(" • Overlay: ${if (hasOverlayAccess) "OK" else "Off"}")
                                        append(" • Battery: ${if (hasBatteryUnrestricted) "Unrestricted" else "Restricted"}")
                                    },
                                    fontSize = 11.sp,
                                    color = MutedText
                                )
                            }
                            Button(
                                onClick = { setupPromptDismissed = false },
                                colors = ButtonDefaults.buttonColors(containerColor = IndigoPrimary),
                                shape = RoundedCornerShape(10.dp),
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp)
                            ) {
                                Text("Enable Now", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                }
            }
        }

        // 2. Real Device Status Card
        item {
            Card(
                shape = RoundedCornerShape(18.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                elevation = CardDefaults.cardElevation(2.dp)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            modifier = Modifier
                                .size(46.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .background(IndigoPrimary),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = childName.take(1).uppercase(),
                                color = Color.White,
                                fontSize = 20.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                        Spacer(modifier = Modifier.width(12.dp))
                        Column {
                            Text(
                                text = "$childName's Phone",
                                fontWeight = FontWeight.Bold,
                                fontSize = 15.sp
                            )
                            Text(
                                text = "${Build.MANUFACTURER} ${Build.MODEL} • 🔋 $batteryLevel%",
                                fontSize = 12.sp,
                                color = MutedText
                            )
                        }
                    }

                    Surface(
                        color = SuccessGreen.copy(alpha = 0.15f),
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Text(
                            text = "Supervised",
                            color = SuccessGreen,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                        )
                    }
                }
            }
        }

        // 3. Real Today's Summary Grid
        item {
            Text(
                text = "Today's Summary",
                fontSize = 16.sp,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onBackground
            )
            Spacer(modifier = Modifier.height(8.dp))

            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    SummaryMetricCard(
                        modifier = Modifier.weight(1f),
                        title = "Screen Time",
                        value = screenTimeText,
                        subtext = "Target: 2h daily",
                        icon = Icons.Default.AccessTime,
                        iconTint = IndigoPrimary
                    )
                    SummaryMetricCard(
                        modifier = Modifier.weight(1f),
                        title = "Unlocks",
                        value = "$unlocksCount",
                        subtext = if (unlocksCount > 0) "$unlocksCount times unlocked" else "Screen locked/idle",
                        icon = Icons.Default.LockOpen,
                        iconTint = TealSecondary
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    SummaryMetricCard(
                        modifier = Modifier.weight(1f),
                        title = "Apps Active",
                        value = "${appUsageList.size}",
                        subtext = "Used on this phone",
                        icon = Icons.Default.Apps,
                        iconTint = WarningAmber
                    )
                    SummaryMetricCard(
                        modifier = Modifier.weight(1f),
                        title = "Protection",
                        value = if (isMonitoringActive) "Protected" else "Setup Needed",
                        subtext = if (isMonitoringActive) "Syncing to Cloud" else "Open Device Setup",
                        icon = Icons.Default.CheckCircle,
                        iconTint = if (isMonitoringActive) SuccessGreen else DangerRed
                    )
                }
            }
        }

        // 4. Most-Used Applications Section
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Most-Used Applications",
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onBackground
                )
                TextButton(onClick = onNavigateTimeline) {
                    Text("Timeline", color = IndigoPrimary, fontWeight = FontWeight.Bold)
                }
            }
        }

        if (appUsageList.isEmpty()) {
            item {
                Card(
                    shape = RoundedCornerShape(14.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Box(modifier = Modifier.padding(24.dp), contentAlignment = Alignment.Center) {
                        Text(
                            text = if (isMonitoringActive) "No apps recorded yet today. Usage updates automatically as apps are opened." else "Please open 'Device Setup' tab to enable monitoring.",
                            fontSize = 13.sp,
                            color = MutedText,
                            textAlign = androidx.compose.ui.text.style.TextAlign.Center
                        )
                    }
                }
            }
        } else {
            items(appUsageList) { app ->
                Card(
                    shape = RoundedCornerShape(14.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    elevation = CardDefaults.cardElevation(1.dp)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(
                                modifier = Modifier
                                    .size(40.dp)
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(IndigoPrimaryLight),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Android,
                                    contentDescription = null,
                                    tint = IndigoPrimary
                                )
                            }
                            Spacer(modifier = Modifier.width(12.dp))
                            Column {
                                Text(text = app.name, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                                Text(text = app.category, fontSize = 11.sp, color = MutedText)
                            }
                        }

                        Column(horizontalAlignment = Alignment.End) {
                            Text(text = app.durationText, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                            Text(
                                text = "Today",
                                fontSize = 11.sp,
                                color = MutedText
                            )
                        }
                    }
                }
            }
        }

        // 5. Activity Timeline Button
        item {
            Button(
                onClick = onNavigateTimeline,
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(14.dp),
                colors = ButtonDefaults.buttonColors(containerColor = IndigoPrimary)
            ) {
                Icon(imageVector = Icons.Default.Timeline, contentDescription = null)
                Spacer(modifier = Modifier.width(8.dp))
                Text("View Real-Time Activity Timeline")
            }
        }
    }
}

@Composable
fun SummaryMetricCard(
    modifier: Modifier = Modifier,
    title: String,
    value: String,
    subtext: String,
    icon: ImageVector,
    iconTint: Color
) {
    Card(
        modifier = modifier,
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        elevation = CardDefaults.cardElevation(1.dp)
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(text = title.uppercase(), fontSize = 10.sp, fontWeight = FontWeight.Bold, color = MutedText)
                Icon(imageVector = icon, contentDescription = null, tint = iconTint, modifier = Modifier.size(18.dp))
            }
            Spacer(modifier = Modifier.height(6.dp))
            Text(text = value, fontSize = 19.sp, fontWeight = FontWeight.ExtraBold, color = MaterialTheme.colorScheme.onSurface)
            Spacer(modifier = Modifier.height(2.dp))
            Text(text = subtext, fontSize = 11.sp, color = MutedText)
        }
    }
}
