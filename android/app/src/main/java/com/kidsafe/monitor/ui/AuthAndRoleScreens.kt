package com.kidsafe.monitor.ui

import android.content.Context
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Logout
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kidsafe.monitor.data.local.SecurePrefs
import com.kidsafe.monitor.data.remote.*
import com.kidsafe.monitor.service.MonitorManager
import com.kidsafe.monitor.ui.theme.*
import kotlinx.coroutines.launch

@Composable
fun KidSafeBrandLogo(
    modifier: Modifier = Modifier,
    fontSize: TextUnit = 32.sp
) {
    Text(
        text = buildAnnotatedString {
            withStyle(SpanStyle(color = MaterialTheme.colorScheme.onBackground, fontWeight = FontWeight.Normal)) {
                append("Kid")
            }
            withStyle(SpanStyle(color = TurquoisePrimary, fontWeight = FontWeight.ExtraBold)) {
                append("Safe")
            }
        },
        fontSize = fontSize,
        modifier = modifier
    )
}

/**
 * Mode selection screen ("Who will be using this device? Parent / Child")
 * inspired by KidSafe-master's onboarding flow.
 */
@Composable
fun ModeSelectionScreen(
    onSelectParent: () -> Unit,
    onSelectChild: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.SpaceBetween
    ) {
        Column(
            modifier = Modifier.padding(top = 42.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(
                text = "Welcome to",
                fontSize = 24.sp,
                color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.85f)
            )
            KidSafeBrandLogo(fontSize = 36.sp)
            Spacer(modifier = Modifier.height(14.dp))
            Text(
                text = "Who will be using this device?",
                fontSize = 20.sp,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onBackground,
                textAlign = TextAlign.Center
            )
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = "Select the role for this phone. Parents manage limits & app locks; Child devices track screen time safely.",
                fontSize = 13.sp,
                color = MutedText,
                textAlign = TextAlign.Center,
                lineHeight = 18.sp
            )
        }

        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                RoleCircleCard(
                    modifier = Modifier.weight(1f),
                    title = "Parent",
                    subtitle = "Manage children, age limits & lock apps",
                    icon = Icons.Default.SupervisorAccount,
                    accentColor = MaterialTheme.colorScheme.secondary,
                    onClick = onSelectParent
                )
                RoleCircleCard(
                    modifier = Modifier.weight(1f),
                    title = "Child",
                    subtitle = "Protect phone & sync activity",
                    icon = Icons.Default.ChildCare,
                    accentColor = TurquoisePrimary,
                    onClick = onSelectChild
                )
            }
        }

        Column(
            modifier = Modifier.padding(bottom = 16.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            TextButton(onClick = onSelectParent) {
                Text(
                    text = "Already have a Parent account? Sign In",
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = TurquoisePrimary
                )
            }
        }
    }
}

@Composable
private fun RoleCircleCard(
    modifier: Modifier = Modifier,
    title: String,
    subtitle: String,
    icon: ImageVector,
    accentColor: Color,
    onClick: () -> Unit
) {
    Card(
        modifier = modifier.clickable(onClick = onClick),
        shape = RoundedCornerShape(22.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.5.dp, accentColor.copy(alpha = 0.28f)),
        elevation = CardDefaults.cardElevation(3.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 24.dp, horizontal = 12.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(84.dp)
                    .clip(CircleShape)
                    .background(accentColor.copy(alpha = 0.12f))
                    .border(2.dp, accentColor, CircleShape),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = title,
                    tint = accentColor,
                    modifier = Modifier.size(42.dp)
                )
            }
            Text(
                text = title,
                fontSize = 18.sp,
                fontWeight = FontWeight.ExtraBold,
                color = MaterialTheme.colorScheme.onSurface
            )
            Text(
                text = subtitle,
                fontSize = 11.sp,
                color = MutedText,
                textAlign = TextAlign.Center,
                lineHeight = 15.sp
            )
        }
    }
}

/**
 * Clean Email/Password Sign-In & Sign-Up screen with Remember Me,
 * plus optional 6-char pairing code tab when setting up a Child phone.
 */
