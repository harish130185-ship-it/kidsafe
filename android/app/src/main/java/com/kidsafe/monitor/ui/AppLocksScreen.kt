package com.kidsafe.monitor.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kidsafe.monitor.UsageCollector
import com.kidsafe.monitor.data.remote.*
import com.kidsafe.monitor.ui.theme.*
import kotlinx.coroutines.launch

private data class ManagedAppRow(
    val packageName: String,
    val name: String,
    val category: String,
    val dailyLimitMinutes: Int = 0,
    val isBlocked: Boolean = false,
    val lockUntil: Long = 0L,
    val scheduleStart: String? = null,
    val scheduleEnd: String? = null
) {
    fun remainingTimerMinutes(nowMs: Long): Int {
        val diff = lockUntil - nowMs
        return if (diff > 0L) ((diff + 59_999L) / 60_000L).toInt().coerceAtLeast(1) else 0
    }

    fun hasAnyRestriction(nowMs: Long): Boolean {
        return isBlocked || lockUntil > nowMs || dailyLimitMinutes > 0 || (!scheduleStart.isNullOrBlank() && !scheduleEnd.isNullOrBlank())
    }
}

private val defaultManagedCatalog = listOf(
    InstalledAppInfo("com.instagram.android", "Instagram", "Social"),
    InstalledAppInfo("com.google.android.youtube", "YouTube", "Entertainment"),
    InstalledAppInfo("com.facebook.katana", "Facebook", "Social"),
    InstalledAppInfo("com.snapchat.android", "Snapchat", "Social"),
    InstalledAppInfo("com.whatsapp", "WhatsApp", "Social"),
    InstalledAppInfo("com.android.chrome", "Google Chrome", "Productivity")
)

