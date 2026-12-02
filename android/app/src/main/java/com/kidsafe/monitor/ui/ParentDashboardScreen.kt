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
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.kidsafe.monitor.UsageCollector
import com.kidsafe.monitor.data.local.AppDatabase
import com.kidsafe.monitor.data.local.SecurePrefs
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
    var childName by remember { mutableStateOf(prefs.getString("child_name", "Child") ?: "Child") }
    var childAge by remember { mutableStateOf(prefs.getInt("child_age", 0)) }
    var isPaired by remember { mutableStateOf(MonitorManager.isDeviceConnected(context)) }
    var isDeviceRevoked by remember { mutableStateOf(MonitorManager.isDeviceRevoked(context)) }
    var quickPairingCode by remember { mutableStateOf("") }
    var isQuickPairingLoading by remember { mutableStateOf(false) }
    var quickPairingFeedback by remember { mutableStateOf<String?>(null) }
    var quickPairingSuccess by remember { mutableStateOf(false) }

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
    var hasBatteryUnrestricted by remember { mutableStateOf(MonitorManager.isBatteryStepSatisfied(context)) }
    var awaitingBatteryReturn by remember { mutableStateOf(false) }
    var hasNotificationPermission by remember {
        mutableStateOf(
            Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
                ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        )
    }
    var blockerSkipped by remember { mutableStateOf(prefs.getBoolean("optional_blocker_skipped", false)) }
    val hasCoreSafeSetup = hasUsageAccess && hasNotificationPermission && isMonitoringActive
    val hasFullBlockerSetup = hasCoreSafeSetup && hasAccessibilityAccess && hasOverlayAccess
    var showQuickSetupSheet by remember {
        mutableStateOf(
            !hasCoreSafeSetup || !isPaired ||
                (!blockerSkipped && (!hasAccessibilityAccess || !hasOverlayAccess || !hasBatteryUnrestricted) && !prefs.getBoolean("optional_setup_skipped", false))
        )
    }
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
                hasBatteryUnrestricted = MonitorManager.isBatteryStepSatisfied(context)
                hasNotificationPermission = Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
                    ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
                isPaired = MonitorManager.isDeviceConnected(context)
                isDeviceRevoked = MonitorManager.isDeviceRevoked(context)
                childName = prefs.getString("child_name", "Child") ?: "Child"
                childAge = prefs.getInt("child_age", 0)

                val acceptedPrompt = prefs.getBoolean("user_accepted_setup_prompt", false)
                if ((acceptedPrompt || hasAccessibilityAccess || isPaired) && hasUsageAccess && !MonitorManager.isConsentGranted(context)) {
                    MonitorManager.setConsentGranted(context, true)
                }
                isMonitoringActive = MonitorManager.isConsentGranted(context)
                blockerSkipped = prefs.getBoolean("optional_blocker_skipped", false)
                val readyInSafeMode = blockerSkipped && hasUsageAccess && hasNotificationPermission && isMonitoringActive && isPaired
                if (readyInSafeMode || (hasUsageAccess && hasAccessibilityAccess && hasOverlayAccess && hasBatteryUnrestricted && hasNotificationPermission && isMonitoringActive && isPaired)) {
                    showQuickSetupSheet = false
                }
                coroutineScope.launch {
                    reloadStatsAndSync()
                    isPaired = MonitorManager.isDeviceConnected(context)
                    isDeviceRevoked = MonitorManager.isDeviceRevoked(context)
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
    val missingBlockerSteps = !blockerSkipped && (!hasAccessibilityAccess || !hasOverlayAccess)
    val missingAnyPermission = !hasUsageAccess || !hasNotificationPermission || !isMonitoringActive || !isPaired || missingBlockerSteps || (!blockerSkipped && !hasBatteryUnrestricted)
    val completedSetupCount = listOf(
        hasNotificationPermission,
        hasUsageAccess,
        hasAccessibilityAccess,
        hasOverlayAccess,
        hasBatteryUnrestricted
    ).count { it }

    fun markSetupConsentIfReady() {
        prefs.edit().putBoolean("user_accepted_setup_prompt", true).apply()
        if (hasUsageAccess && !MonitorManager.isConsentGranted(context)) {
            MonitorManager.setConsentGranted(context, true)
            isMonitoringActive = true
        }
    }

    fun triggerNextSetupStep() {
        markSetupConsentIfReady()
        when {
            !hasNotificationPermission && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU -> {
                notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
            !hasUsageAccess -> MonitorManager.openUsageAccessSettings(context)
            !blockerSkipped && !hasAccessibilityAccess -> MonitorManager.openAccessibilitySettings(context)
            !blockerSkipped && !hasOverlayAccess -> MonitorManager.openOverlaySettings(context)
            !hasBatteryUnrestricted && !awaitingBatteryReturn -> {
                awaitingBatteryReturn = true
                MonitorManager.openBatteryUnrestrictedSettings(context)
            }
            !hasBatteryUnrestricted && awaitingBatteryReturn -> {
                prefs.edit().putBoolean("battery_step_confirmed", true).apply()
                hasBatteryUnrestricted = MonitorManager.isBatteryStepSatisfied(context)
                if (hasUsageAccess && !MonitorManager.isConsentGranted(context)) {
                    MonitorManager.setConsentGranted(context, true)
                    isMonitoringActive = true
                }
                if (hasUsageAccess && hasNotificationPermission && isPaired && (blockerSkipped || hasAccessibilityAccess)) {
                    showQuickSetupSheet = false
                }
            }
            else -> {
                if (hasUsageAccess && !MonitorManager.isConsentGranted(context)) {
                    MonitorManager.setConsentGranted(context, true)
                    isMonitoringActive = true
                }
                showQuickSetupSheet = false
            }
        }
    }

    val nextStepLabel = when {
        !hasNotificationPermission -> "1. Allow Notifications (1-Tap) →"
        !hasUsageAccess -> "2. Enable Usage Access →"
        !blockerSkipped && !hasAccessibilityAccess -> "3. Enable App Lock (Optional) →"
        !blockerSkipped && !hasOverlayAccess -> "4. Allow Lock Pop-up (Optional) →"
        !hasBatteryUnrestricted && awaitingBatteryReturn -> "Done — I Enabled Battery Unrestricted ✓"
        !hasBatteryUnrestricted -> "5. Set Battery Unrestricted →"
        else -> "Finish & Activate Protection ✓"
    }

    if (showQuickSetupSheet && missingAnyPermission) {
        Dialog(
            onDismissRequest = {
                if (hasUsageAccess && hasNotificationPermission) {
                    prefs.edit().putBoolean("optional_setup_skipped", true).apply()
                }
                showQuickSetupSheet = false
            },
            properties = DialogProperties(usePlatformDefaultWidth = false)
        ) {
            Card(
                modifier = Modifier
                    .fillMaxWidth(0.94f)
                    .heightIn(max = 680.dp),
                shape = RoundedCornerShape(24.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                elevation = CardDefaults.cardElevation(8.dp)
            ) {
                Column(
                    modifier = Modifier
                        .padding(18.dp)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    // Header with live step counter
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Box(
                                modifier = Modifier
                                    .size(38.dp)
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(IndigoPrimary.copy(alpha = 0.14f)),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(Icons.Default.Shield, contentDescription = null, tint = IndigoPrimary, modifier = Modifier.size(22.dp))
                            }
                            Column {
                                Text("Quick KidSafe Setup", fontWeight = FontWeight.ExtraBold, fontSize = 17.sp)
                                Text("All permissions in one place", fontSize = 11.sp, color = MutedText)
                            }
                        }
                        Surface(
                            color = if (completedSetupCount == 5) SuccessGreen.copy(alpha = 0.16f) else IndigoPrimary.copy(alpha = 0.12f),
                            shape = RoundedCornerShape(12.dp)
                        ) {
                            Text(
                                text = "$completedSetupCount / 5 Ready",
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                                color = if (completedSetupCount == 5) SuccessGreen else IndigoPrimary
                            )
                        }
                    }

                    LinearProgressIndicator(
                        progress = { completedSetupCount / 5f },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(6.dp)
                            .clip(RoundedCornerShape(3.dp)),
                        color = if (completedSetupCount == 5) SuccessGreen else IndigoPrimary,
                        trackColor = IndigoPrimary.copy(alpha = 0.12f)
                    )

                    // Inline Pairing Strip (only shown interactively when not paired)
                    if (isPaired) {
                        Surface(
                            color = SuccessGreen.copy(alpha = 0.12f),
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Icon(Icons.Default.CheckCircle, contentDescription = null, tint = SuccessGreen, modifier = Modifier.size(16.dp))
                                Text("Linked to Parent Profile: $childName", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = SuccessGreen)
                            }
                        }
                    } else {
                        Surface(
                            color = MaterialTheme.colorScheme.background,
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text(
                                    text = if (isDeviceRevoked) {
                                        "Reconnect Phone (Enter Code from Web Dashboard)"
                                    } else {
                                        "Link Phone (Enter Code e.g. KS-1234 from Web)"
                                    },
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 12.sp
                                )
                                if (isDeviceRevoked) {
                                    Text(
                                        text = "Previous device link was revoked/replaced. Generate a Reconnect Code on the Parent Web Dashboard and enter it below.",
                                        fontSize = 11.sp,
                                        color = DangerRed
                                    )
                                }
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                                    OutlinedTextField(
                                        value = quickPairingCode,
                                        onValueChange = { if (it.length <= 12) quickPairingCode = it.uppercase() },
                                        placeholder = { Text("KS-1234", fontSize = 13.sp) },
                                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Ascii),
                                        singleLine = true,
                                        modifier = Modifier.weight(1f)
                                    )
                                    Button(
                                        onClick = {
                                            isQuickPairingLoading = true
                                            quickPairingFeedback = null
                                            val rawUrl = prefs.getString("server_url", "https://kidsafe.railplus.in") ?: "https://kidsafe.railplus.in"
                                            coroutineScope.launch {
                                                val (ok, msg) = MonitorManager.claimPairingCode(context, rawUrl, quickPairingCode)
                                                quickPairingSuccess = ok
                                                quickPairingFeedback = msg
                                                isQuickPairingLoading = false
                                                if (ok) {
                                                    isPaired = true
                                                    isDeviceRevoked = false
                                                    childName = prefs.getString("child_name", "Child") ?: "Child"
                                                    childAge = prefs.getInt("child_age", 0)
                                                }
                                            }
                                        },
                                        enabled = !isQuickPairingLoading && quickPairingCode.trim().length >= 4,
                                        colors = ButtonDefaults.buttonColors(containerColor = IndigoPrimary),
                                        shape = RoundedCornerShape(12.dp)
                                    ) {
                                        Text(
                                            text = if (isQuickPairingLoading) "..." else if (isDeviceRevoked) "Reconnect" else "Link",
                                            fontWeight = FontWeight.Bold,
                                            fontSize = 12.sp
                                        )
                                    }
                                }
                                if (quickPairingFeedback != null) {
                                    Text(
                                        text = quickPairingFeedback!!,
                                        fontSize = 11.sp,
                                        color = if (quickPairingSuccess) SuccessGreen else DangerRed,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                }
                            }
                        }
                    }

                    // Unified 5-row permission checklist
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        PermissionSetupRow(
                            title = "1. Notifications",
                            subtitle = "1-tap allow for instant Parent sync alerts",
                            isGranted = hasNotificationPermission,
                            isHighlighted = !hasNotificationPermission,
                            buttonText = "Allow",
                            onAction = {
                                markSetupConsentIfReady()
                                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                    notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                                }
                            }
                        )

                        PermissionSetupRow(
                            title = "2. Screen Time (Usage Access)",
                            subtitle = "Encrypted daily usage & app limit tracking",
                            isGranted = hasUsageAccess,
                            isHighlighted = hasNotificationPermission && !hasUsageAccess,
                            buttonText = "Enable",
                            onAction = {
                                markSetupConsentIfReady()
                                MonitorManager.openUsageAccessSettings(context)
                            }
                        )

                        Surface(
                            color = WarningAmber.copy(alpha = 0.12f),
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                text = "Paytm / UPI Tip: Steps 3 & 4 (App Blocker) are ONLY needed on a dedicated Child phone. Banking/UPI apps flag sideloaded Accessibility/Overlay services — keep 3 & 4 OFF for Screen Time Only (Safe Mode).",
                                fontSize = 11.sp,
                                lineHeight = 15.sp,
                                color = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.padding(10.dp)
                            )
                        }

                        PermissionSetupRow(
                            title = "3. App Lock (Accessibility • Optional)",
                            subtitle = "Child phone only: enforces App Lock & Time Lock",
                            isGranted = hasAccessibilityAccess,
                            isHighlighted = !blockerSkipped && hasNotificationPermission && hasUsageAccess && !hasAccessibilityAccess,
                            buttonText = "Enable",
                            extraLinkText = if (!hasAccessibilityAccess) "Grayed out? Open App Info (Allow Restricted)" else null,
                            onExtraLink = { MonitorManager.openAppInfoSettings(context) },
                            onAction = {
                                markSetupConsentIfReady()
                                MonitorManager.openAccessibilitySettings(context)
                            }
                        )

                        PermissionSetupRow(
                            title = "4. Lock Screen Pop-up (Overlay • Optional)",
                            subtitle = "Child phone only: shows lock popup over locked apps",
                            isGranted = hasOverlayAccess,
                            isHighlighted = !blockerSkipped && hasNotificationPermission && hasUsageAccess && hasAccessibilityAccess && !hasOverlayAccess,
                            buttonText = "Allow",
                            onAction = {
                                markSetupConsentIfReady()
                                MonitorManager.openOverlaySettings(context)
                            }
                        )

                        PermissionSetupRow(
                            title = "5. Keep Always On (Battery)",
                            subtitle = if (awaitingBatteryReturn) {
                                "Pick Unrestricted / High background power, then tap Done below"
                            } else {
                                "Opens App Battery Usage directly (pick Unrestricted)"
                            },
                            isGranted = hasBatteryUnrestricted,
                            isHighlighted = hasNotificationPermission && hasUsageAccess && hasAccessibilityAccess && hasOverlayAccess && !hasBatteryUnrestricted,
                            buttonText = if (awaitingBatteryReturn) "I Enabled It ✓" else "Set",
                            extraLinkText = if (!hasBatteryUnrestricted) "Open Battery Optimization List (High Power)" else null,
                            onExtraLink = {
                                awaitingBatteryReturn = true
                                MonitorManager.openBatteryOptimizationList(context)
                            },
                            onAction = {
                                markSetupConsentIfReady()
                                if (awaitingBatteryReturn) {
                                    prefs.edit().putBoolean("battery_step_confirmed", true).apply()
                                    hasBatteryUnrestricted = MonitorManager.isBatteryStepSatisfied(context)
                                } else {
                                    awaitingBatteryReturn = true
                                    MonitorManager.openBatteryUnrestrictedSettings(context)
                                }
                            }
                        )
                    }

                    // One-Tap Next Step Primary Button
                    Button(
                        onClick = { triggerNextSetupStep() },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp),
                        shape = RoundedCornerShape(14.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = if (completedSetupCount == 5) SuccessGreen else IndigoPrimary
                        )
                    ) {
                        Text(nextStepLabel, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                    }

                    OutlinedButton(
                        onClick = {
                            blockerSkipped = true
                            prefs.edit().putBoolean("optional_blocker_skipped", true).apply()
                            markSetupConsentIfReady()
                            if (hasUsageAccess && hasNotificationPermission) {
                                showQuickSetupSheet = false
                            }
                        },
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Text("Screen Time Only (Paytm / UPI Safe Mode)", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                    }

                    TextButton(
                        onClick = {
                            if (hasUsageAccess && hasNotificationPermission) {
                                prefs.edit().putBoolean("optional_setup_skipped", true).apply()
                            }
                            showQuickSetupSheet = false
                        },
                        modifier = Modifier.align(Alignment.CenterHorizontally)
                    ) {
                        Text("Minimize (Finish Later)", fontSize = 12.sp, color = MutedText)
                    }
                }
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
                    KidSafeBrandLogo(fontSize = 22.sp)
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
                                    text = "Quick Setup ($completedSetupCount/5 Ready)",
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 14.sp,
                                    color = MaterialTheme.colorScheme.onBackground
                                )
                                Text(
                                    text = buildString {
                                        append("Usage: ${if (hasUsageAccess) "OK" else "Off"}")
                                        append(" • Lock: ${if (hasAccessibilityAccess) "OK" else "Off"}")
                                        append(" • Battery: ${if (hasBatteryUnrestricted) "OK" else "Optimize"}")
                                        if (!isPaired) append(" • Not Paired")
                                    },
                                    fontSize = 11.sp,
                                    color = MutedText
                                )
                            }
                            Button(
                                onClick = { showQuickSetupSheet = true },
                                colors = ButtonDefaults.buttonColors(containerColor = IndigoPrimary),
                                shape = RoundedCornerShape(10.dp),
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp)
                            ) {
                                Text("Finish Setup", fontSize = 12.sp, fontWeight = FontWeight.Bold)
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
                    Row(
                        modifier = Modifier
                            .weight(1f)
                            .padding(end = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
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
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = if (childAge in 3..18) "$childName's Phone • Age $childAge" else "$childName's Phone",
                                fontWeight = FontWeight.Bold,
                                fontSize = 15.sp,
                                maxLines = 2
                            )
                            Text(
                                text = "${Build.MANUFACTURER} ${Build.MODEL} • 🔋 $batteryLevel%",
                                fontSize = 12.sp,
                                color = MutedText,
                                maxLines = 1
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
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            softWrap = false,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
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
private fun PermissionSetupRow(
    title: String,
    subtitle: String,
    isGranted: Boolean,
    isHighlighted: Boolean,
    buttonText: String,
    extraLinkText: String? = null,
    onExtraLink: (() -> Unit)? = null,
    onAction: () -> Unit
) {
    val borderColor = when {
        isGranted -> SuccessGreen.copy(alpha = 0.35f)
        isHighlighted -> IndigoPrimary.copy(alpha = 0.7f)
        else -> MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f)
    }
    val bgColor = when {
        isGranted -> SuccessGreen.copy(alpha = 0.08f)
        isHighlighted -> IndigoPrimary.copy(alpha = 0.06f)
        else -> MaterialTheme.colorScheme.background
    }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(bgColor)
            .border(1.dp, borderColor, RoundedCornerShape(14.dp))
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                Text(text = title, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                Text(text = subtitle, fontSize = 11.sp, color = MutedText, lineHeight = 14.sp)
            }
            if (isGranted) {
                Surface(
                    color = SuccessGreen.copy(alpha = 0.16f),
                    shape = RoundedCornerShape(10.dp)
                ) {
                    Text(
                        text = "✓ Ready",
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        color = SuccessGreen
                    )
                }
            } else {
                Button(
                    onClick = onAction,
                    shape = RoundedCornerShape(10.dp),
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (isHighlighted) IndigoPrimary else MutedText
                    )
                ) {
                    Text(buttonText, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                }
            }
        }
        if (extraLinkText != null && onExtraLink != null) {
            TextButton(
                onClick = onExtraLink,
                contentPadding = PaddingValues(0.dp),
                modifier = Modifier.height(26.dp)
            ) {
                Text(extraLinkText, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = WarningAmber)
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