@Composable
fun LoginAndSignUpScreen(
    selectedRole: String,
    onBackToRoleSelect: () -> Unit,
    onParentSignedIn: (token: String, email: String, name: String) -> Unit,
    onChildSignedInForPicker: (token: String, email: String, name: String) -> Unit,
    onChildPairedByCode: () -> Unit
) {
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences("kidsafe_prefs", Context.MODE_PRIVATE) }
    val scope = rememberCoroutineScope()

    var isSignUpTab by remember { mutableStateOf(false) }
    var useCodeInstead by remember { mutableStateOf(false) }
    var fullName by remember { mutableStateOf("") }
    var email by remember { mutableStateOf(prefs.getString("parent_email", "") ?: "") }
    var password by remember { mutableStateOf("") }
    var isPasswordVisible by remember { mutableStateOf(false) }
    var rememberMe by remember { mutableStateOf(prefs.getBoolean("remember_me", true)) }
    var pairingCode by remember { mutableStateOf("") }
    var isLoading by remember { mutableStateOf(false) }
    var errorMessage by remember { mutableStateOf<String?>(null) }

    val serverUrl = remember {
        val raw = prefs.getString("server_url", "https://kidsafe.railplus.in") ?: "https://kidsafe.railplus.in"
        if (raw.startsWith("https://")) raw.trimEnd('/') else "https://kidsafe.railplus.in"
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .verticalScroll(rememberScrollState())
            .padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.Start,
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onBackToRoleSelect) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Change Role")
            }
            Text(
                text = if (selectedRole == "parent") "Parent Setup" else "Child Device Setup",
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold,
                color = MutedText
            )
        }

        Spacer(modifier = Modifier.height(12.dp))
        KidSafeBrandLogo(fontSize = 34.sp)
        Spacer(modifier = Modifier.height(6.dp))
        Text(
            text = if (selectedRole == "parent") {
                "Sign in or create your Parent account"
            } else {
                "Sign in with Parent account to link this child phone"
            },
            fontSize = 13.sp,
            color = MutedText,
            textAlign = TextAlign.Center
        )

        Spacer(modifier = Modifier.height(22.dp))

        if (!useCodeInstead) {
            // Sign In / Create Account tabs
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(MaterialTheme.colorScheme.surface)
                    .padding(4.dp)
            ) {
                listOf(false to "Sign In", true to "Create Account").forEach { (isReg, label) ->
                    val active = isSignUpTab == isReg
                    Surface(
                        modifier = Modifier
                            .weight(1f)
                            .clickable {
                                isSignUpTab = isReg
                                errorMessage = null
                            },
                        shape = RoundedCornerShape(11.dp),
                        color = if (active) TurquoisePrimary else Color.Transparent
                    ) {
                        Text(
                            text = label,
                            modifier = Modifier.padding(vertical = 10.dp),
                            textAlign = TextAlign.Center,
                            fontWeight = FontWeight.Bold,
                            fontSize = 13.sp,
                            color = if (active) Color.White else MaterialTheme.colorScheme.onSurface
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(18.dp))

            if (isSignUpTab) {
                OutlinedTextField(
                    value = fullName,
                    onValueChange = {
                        fullName = it
                        errorMessage = null
                    },
                    label = { Text("Parent Full Name") },
                    leadingIcon = { Icon(Icons.Default.Person, contentDescription = null, tint = TurquoisePrimary) },
                    singleLine = true,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(modifier = Modifier.height(12.dp))
            }

            OutlinedTextField(
                value = email,
                onValueChange = {
                    email = it
                    errorMessage = null
                },
                label = { Text("Parent Email Address") },
                leadingIcon = { Icon(Icons.Default.Email, contentDescription = null, tint = TurquoisePrimary) },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email),
                singleLine = true,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.fillMaxWidth()
            )

            Spacer(modifier = Modifier.height(12.dp))

            OutlinedTextField(
                value = password,
                onValueChange = {
                    password = it
                    errorMessage = null
                },
                label = { Text(if (isSignUpTab) "Password (min 6 chars)" else "Password") },
                leadingIcon = { Icon(Icons.Default.Lock, contentDescription = null, tint = TurquoisePrimary) },
                trailingIcon = {
                    IconButton(onClick = { isPasswordVisible = !isPasswordVisible }) {
                        Icon(
                            imageVector = if (isPasswordVisible) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                            contentDescription = null,
                            tint = MutedText
                        )
                    }
                },
                visualTransformation = if (isPasswordVisible) VisualTransformation.None else PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                singleLine = true,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.fillMaxWidth()
            )

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.clickable { rememberMe = !rememberMe }
                ) {
                    Checkbox(
                        checked = rememberMe,
                        onCheckedChange = { rememberMe = it },
                        colors = CheckboxDefaults.colors(checkedColor = TurquoisePrimary)
                    )
                    Text("Remember me", fontSize = 13.sp, color = MaterialTheme.colorScheme.onBackground)
                }
            }

            if (errorMessage != null) {
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = errorMessage!!,
                    color = DangerRed,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.fillMaxWidth()
                )
            }

            Spacer(modifier = Modifier.height(16.dp))

            Button(
                onClick = {
                    val cleanEmail = email.trim().lowercase()
                    val cleanPwd = password.trim()
                    val cleanName = fullName.trim()
                    if (!cleanEmail.contains("@")) {
                        errorMessage = "Please enter a valid email address"
                        return@Button
                    }
                    if (cleanPwd.length < (if (isSignUpTab) 6 else 1)) {
                        errorMessage = if (isSignUpTab) "Password must be at least 6 characters" else "Please enter password"
                        return@Button
                    }
                    if (isSignUpTab && cleanName.isBlank()) {
                        errorMessage = "Please enter your name"
                        return@Button
                    }

                    isLoading = true
                    errorMessage = null
                    scope.launch {
                        try {
                            val api = ApiClient.create(serverUrl)
                            val resp = if (isSignUpTab) {
                                api.registerParent(RegisterRequest(cleanName, cleanEmail, cleanPwd))
                            } else {
                                api.loginWithPassword(PasswordLoginRequest(cleanEmail, cleanPwd))
                            }
                            if (resp.isSuccessful && resp.body()?.ok == true) {
                                val body = resp.body()!!
                                val token = body.token?.trim().orEmpty()
                                val parentName = body.parent?.name?.ifBlank { cleanName } ?: cleanName.ifBlank { cleanEmail.substringBefore("@") }
                                if (token.isBlank()) {
                                    errorMessage = "Authentication token missing from server"
                                } else {
                                    prefs.edit()
                                        .putString("parent_email", cleanEmail)
                                        .putString("parent_name", parentName)
                                        .putBoolean("remember_me", rememberMe)
                                        .putString("server_url", serverUrl)
                                        .putBoolean("parent_mpin_enabled", body.parent?.mpinEnabled == true)
                                        .apply()
                                    SecurePrefs.putSecret(context, "guardian_pwd_hash", MonitorManager.sha256(cleanPwd))
                                    SecurePrefs.putSecret(context, "parent_session_token", token)

                                    if (selectedRole == "parent") {
                                        prefs.edit().putString("device_mode", "parent").apply()
                                        onParentSignedIn(token, cleanEmail, parentName)
                                    } else {
                                        onChildSignedInForPicker(token, cleanEmail, parentName)
                                    }
                                }
                            } else {
                                errorMessage = resp.body()?.error ?: "Authentication failed (${resp.code()})"
                            }
                        } catch (e: Exception) {
                            errorMessage = "Connection failed: ${e.message ?: "Check internet"}"
                        } finally {
                            isLoading = false
                        }
                    }
                },
                enabled = !isLoading,
                shape = RoundedCornerShape(14.dp),
                colors = ButtonDefaults.buttonColors(containerColor = TurquoisePrimary),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(50.dp)
            ) {
                if (isLoading) {
                    CircularProgressIndicator(color = Color.White, modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Please wait...", fontWeight = FontWeight.Bold)
                } else {
                    Text(if (isSignUpTab) "Create Parent Account" else "Login", fontWeight = FontWeight.Bold, fontSize = 15.sp)
                }
            }
        } else {
            // Pairing Code Method for Child Phone
            Card(
                shape = RoundedCornerShape(18.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text("Link with Pairing Code", fontWeight = FontWeight.Bold, fontSize = 16.sp)
                    Text(
                        text = "Enter the 6-character code (e.g. KS-1234) generated in the Parent App or Web Dashboard.",
                        fontSize = 12.sp,
                        color = MutedText
                    )
                    OutlinedTextField(
                        value = pairingCode,
                        onValueChange = { if (it.length <= 12) pairingCode = it.uppercase() },
                        placeholder = { Text("KS-1234") },
                        leadingIcon = { Icon(Icons.Default.Key, contentDescription = null, tint = TurquoisePrimary) },
                        singleLine = true,
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.fillMaxWidth()
                    )
                    if (errorMessage != null) {
                        Text(errorMessage!!, color = DangerRed, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                    }
                    Button(
                        onClick = {
                            isLoading = true
                            errorMessage = null
                            scope.launch {
                                val (ok, msg) = MonitorManager.claimPairingCode(context, serverUrl, pairingCode)
                                isLoading = false
                                if (ok) {
                                    onChildPairedByCode()
                                } else {
                                    errorMessage = msg
                                }
                            }
                        },
                        enabled = !isLoading && pairingCode.trim().length >= 4,
                        shape = RoundedCornerShape(14.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = TurquoisePrimary),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                    ) {
                        Text(if (isLoading) "Linking..." else "Connect Child Device", fontWeight = FontWeight.Bold)
                    }
                }
            }
        }

        if (selectedRole == "child") {
            Spacer(modifier = Modifier.height(14.dp))
            TextButton(onClick = {
                useCodeInstead = !useCodeInstead
                errorMessage = null
            }) {
                Text(
                    text = if (useCodeInstead) "Use Parent Email & Password instead" else "Have a KS-XXXX Pairing Code? Enter Code",
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = TurquoisePrimary
                )
            }
        }
    }
}