@Composable
fun AppLocksManagerScreen(
    childId: String,
    childName: String,
    parentToken: String,
    serverUrl: String,
    onBack: () -> Unit,
    onOpenWebPortal: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var isLoading by remember { mutableStateOf(true) }
    var isSaving by remember { mutableStateOf(false) }
    var statusMessage by remember { mutableStateOf<String?>(null) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    var searchQuery by remember { mutableStateOf("") }
    var onlyLockedFilter by remember { mutableStateOf(false) }

    var appRows by remember { mutableStateOf<List<ManagedAppRow>>(emptyList()) }
    var serverTimeOffset by remember { mutableStateOf(0L) }
    var editingApp by remember { mutableStateOf<ManagedAppRow?>(null) }
    var showAddPackageDialog by remember { mutableStateOf(false) }

    fun mergeRows(limits: List<RemoteLimitItem>, availableApps: List<InstalledAppInfo>, srvTime: Long) {
        if (srvTime > 0L) {
            serverTimeOffset = System.currentTimeMillis() - srvTime
        }
        val byPkg = LinkedHashMap<String, ManagedAppRow>()
        for (lim in limits) {
            if (UsageCollector.isProtectedEssentialPackage(context, lim.packageName)) continue
            val adjLockUntil = if (lim.lockUntil > 0L) (lim.lockUntil + serverTimeOffset).coerceAtLeast(0L) else 0L
            byPkg[lim.packageName] = ManagedAppRow(
                packageName = lim.packageName,
                name = lim.name.ifBlank { lim.packageName },
                category = lim.category.ifBlank { "Other" },
                dailyLimitMinutes = lim.dailyLimitMinutes.coerceAtLeast(0),
                isBlocked = lim.isBlocked,
                lockUntil = adjLockUntil,
                scheduleStart = lim.scheduleStart,
                scheduleEnd = lim.scheduleEnd
            )
        }
        for (app in availableApps + defaultManagedCatalog) {
            if (UsageCollector.isProtectedEssentialPackage(context, app.packageName)) continue
            if (!byPkg.containsKey(app.packageName)) {
                byPkg[app.packageName] = ManagedAppRow(
                    packageName = app.packageName,
                    name = app.name.ifBlank { app.packageName },
                    category = app.category.ifBlank { "Other" }
                )
            }
        }
        val now = System.currentTimeMillis()
        appRows = byPkg.values.sortedWith(
            compareByDescending<ManagedAppRow> { it.hasAnyRestriction(now) }
                .thenBy { it.name.lowercase() }
        )
    }

    fun refreshRules() {
        scope.launch {
            isLoading = true
            errorMessage = null
            try {
                val res = ApiClient.create(serverUrl).fetchLimits("Bearer $parentToken", childId)
                if (res.isSuccessful && res.body() != null) {
                    val body = res.body()!!
                    mergeRows(body.limits, body.availableApps, body.serverTime)
                } else {
                    errorMessage = "Unable to load apps (${res.code()})"
                }
            } catch (e: Exception) {
                errorMessage = "Network error: ${e.message}"
            } finally {
                isLoading = false
            }
        }
    }

    LaunchedEffect(childId, parentToken) {
        refreshRules()
    }

    fun saveRule(request: SaveLimitRequest, successLabel: String) {
        isSaving = true
        errorMessage = null
        statusMessage = null
        scope.launch {
            try {
                val res = ApiClient.create(serverUrl).saveAppLimit("Bearer $parentToken", request)
                if (res.isSuccessful && res.body()?.ok == true) {
                    val existingAvail = appRows.map { InstalledAppInfo(it.packageName, it.name, it.category) }
                    mergeRows(res.body()?.limits ?: emptyList(), existingAvail, res.body()?.serverTime ?: 0L)
                    statusMessage = successLabel
                    editingApp = null
                } else {
                    errorMessage = res.body()?.error ?: "Unable to save rule (${res.code()})"
                }
            } catch (e: Exception) {
                errorMessage = "Save failed: ${e.message}"
            } finally {
                isSaving = false
            }
        }
    }

    if (editingApp != null) {
        AppTimeLockDialog(
            app = editingApp!!,
            isSaving = isSaving,
            onDismiss = { if (!isSaving) editingApp = null },
            onSave = { req ->
                saveRule(req.copy(childId = childId), "Updated Lock & Time rule for ${editingApp!!.name}")
            }
        )
    }

    if (showAddPackageDialog) {
        AddCustomPackageDialog(
            onDismiss = { showAddPackageDialog = false },
            onSelectPackage = { pkg ->
                if (UsageCollector.isProtectedEssentialPackage(context, pkg)) {
                    errorMessage = "Banking, UPI & phone dialer apps stay safely unprotected."
                    showAddPackageDialog = false
                } else {
                    val label = pkg.split(".").lastOrNull()?.replaceFirstChar { it.uppercase() } ?: pkg
                    editingApp = ManagedAppRow(pkg, label, "Other")
                    showAddPackageDialog = false
                }
            }
        )
    }

    val nowMs = System.currentTimeMillis()
    val filteredApps = appRows.filter { row ->
        val matchesQuery = searchQuery.isBlank() ||
            row.name.contains(searchQuery, ignoreCase = true) ||
            row.packageName.contains(searchQuery, ignoreCase = true)
        val matchesFilter = !onlyLockedFilter || row.hasAnyRestriction(nowMs)
        matchesQuery && matchesFilter
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .padding(horizontal = 16.dp)
    ) {
        Spacer(modifier = Modifier.height(10.dp))

        // Top Bar
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                IconButton(onClick = onBack) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                }
                Column {
                    Text("$childName • App Locks", fontSize = 18.sp, fontWeight = FontWeight.ExtraBold, maxLines = 1)
                    Text("Only selected apps lock • Time Lock supported", fontSize = 11.sp, color = MutedText, maxLines = 1)
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = { refreshRules() }) {
                    Icon(Icons.Default.Refresh, contentDescription = "Refresh", tint = TurquoisePrimary)
                }
                TextButton(onClick = onOpenWebPortal) {
                    Text("Reports", fontWeight = FontWeight.Bold, color = TurquoisePrimary, fontSize = 12.sp)
                }
            }
        }

        // Banking / Essential Safety Notice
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
                Icon(Icons.Default.VerifiedUser, contentDescription = null, tint = SuccessGreen, modifier = Modifier.size(18.dp))
                Text(
                    text = "Paytm, UPI, Bank apps & Dialer stay safely excluded — only apps you lock here are restricted.",
                    fontSize = 11.sp,
                    color = MaterialTheme.colorScheme.onBackground,
                    lineHeight = 15.sp
                )
            }
        }

        Spacer(modifier = Modifier.height(10.dp))

        // Search & Filter Controls
        OutlinedTextField(
            value = searchQuery,
            onValueChange = { searchQuery = it },
            placeholder = { Text("Search child apps (YouTube, Instagram, Games...)") },
            leadingIcon = { Icon(Icons.Default.Search, contentDescription = null, tint = TurquoisePrimary) },
            singleLine = true,
            shape = RoundedCornerShape(12.dp),
            modifier = Modifier.fillMaxWidth()
        )

        Spacer(modifier = Modifier.height(8.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(
                    selected = !onlyLockedFilter,
                    onClick = { onlyLockedFilter = false },
                    label = { Text("All (${appRows.size})", fontSize = 12.sp) }
                )
                FilterChip(
                    selected = onlyLockedFilter,
                    onClick = { onlyLockedFilter = true },
                    label = {
                        val cnt = appRows.count { it.hasAnyRestriction(nowMs) }
                        Text("Locked / Timed ($cnt)", fontSize = 12.sp)
                    }
                )
            }
            TextButton(onClick = { showAddPackageDialog = true }) {
                Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(16.dp), tint = TurquoisePrimary)
                Spacer(modifier = Modifier.width(4.dp))
                Text("Package", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = TurquoisePrimary)
            }
        }

        if (statusMessage != null) {
            Text(statusMessage!!, color = SuccessGreen, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
            Spacer(modifier = Modifier.height(6.dp))
        }
        if (errorMessage != null) {
            Text(errorMessage!!, color = DangerRed, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
            Spacer(modifier = Modifier.height(6.dp))
        }

        if (isLoading) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(color = TurquoisePrimary)
            }
        } else if (filteredApps.isEmpty()) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text(
                    text = "No matching apps found. Tap '+ Package' to lock any custom app package.",
                    color = MutedText,
                    fontSize = 13.sp,
                    textAlign = TextAlign.Center
                )
            }
        } else {
            LazyColumn(
                verticalArrangement = Arrangement.spacedBy(10.dp),
                contentPadding = PaddingValues(bottom = 24.dp)
            ) {
                items(filteredApps, key = { it.packageName }) { row ->
                    val timerMins = row.remainingTimerMinutes(nowMs)
                    val lockedNow = row.isBlocked || timerMins > 0
                    val hasSched = !row.scheduleStart.isNullOrBlank() && !row.scheduleEnd.isNullOrBlank()

                    Card(
                        shape = RoundedCornerShape(16.dp),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                        elevation = CardDefaults.cardElevation(1.5.dp)
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                                modifier = Modifier
                                    .weight(1f)
                                    .padding(end = 8.dp)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(42.dp)
                                        .clip(CircleShape)
                                        .background((if (lockedNow) DangerRed else TurquoisePrimary).copy(alpha = 0.14f)),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(
                                        text = row.name.take(1).uppercase(),
                                        fontWeight = FontWeight.ExtraBold,
                                        fontSize = 16.sp,
                                        color = if (lockedNow) DangerRed else TurquoisePrimary
                                    )
                                }
                                Column {
                                    Text(row.name, fontWeight = FontWeight.Bold, fontSize = 14.sp, maxLines = 1)
                                    Text(
                                        text = buildString {
                                            when {
                                                row.isBlocked -> append("Always Locked")
                                                timerMins > 0 -> append("Timer Lock: ${timerMins}m left")
                                                hasSched -> append("Schedule: ${row.scheduleStart}–${row.scheduleEnd}")
                                                row.dailyLimitMinutes > 0 -> append("Daily Limit: ${row.dailyLimitMinutes}m")
                                                else -> append("Unrestricted • ${row.category}")
                                            }
                                            if ((row.isBlocked || timerMins > 0) && hasSched) {
                                                append(" • ${row.scheduleStart}–${row.scheduleEnd}")
                                            }
                                        },
                                        fontSize = 11.sp,
                                        color = if (lockedNow) DangerRed else if (hasSched || row.dailyLimitMinutes > 0) TurquoisePrimary else MutedText,
                                        maxLines = 2
                                    )
                                }
                            }

                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                OutlinedButton(
                                    onClick = { editingApp = row },
                                    shape = RoundedCornerShape(10.dp),
                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp)
                                ) {
                                    Text("Time Lock", fontSize = 11.sp, maxLines = 1)
                                }
                                FilledIconButton(
                                    onClick = {
                                        val nextBlock = !lockedNow
                                        saveRule(
                                            SaveLimitRequest(
                                                childId = childId,
                                                packageName = row.packageName,
                                                name = row.name,
                                                category = row.category,
                                                dailyLimitMinutes = row.dailyLimitMinutes,
                                                isBlocked = nextBlock,
                                                lockDurationMinutes = if (nextBlock) null else 0,
                                                scheduleStart = row.scheduleStart,
                                                scheduleEnd = row.scheduleEnd
                                            ),
                                            if (nextBlock) "${row.name} locked" else "${row.name} unlocked"
                                        )
                                    },
                                    enabled = !isSaving,
                                    colors = IconButtonDefaults.filledIconButtonColors(
                                        containerColor = if (lockedNow) DangerRed else TurquoisePrimary.copy(alpha = 0.16f),
                                        contentColor = if (lockedNow) Color.White else TurquoisePrimary
                                    ),
                                    modifier = Modifier.size(36.dp)
                                ) {
                                    Icon(
                                        imageVector = if (lockedNow) Icons.Default.Lock else Icons.Default.LockOpen,
                                        contentDescription = if (lockedNow) "Unlock" else "Lock",
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun AppTimeLockDialog(
    app: ManagedAppRow,
    isSaving: Boolean,
    onDismiss: () -> Unit,
    onSave: (SaveLimitRequest) -> Unit
) {
    var alwaysBlocked by remember { mutableStateOf(app.isBlocked) }
    var selectedTimerMins by remember { mutableStateOf<Int?>(null) } // null = preserve if untouched
    var dailyLimitMinutes by remember { mutableStateOf(app.dailyLimitMinutes) }
    var schedEnabled by remember { mutableStateOf(!app.scheduleStart.isNullOrBlank() && !app.scheduleEnd.isNullOrBlank()) }
    var schedStart by remember { mutableStateOf(app.scheduleStart ?: "22:00") }
    var schedEnd by remember { mutableStateOf(app.scheduleEnd ?: "07:00") }
    var formError by remember { mutableStateOf<String?>(null) }

    val existingTimerLeft = app.remainingTimerMinutes(System.currentTimeMillis())

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Column {
                Text(app.name, fontWeight = FontWeight.ExtraBold, fontSize = 18.sp)
                Text(app.packageName, fontSize = 11.sp, color = MutedText)
            }
        },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Always Lock Now", fontWeight = FontWeight.Bold, fontSize = 14.sp)
                        Text("Block until manually unlocked", fontSize = 11.sp, color = MutedText)
                    }
                    Switch(checked = alwaysBlocked, onCheckedChange = { alwaysBlocked = it })
                }

                // Quick Timer Lock
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    val activeLabel = when {
                        selectedTimerMins == 0 -> "Off"
                        selectedTimerMins != null -> "${selectedTimerMins}m timer selected"
                        existingTimerLeft > 0 -> "${existingTimerLeft}m remaining now"
                        else -> "Off"
                    }
                    Text("Quick Time Lock Timer ($activeLabel)", fontWeight = FontWeight.Bold, fontSize = 12.sp, color = MutedText)
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf(0 to "Off", 15 to "15m", 30 to "30m", 60 to "1h", 120 to "2h").forEach { (mins, lbl) ->
                            val selected = selectedTimerMins == mins
                            Surface(
                                modifier = Modifier
                                    .weight(1f)
                                    .clickable { selectedTimerMins = mins },
                                shape = RoundedCornerShape(10.dp),
                                color = if (selected) TurquoisePrimary else MaterialTheme.colorScheme.background,
                                border = BorderStroke(1.dp, if (selected) TurquoisePrimary else MutedText.copy(alpha = 0.25f))
                            ) {
                                Text(
                                    text = lbl,
                                    modifier = Modifier.padding(vertical = 7.dp),
                                    textAlign = TextAlign.Center,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = if (selected) Color.White else MaterialTheme.colorScheme.onBackground
                                )
                            }
                        }
                    }
                }

                // Daily Schedule Time Lock
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Daily Schedule Lock", fontWeight = FontWeight.Bold, fontSize = 13.sp)
                            Text("Auto-lock daily between start & end", fontSize = 11.sp, color = MutedText)
                        }
                        Switch(checked = schedEnabled, onCheckedChange = { schedEnabled = it })
                    }
                    if (schedEnabled) {
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            listOf("Study 16–18" to ("16:00" to "18:00"), "Night 22–07" to ("22:00" to "07:00")).forEach { (lbl, pair) ->
                                OutlinedButton(
                                    onClick = {
                                        schedStart = pair.first
                                        schedEnd = pair.second
                                    },
                                    shape = RoundedCornerShape(10.dp),
                                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Text(lbl, fontSize = 11.sp, maxLines = 1)
                                }
                            }
                        }
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedTextField(
                                value = schedStart,
                                onValueChange = { schedStart = it; formError = null },
                                label = { Text("Start (HH:MM)") },
                                singleLine = true,
                                modifier = Modifier.weight(1f)
                            )
                            OutlinedTextField(
                                value = schedEnd,
                                onValueChange = { schedEnd = it; formError = null },
                                label = { Text("End (HH:MM)") },
                                singleLine = true,
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                }

                // Daily Screen Time Limit
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = if (dailyLimitMinutes == 0) "Daily Usage Cap: No Limit" else "Daily Usage Cap: ${dailyLimitMinutes}m/day",
                        fontWeight = FontWeight.Bold,
                        fontSize = 12.sp,
                        color = MutedText
                    )
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf(0 to "None", 15 to "15m", 30 to "30m", 60 to "1h", 120 to "2h").forEach { (mins, lbl) ->
                            val selected = dailyLimitMinutes == mins
                            Surface(
                                modifier = Modifier
                                    .weight(1f)
                                    .clickable { dailyLimitMinutes = mins },
                                shape = RoundedCornerShape(10.dp),
                                color = if (selected) TurquoisePrimary else MaterialTheme.colorScheme.background,
                                border = BorderStroke(1.dp, if (selected) TurquoisePrimary else MutedText.copy(alpha = 0.25f))
                            ) {
                                Text(
                                    text = lbl,
                                    modifier = Modifier.padding(vertical = 7.dp),
                                    textAlign = TextAlign.Center,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = if (selected) Color.White else MaterialTheme.colorScheme.onBackground
                                )
                            }
                        }
                    }
                }

                if (formError != null) {
                    Text(formError!!, color = DangerRed, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val timeRegex = Regex("""^([01]?\d|2[0-3]):[0-5]\d$""")
                    if (schedEnabled && (!timeRegex.matches(schedStart.trim()) || !timeRegex.matches(schedEnd.trim()))) {
                        formError = "Use 24-hour HH:MM format (e.g. 22:00 and 07:00)"
                        return@Button
                    }
                    onSave(
                        SaveLimitRequest(
                            childId = "",
                            packageName = app.packageName,
                            name = app.name,
                            category = app.category,
                            dailyLimitMinutes = dailyLimitMinutes,
                            isBlocked = alwaysBlocked,
                            lockUntil = if (selectedTimerMins == null && app.lockUntil > System.currentTimeMillis()) app.lockUntil else null,
                            lockDurationMinutes = selectedTimerMins,
                            scheduleStart = if (schedEnabled) schedStart.trim() else null,
                            scheduleEnd = if (schedEnabled) schedEnd.trim() else null
                        )
                    )
                },
                enabled = !isSaving,
                colors = ButtonDefaults.buttonColors(containerColor = TurquoisePrimary)
            ) {
                Text(if (isSaving) "Saving..." else "Save Rule", fontWeight = FontWeight.Bold)
            }
        },
        dismissButton = {
            OutlinedButton(onClick = onDismiss, enabled = !isSaving) {
                Text("Cancel")
            }
        }
    )
}

@Composable
private fun AddCustomPackageDialog(
    onDismiss: () -> Unit,
    onSelectPackage: (String) -> Unit
) {
    var pkgInput by remember { mutableStateOf("") }
    var err by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Add App Package to Lock", fontWeight = FontWeight.Bold, fontSize = 17.sp) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Enter an Android app package name to configure Lock or Time Lock:", fontSize = 12.sp, color = MutedText)
                OutlinedTextField(
                    value = pkgInput,
                    onValueChange = { pkgInput = it; err = null },
                    label = { Text("e.g. com.dts.freefireth") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                if (err != null) {
                    Text(err!!, color = DangerRed, fontSize = 12.sp)
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val clean = pkgInput.trim()
                    if (!clean.contains(".")) {
                        err = "Enter a valid package ID (contains '.')"
                        return@Button
                    }
                    onSelectPackage(clean)
                },
                colors = ButtonDefaults.buttonColors(containerColor = TurquoisePrimary)
            ) {
                Text("Next", fontWeight = FontWeight.Bold)
            }
        },
        dismissButton = {
            OutlinedButton(onClick = onDismiss) {
                Text("Cancel")
            }
        }
    )
}