/**
 * Shown on a Child Phone after Parent logs in: pick an existing child
 * or add a new child with proper Age + Age-smart limit suggestion, then link directly.
 */
@Composable
fun ChildSelectorAndAgeScreen(
    parentToken: String,
    serverUrl: String,
    onBack: () -> Unit,
    onChildLinked: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var childrenList by remember { mutableStateOf<List<ChildDto>>(emptyList()) }
    var isLoading by remember { mutableStateOf(true) }
    var isLinking by remember { mutableStateOf(false) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    var showAddChildDialog by remember { mutableStateOf(false) }

    LaunchedEffect(parentToken) {
        isLoading = true
        try {
            val resp = ApiClient.create(serverUrl).fetchChildren("Bearer $parentToken")
            if (resp.isSuccessful) {
                childrenList = resp.body()?.children ?: emptyList()
            } else {
                errorMessage = "Unable to load children (${resp.code()})"
            }
        } catch (e: Exception) {
            errorMessage = "Network error: ${e.message}"
        } finally {
            isLoading = false
        }
    }

    if (showAddChildDialog) {
        AddOrEditChildDialog(
            existingChild = null,
            isSaving = isLinking,
            confirmLabel = "Add Child & Protect This Phone",
            onDismiss = { if (!isLinking) showAddChildDialog = false },
            onSave = { name, age, dailyLimit ->
                isLinking = true
                errorMessage = null
                scope.launch {
                    val (ok, msg) = MonitorManager.linkDeviceDirectly(
                        context = context,
                        rawServerUrl = serverUrl,
                        parentSessionToken = parentToken,
                        childName = name,
                        childAge = age,
                        dailyLimitMinutes = dailyLimit
                    )
                    isLinking = false
                    if (ok) {
                        showAddChildDialog = false
                        onChildLinked()
                    } else {
                        errorMessage = msg
                    }
                }
            }
        )
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .padding(20.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
            }
            Column {
                Text("Select Child Profile", fontSize = 20.sp, fontWeight = FontWeight.ExtraBold)
                Text("Choose which child uses this phone", fontSize = 12.sp, color = MutedText)
            }
        }

        Spacer(modifier = Modifier.height(14.dp))

        Button(
            onClick = { showAddChildDialog = true },
            colors = ButtonDefaults.buttonColors(containerColor = TurquoisePrimary),
            shape = RoundedCornerShape(14.dp),
            modifier = Modifier
                .fillMaxWidth()
                .height(48.dp)
        ) {
            Icon(Icons.Default.PersonAdd, contentDescription = null)
            Spacer(modifier = Modifier.width(8.dp))
            Text("Add New Child (Name & Age)", fontWeight = FontWeight.Bold)
        }

        if (errorMessage != null) {
            Spacer(modifier = Modifier.height(10.dp))
            Text(errorMessage!!, color = DangerRed, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
        }

        Spacer(modifier = Modifier.height(16.dp))

        if (isLoading) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(color = TurquoisePrimary)
            }
        } else if (childrenList.isEmpty()) {
            Card(
                shape = RoundedCornerShape(18.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(Icons.Default.ChildCare, contentDescription = null, tint = TurquoisePrimary, modifier = Modifier.size(48.dp))
                    Text("No children added yet", fontWeight = FontWeight.Bold, fontSize = 16.sp)
                    Text(
                        text = "Tap 'Add New Child (Name & Age)' above to create a profile and start monitoring this phone.",
                        fontSize = 12.sp,
                        color = MutedText,
                        textAlign = TextAlign.Center
                    )
                }
            }
        } else {
            LazyColumn(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                items(childrenList, key = { it.id }) { child ->
                    Card(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable(enabled = !isLinking) {
                                isLinking = true
                                errorMessage = null
                                scope.launch {
                                    val (ok, msg) = MonitorManager.linkDeviceDirectly(
                                        context = context,
                                        rawServerUrl = serverUrl,
                                        parentSessionToken = parentToken,
                                        childId = child.id
                                    )
                                    isLinking = false
                                    if (ok) {
                                        onChildLinked()
                                    } else {
                                        errorMessage = msg
                                    }
                                }
                            },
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
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                Box(
                                    modifier = Modifier
                                        .size(48.dp)
                                        .clip(CircleShape)
                                        .background(TurquoisePrimary.copy(alpha = 0.16f)),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(
                                        text = child.name.take(1).uppercase(),
                                        fontSize = 20.sp,
                                        fontWeight = FontWeight.ExtraBold,
                                        color = TurquoisePrimary
                                    )
                                }
                                Column {
                                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        Text(child.name, fontWeight = FontWeight.Bold, fontSize = 16.sp)
                                        AgePillBadge(age = child.age)
                                    }
                                    Text(
                                        text = "Daily Limit: ${child.dailyLimitMinutes / 60}h ${child.dailyLimitMinutes % 60}m • ${child.deviceModel ?: "Phone"}",
                                        fontSize = 12.sp,
                                        color = MutedText
                                    )
                                }
                            }
                            Text(
                                text = if (isLinking) "..." else "Select →",
                                fontWeight = FontWeight.Bold,
                                fontSize = 13.sp,
                                color = TurquoisePrimary
                            )
                        }
                    }
                }
            }
        }
    }
}

/**
 * Native Parent Home screen inspired by KidSafe-master's ParentSignedInActivity:
 * Displays parent info, child profile cards with exact Age, Add/Edit Child, Pair Code,
 * and 1-tap drill-down into the full dashboard for any selected child.
 */
@Composable
fun ParentHomeScreen(
    parentToken: String,
    serverUrl: String,
    onOpenAppLocks: (childId: String, childName: String) -> Unit = { _, _ -> },
    onOpenChildDashboard: (childId: String) -> Unit,
    onSwitchToRoleSelection: () -> Unit,
    onLogout: () -> Unit
) {
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences("kidsafe_prefs", Context.MODE_PRIVATE) }
    val scope = rememberCoroutineScope()

    val parentName = remember { prefs.getString("parent_name", "Parent") ?: "Parent" }
    val parentEmail = remember { prefs.getString("parent_email", "") ?: "" }

    var childrenList by remember { mutableStateOf<List<ChildDto>>(emptyList()) }
    var isLoading by remember { mutableStateOf(true) }
    var errorMsg by remember { mutableStateOf<String?>(null) }

    var editingChild by remember { mutableStateOf<ChildDto?>(null) }
    var showChildDialog by remember { mutableStateOf(false) }
    var isSavingChild by remember { mutableStateOf(false) }

    var generatedPairingCode by remember { mutableStateOf<String?>(null) }
    var generatedForChildName by remember { mutableStateOf("") }

    var mpinEnabled by remember {
        mutableStateOf(MonitorManager.hasLocalMpin(context) || prefs.getBoolean("parent_mpin_enabled", false))
    }
    var showMpinDialog by remember { mutableStateOf(false) }
    var mpinCustomInput by remember { mutableStateOf("") }
    var generatedMpinDisplay by remember { mutableStateOf<String?>(null) }
    var isSavingMpin by remember { mutableStateOf(false) }
    var mpinDialogError by remember { mutableStateOf<String?>(null) }
    var togglingSecurityChildId by remember { mutableStateOf<String?>(null) }

    fun refreshChildren() {
        scope.launch {
            isLoading = true
            errorMsg = null
            try {
                val resp = ApiClient.create(serverUrl).fetchChildren("Bearer $parentToken")
                if (resp.isSuccessful) {
                    childrenList = resp.body()?.children ?: emptyList()
                } else {
                    errorMsg = "Session expired or unable to load children (${resp.code()})"
                }
            } catch (e: Exception) {
                errorMsg = "Network error: ${e.message}"
            } finally {
                isLoading = false
            }
        }
    }

    LaunchedEffect(parentToken) {
        refreshChildren()
    }

    if (showChildDialog) {
        AddOrEditChildDialog(
            existingChild = editingChild,
            isSaving = isSavingChild,
            confirmLabel = if (editingChild == null) "Save Child Profile" else "Update Child",
            onDismiss = { if (!isSavingChild) showChildDialog = false },
            onSave = { name, age, dailyLimit ->
                isSavingChild = true
                scope.launch {
                    try {
                        val resp = ApiClient.create(serverUrl).upsertChild(
                            "Bearer $parentToken",
                            UpsertChildRequest(
                                id = editingChild?.id,
                                name = name,
                                age = age,
                                dailyLimitMinutes = dailyLimit
                            )
                        )
                        if (resp.isSuccessful && resp.body()?.ok == true) {
                            childrenList = resp.body()?.availableChildren ?: childrenList
                            showChildDialog = false
                            refreshChildren()
                        } else {
                            errorMsg = resp.body()?.error ?: "Unable to save child (${resp.code()})"
                        }
                    } catch (e: Exception) {
                        errorMsg = "Save failed: ${e.message}"
                    } finally {
                        isSavingChild = false
                    }
                }
            }
        )
    }

    if (generatedPairingCode != null) {
        AlertDialog(
            onDismissRequest = { generatedPairingCode = null },
            title = { Text("Link $generatedForChildName's Phone", fontWeight = FontWeight.Bold) },
            text = {
                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = "Enter this code on your child's phone inside KidSafe -> Child -> Enter Code (or sign in with Parent email on their phone):",
                        fontSize = 13.sp,
                        color = MutedText
                    )
                    Surface(
                        color = TurquoisePrimary.copy(alpha = 0.12f),
                        shape = RoundedCornerShape(14.dp)
                    ) {
                        Text(
                            text = generatedPairingCode!!,
                            modifier = Modifier.padding(horizontal = 24.dp, vertical = 14.dp),
                            fontSize = 26.sp,
                            fontWeight = FontWeight.ExtraBold,
                            color = TurquoisePrimary
                        )
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = { generatedPairingCode = null },
                    colors = ButtonDefaults.buttonColors(containerColor = TurquoisePrimary)
                ) {
                    Text("Done")
                }
            }
        )
    }

    if (showMpinDialog) {
        AlertDialog(
            onDismissRequest = { if (!isSavingMpin) showMpinDialog = false },
            title = { Text("Quick Unlock MPIN", fontWeight = FontWeight.Bold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = "Set or one-tap generate a 4–6 digit MPIN. Use it on the child phone to unlock apps, open Unlock Mode, or allow KidSafe uninstall.",
                        fontSize = 12.sp,
                        color = MutedText
                    )
                    if (generatedMpinDisplay != null) {
                        Surface(
                            color = TurquoisePrimary.copy(alpha = 0.14f),
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(
                                modifier = Modifier.padding(vertical = 12.dp, horizontal = 16.dp),
                                horizontalAlignment = Alignment.CenterHorizontally
                            ) {
                                Text("Saved Active MPIN (Note this):", fontSize = 11.sp, color = MutedText)
                                Text(
                                    text = generatedMpinDisplay!!,
                                    fontSize = 26.sp,
                                    fontWeight = FontWeight.ExtraBold,
                                    color = TurquoisePrimary,
                                    letterSpacing = 6.sp
                                )
                            }
                        }
                    }

                    Button(
                        onClick = {
                            isSavingMpin = true
                            mpinDialogError = null
                            scope.launch {
                                try {
                                    val resp = ApiClient.create(serverUrl).setParentMpin(
                                        "Bearer $parentToken",
                                        SetParentMpinRequest(generate = true, length = 4)
                                    )
                                    if (resp.isSuccessful && resp.body()?.ok == true) {
                                        val pin = resp.body()?.mpin.orEmpty()
                                        if (pin.isNotBlank()) {
                                            MonitorManager.saveLocalMpinFromPlain(context, pin)
                                            generatedMpinDisplay = pin
                                        }
                                        mpinEnabled = resp.body()?.mpinEnabled == true
                                    } else {
                                        mpinDialogError = resp.body()?.error ?: "Unable to generate MPIN"
                                    }
                                } catch (e: Exception) {
                                    mpinDialogError = "Error: ${e.message}"
                                } finally {
                                    isSavingMpin = false
                                }
                            }
                        },
                        enabled = !isSavingMpin,
                        modifier = Modifier.fillMaxWidth(),
                        colors = ButtonDefaults.buttonColors(containerColor = IndigoPrimary)
                    ) {
                        Text(if (isSavingMpin) "Generating..." else "⚡ Auto-Generate 4-Digit MPIN", fontWeight = FontWeight.Bold)
                    }

                    OutlinedTextField(
                        value = mpinCustomInput,
                        onValueChange = { raw ->
                            mpinCustomInput = raw.filter { it.isDigit() }.take(6)
                            mpinDialogError = null
                        },
                        label = { Text("Or enter custom 4–6 digit PIN") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                        modifier = Modifier.fillMaxWidth()
                    )

                    if (mpinDialogError != null) {
                        Text(mpinDialogError!!, color = DangerRed, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                    }

                    if (mpinEnabled) {
                        TextButton(
                            onClick = {
                                isSavingMpin = true
                                mpinDialogError = null
                                scope.launch {
                                    try {
                                        val resp = ApiClient.create(serverUrl).setParentMpin(
                                            "Bearer $parentToken",
                                            SetParentMpinRequest(action = "clear")
                                        )
                                        if (resp.isSuccessful && resp.body()?.ok == true) {
                                            MonitorManager.clearLocalMpin(context)
                                            mpinEnabled = false
                                            generatedMpinDisplay = null
                                            mpinCustomInput = ""
                                        } else {
                                            mpinDialogError = resp.body()?.error ?: "Failed to disable MPIN"
                                        }
                                    } catch (e: Exception) {
                                        mpinDialogError = "Error: ${e.message}"
                                    } finally {
                                        isSavingMpin = false
                                    }
                                }
                            },
                            enabled = !isSavingMpin
                        ) {
                            Text("Disable MPIN", color = DangerRed, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        val clean = mpinCustomInput.trim()
                        if (!Regex("^\\d{4,6}$").matches(clean)) {
                            mpinDialogError = "Enter 4 to 6 digits or tap Auto-Generate"
                            return@Button
                        }
                        isSavingMpin = true
                        mpinDialogError = null
                        scope.launch {
                            try {
                                val resp = ApiClient.create(serverUrl).setParentMpin(
                                    "Bearer $parentToken",
                                    SetParentMpinRequest(mpin = clean)
                                )
                                if (resp.isSuccessful && resp.body()?.ok == true) {
                                    MonitorManager.saveLocalMpinFromPlain(context, clean)
                                    generatedMpinDisplay = clean
                                    mpinCustomInput = ""
                                    mpinEnabled = true
                                } else {
                                    mpinDialogError = resp.body()?.error ?: "Unable to save MPIN"
                                }
                            } catch (e: Exception) {
                                mpinDialogError = "Error: ${e.message}"
                            } finally {
                                isSavingMpin = false
                            }
                        }
                    },
                    enabled = !isSavingMpin && mpinCustomInput.isNotBlank(),
                    colors = ButtonDefaults.buttonColors(containerColor = TurquoisePrimary)
                ) {
                    Text("Save Custom MPIN")
                }
            },
            dismissButton = {
                OutlinedButton(onClick = { if (!isSavingMpin) showMpinDialog = false }) {
                    Text("Close")
                }
            }
        )
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .padding(horizontal = 16.dp)
    ) {
        Spacer(modifier = Modifier.height(14.dp))

        // Top Parent Bar
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column {
                KidSafeBrandLogo(fontSize = 24.sp)
                Text("Parent Console • $parentName", fontSize = 12.sp, color = MutedText)
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = { refreshChildren() }) {
                    Icon(Icons.Default.Refresh, contentDescription = "Refresh", tint = TurquoisePrimary)
                }
                IconButton(onClick = onSwitchToRoleSelection) {
                    Icon(Icons.Default.SwapHoriz, contentDescription = "Switch Device Mode", tint = MaterialTheme.colorScheme.onBackground)
                }
                IconButton(onClick = onLogout) {
                    Icon(Icons.AutoMirrored.Filled.Logout, contentDescription = "Sign Out", tint = DangerRed)
                }
            }
        }

        Spacer(modifier = Modifier.height(10.dp))

        // Parent Summary + Add Child CTA
        Card(
            shape = RoundedCornerShape(20.dp),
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
                Column(modifier = Modifier.weight(1f)) {
                    Text("Your Children (${childrenList.size})", fontWeight = FontWeight.ExtraBold, fontSize = 16.sp)
                    if (parentEmail.isNotBlank()) {
                        Text(parentEmail, fontSize = 12.sp, color = MutedText)
                    }
                }
                Button(
                    onClick = {
                        editingChild = null
                        showChildDialog = true
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = TurquoisePrimary),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("Add Child", fontWeight = FontWeight.Bold, fontSize = 13.sp)
                }
            }
        }

        if (errorMsg != null) {
            Spacer(modifier = Modifier.height(10.dp))
            Text(errorMsg!!, color = DangerRed, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
        }

        Spacer(modifier = Modifier.height(10.dp))

        // Quick Unlock MPIN Banner Card
        Card(
            shape = RoundedCornerShape(16.dp),
            colors = CardDefaults.cardColors(containerColor = IndigoPrimary.copy(alpha = 0.08f))
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "🔑 Parent Quick Unlock MPIN",
                        fontWeight = FontWeight.Bold,
                        fontSize = 13.sp,
                        color = MaterialTheme.colorScheme.onBackground
                    )
                    Text(
                        text = if (mpinEnabled) "Active (4–6 digit PIN synced to child devices)" else "Not set • Generate 1-tap PIN for app unlock & uninstall guard",
                        fontSize = 11.sp,
                        color = if (mpinEnabled) SuccessGreen else MutedText
                    )
                }
                Spacer(modifier = Modifier.width(8.dp))
                OutlinedButton(
                    onClick = {
                        mpinDialogError = null
                        showMpinDialog = true
                    },
                    shape = RoundedCornerShape(10.dp),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                ) {
                    Text(if (mpinEnabled) "Change MPIN" else "Set / Generate", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = IndigoPrimary)
                }
            }
        }

        Spacer(modifier = Modifier.height(12.dp))

        if (isLoading) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(color = TurquoisePrimary)
            }
        } else if (childrenList.isEmpty()) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Icon(Icons.Default.FamilyRestroom, contentDescription = null, tint = TurquoisePrimary, modifier = Modifier.size(60.dp))
                    Text("No kids added yet", fontWeight = FontWeight.Bold, fontSize = 17.sp)
                    Text(
                        text = "Tap 'Add Child' to create a child profile with their Name & Age.",
                        fontSize = 13.sp,
                        color = MutedText,
                        textAlign = TextAlign.Center
                    )
                }
            }
        } else {
            LazyColumn(
                verticalArrangement = Arrangement.spacedBy(12.dp),
                contentPadding = PaddingValues(bottom = 24.dp)
            ) {
                items(childrenList, key = { it.id }) { child ->
                    Card(
                        shape = RoundedCornerShape(20.dp),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                        elevation = CardDefaults.cardElevation(2.dp)
                    ) {
                        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                    Box(
                                        modifier = Modifier
                                            .size(50.dp)
                                            .clip(CircleShape)
                                            .background(TurquoisePrimary.copy(alpha = 0.14f)),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Text(
                                            text = child.name.take(1).uppercase(),
                                            fontSize = 20.sp,
                                            fontWeight = FontWeight.ExtraBold,
                                            color = TurquoisePrimary
                                        )
                                    }
                                    Column {
                                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                            Text(child.name, fontWeight = FontWeight.Bold, fontSize = 16.sp)
                                            AgePillBadge(age = child.age)
                                        }
                                        val batText = child.batteryLevel?.let { " • 🔋 $it%" } ?: ""
                                        Text(
                                            text = "${child.deviceModel ?: "Pending Setup"}$batText",
                                            fontSize = 12.sp,
                                            color = MutedText
                                        )
                                        Text(
                                            text = "Daily Screen Limit: ${child.dailyLimitMinutes / 60}h ${child.dailyLimitMinutes % 60}m",
                                            fontSize = 11.sp,
                                            color = TurquoisePrimary,
                                            fontWeight = FontWeight.SemiBold
                                        )
                                    }
                                }
                                Surface(
                                    color = (if (child.isOnline) SuccessGreen else MutedText).copy(alpha = 0.14f),
                                    shape = RoundedCornerShape(10.dp)
                                ) {
                                    Text(
                                        text = if (child.isOnline) "● Online" else "● Offline",
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = if (child.isOnline) SuccessGreen else MutedText
                                    )
                                }
                            }

                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Button(
                                        onClick = { onOpenAppLocks(child.id, child.name) },
                                        colors = ButtonDefaults.buttonColors(containerColor = TurquoisePrimary),
                                        shape = RoundedCornerShape(12.dp),
                                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                                        modifier = Modifier.weight(1f)
                                    ) {
                                        Icon(Icons.Default.LockClock, contentDescription = null, modifier = Modifier.size(16.dp))
                                        Spacer(modifier = Modifier.width(6.dp))
                                        Text("App Locks & Time", fontSize = 12.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                                    }
                                    OutlinedButton(
                                        onClick = { onOpenChildDashboard(child.id) },
                                        shape = RoundedCornerShape(12.dp),
                                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp)
                                    ) {
                                        Text("Reports", fontSize = 12.sp, maxLines = 1)
                                    }
                                }
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    OutlinedButton(
                                        onClick = {
                                            editingChild = child
                                            showChildDialog = true
                                        },
                                        shape = RoundedCornerShape(12.dp),
                                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 7.dp),
                                        modifier = Modifier.weight(1f)
                                    ) {
                                        Text("Edit Child & Age", fontSize = 12.sp, maxLines = 1)
                                    }
                                    OutlinedButton(
                                        onClick = {
                                            scope.launch {
                                                try {
                                                    val res = ApiClient.create(serverUrl).generatePairingCode(
                                                        "Bearer $parentToken",
                                                        GeneratePairingRequest(child.id)
                                                    )
                                                    if (res.isSuccessful && res.body()?.ok == true) {
                                                        generatedForChildName = child.name
                                                        generatedPairingCode = res.body()?.pairingCode
                                                    } else {
                                                        errorMsg = res.body()?.error ?: "Unable to generate pairing code"
                                                    }
                                                } catch (e: Exception) {
                                                    errorMsg = "Pairing code error: ${e.message}"
                                                }
                                            }
                                        },
                                        shape = RoundedCornerShape(12.dp),
                                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 7.dp),
                                        modifier = Modifier.weight(1f)
                                    ) {
                                        Text("Pair Code", fontSize = 12.sp, maxLines = 1)
                                    }
                                }
                                // Child Phone Anti-Uninstall Protection Toggle (Dedicated Child Phone Only)
                                Surface(
                                    color = if (child.preventUninstall) WarningAmber.copy(alpha = 0.14f) else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
                                    shape = RoundedCornerShape(12.dp),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(horizontal = 12.dp, vertical = 8.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.SpaceBetween
                                    ) {
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                text = "🛡️ Prevent Uninstall (Child Phone Only)",
                                                fontSize = 12.sp,
                                                fontWeight = FontWeight.Bold,
                                                color = MaterialTheme.colorScheme.onBackground
                                            )
                                            Text(
                                                text = if (child.preventUninstall) "Blocks uninstall/admin off without MPIN" else "Off (Keep OFF on personal UPI phones)",
                                                fontSize = 10.sp,
                                                color = if (child.preventUninstall) WarningAmber else MutedText
                                            )
                                        }
                                        Switch(
                                            checked = child.preventUninstall,
                                            enabled = togglingSecurityChildId != child.id,
                                            onCheckedChange = { newVal ->
                                                togglingSecurityChildId = child.id
                                                scope.launch {
                                                    try {
                                                        val res = ApiClient.create(serverUrl).updateChildSecurity(
                                                            "Bearer $parentToken",
                                                            UpdateChildSecurityRequest(child.id, newVal)
                                                        )
                                                        if (res.isSuccessful && res.body()?.ok == true) {
                                                            childrenList = childrenList.map { c ->
                                                                if (c.id == child.id) (res.body()?.child ?: c.copy(preventUninstall = newVal)) else c
                                                            }
                                                        } else {
                                                            errorMsg = res.body()?.error ?: "Unable to update security setting"
                                                        }
                                                    } catch (e: Exception) {
                                                        errorMsg = "Security update error: ${e.message}"
                                                    } finally {
                                                        togglingSecurityChildId = null
                                                    }
                                                }
                                            }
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
}

@Composable
private fun AgePillBadge(age: Int) {
    val safeAge = age.coerceIn(3, 18)
    Surface(
        color = TurquoisePrimary.copy(alpha = 0.15f),
        shape = RoundedCornerShape(8.dp)
    ) {
        Text(
            text = "Age $safeAge",
            modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
            fontSize = 11.sp,
            fontWeight = FontWeight.Bold,
            color = TurquoisePrimary
        )
    }
}

/**
 * Shared Add/Edit Child Dialog with proper Age Picker (3-18 yrs),
 * age-group quick chips, and age-smart daily screen limit recommendation.
 */
@Composable
fun AddOrEditChildDialog(
    existingChild: ChildDto?,
    isSaving: Boolean,
    confirmLabel: String,
    onDismiss: () -> Unit,
    onSave: (name: String, age: Int, dailyLimitMinutes: Int) -> Unit
) {
    var name by remember { mutableStateOf(existingChild?.name ?: "") }
    var age by remember { mutableStateOf((existingChild?.age ?: 10).coerceIn(3, 18)) }
    var dailyLimit by remember {
        mutableStateOf(
            existingChild?.dailyLimitMinutes ?: MonitorManager.suggestedDailyLimitForAge(age)
        )
    }
    var validationError by remember { mutableStateOf<String?>(null) }

    fun applyAge(newAge: Int) {
        val clamped = newAge.coerceIn(3, 18)
        age = clamped
        if (existingChild == null) {
            dailyLimit = MonitorManager.suggestedDailyLimitForAge(clamped)
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                text = if (existingChild == null) "Add Child Profile" else "Edit Child & Age",
                fontWeight = FontWeight.Bold,
                fontSize = 18.sp
            )
        },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                OutlinedTextField(
                    value = name,
                    onValueChange = {
                        name = it
                        validationError = null
                    },
                    label = { Text("Child's Name") },
                    placeholder = { Text("e.g. Aarav, Devanshi") },
                    leadingIcon = { Icon(Icons.Default.Person, contentDescription = null, tint = TurquoisePrimary) },
                    singleLine = true,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth()
                )

                // Exact Age Stepper (3 to 18)
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Child Age (3–18 Years)", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = MutedText)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(MaterialTheme.colorScheme.background)
                            .padding(horizontal = 10.dp, vertical = 6.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        OutlinedIconButton(onClick = { applyAge(age - 1) }, enabled = age > 3) {
                            Icon(Icons.Default.Remove, contentDescription = "Decrease age")
                        }
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text("$age Years", fontSize = 18.sp, fontWeight = FontWeight.ExtraBold, color = TurquoisePrimary)
                            Text(
                                text = when {
                                    age <= 7 -> "Young Kid • Rec: 1h/day"
                                    age <= 12 -> "Tween • Rec: 2h/day"
                                    else -> "Teen • Rec: 3h/day"
                                },
                                fontSize = 11.sp,
                                color = MutedText
                            )
                        }
                        OutlinedIconButton(onClick = { applyAge(age + 1) }, enabled = age < 18) {
                            Icon(Icons.Default.Add, contentDescription = "Increase age")
                        }
                    }

                    // Age Group Presets
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        listOf(5 to "3–7y", 10 to "8–12y", 15 to "13–18y").forEach { (presetAge, label) ->
                            val inBand = (presetAge == 5 && age <= 7) ||
                                (presetAge == 10 && age in 8..12) ||
                                (presetAge == 15 && age >= 13)
                            Surface(
                                modifier = Modifier
                                    .weight(1f)
                                    .clickable { applyAge(presetAge) },
                                shape = RoundedCornerShape(10.dp),
                                color = if (inBand) TurquoisePrimary.copy(alpha = 0.16f) else MaterialTheme.colorScheme.background,
                                border = BorderStroke(1.dp, if (inBand) TurquoisePrimary else MutedText.copy(alpha = 0.25f))
                            ) {
                                Text(
                                    text = label,
                                    modifier = Modifier.padding(vertical = 6.dp),
                                    textAlign = TextAlign.Center,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = if (inBand) TurquoisePrimary else MutedText
                                )
                            }
                        }
                    }
                }

                // Daily Screen Time Limit Presets
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = "Daily Screen Time Limit: ${dailyLimit / 60}h ${dailyLimit % 60}m",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        color = MutedText
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        listOf(60 to "1h", 90 to "1.5h", 120 to "2h", 180 to "3h", 240 to "4h").forEach { (mins, text) ->
                            val selected = dailyLimit == mins
                            Surface(
                                modifier = Modifier
                                    .weight(1f)
                                    .clickable { dailyLimit = mins },
                                shape = RoundedCornerShape(10.dp),
                                color = if (selected) TurquoisePrimary else MaterialTheme.colorScheme.background
                            ) {
                                Text(
                                    text = text,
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

                if (validationError != null) {
                    Text(validationError!!, color = DangerRed, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val clean = name.trim()
                    if (clean.isEmpty()) {
                        validationError = "Please enter child's name"
                        return@Button
                    }
                    onSave(clean, age.coerceIn(3, 18), dailyLimit)
                },
                enabled = !isSaving,
                colors = ButtonDefaults.buttonColors(containerColor = TurquoisePrimary)
            ) {
                Text(if (isSaving) "Saving..." else confirmLabel, fontWeight = FontWeight.Bold)
            }
        },
        dismissButton = {
            OutlinedButton(onClick = onDismiss, enabled = !isSaving) {
                Text("Cancel")
            }
        }
    )
}
