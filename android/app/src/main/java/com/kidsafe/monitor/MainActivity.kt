package com.kidsafe.monitor

import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigation.compose.*
import com.kidsafe.monitor.data.local.SecurePrefs
import com.kidsafe.monitor.data.remote.ApiClient
import com.kidsafe.monitor.data.remote.PasswordLoginRequest
import com.kidsafe.monitor.service.MonitorManager
import com.kidsafe.monitor.ui.*
import com.kidsafe.monitor.ui.theme.DangerRed
import com.kidsafe.monitor.ui.theme.IndigoPrimary
import com.kidsafe.monitor.ui.theme.KidSafeTheme
import com.kidsafe.monitor.ui.theme.MutedText
import kotlinx.coroutines.launch
import java.security.MessageDigest

sealed class Screen(val route: String, val title: String, val icon: ImageVector) {
    object ModeSelection : Screen("mode_selection", "Select Mode", Icons.Default.Devices)
    object AuthLogin : Screen("auth_login", "Sign In", Icons.Default.Login)
    object ChildPicker : Screen("child_picker", "Select Child", Icons.Default.ChildCare)
    object ParentConsole : Screen("parent_console", "Parent Home", Icons.Default.FamilyRestroom)
    object AppLocks : Screen("app_locks", "App Locks", Icons.Default.Lock)
    object ParentHome : Screen("parent_home", "Kid Mode", Icons.Default.Dashboard)
    object Timeline : Screen("timeline", "Timeline", Icons.Default.Timeline)
    object ChildSetup : Screen("child_setup", "Device Setup", Icons.Default.PhoneAndroid)
    object ParentPortal : Screen("parent_portal", "Parent Mode", Icons.Default.SupervisorAccount)
}

class MainActivity : ComponentActivity() {

    private val screenReceiver = object : android.content.BroadcastReceiver() {
        override fun onReceive(context: android.content.Context?, intent: android.content.Intent?) {
            if (context != null && (intent?.action == android.content.Intent.ACTION_SCREEN_OFF || intent?.action == android.content.Intent.ACTION_USER_PRESENT)) {
                com.kidsafe.monitor.service.MonitorManager.syncNow(context)
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (intent.getBooleanExtra("extra_open_unlock_mode", false)) {
            recreate()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        try {
            val filter = android.content.IntentFilter().apply {
                addAction(android.content.Intent.ACTION_SCREEN_OFF)
                addAction(android.content.Intent.ACTION_USER_PRESENT)
            }
            registerReceiver(screenReceiver, filter)
        } catch (_: Exception) {}

        if (com.kidsafe.monitor.service.MonitorManager.isConsentGranted(this)) {
            com.kidsafe.monitor.service.MonitorManager.showPersistentNotification(this)
            com.kidsafe.monitor.service.MonitorManager.schedulePeriodicSync(this)
            com.kidsafe.monitor.service.MonitorManager.scheduleBackgroundHeartbeat(this)
        }

        setContent {
            KidSafeTheme {
                val context = this
                val prefs = remember { context.getSharedPreferences("kidsafe_prefs", Context.MODE_PRIVATE) }
                val coroutineScope = rememberCoroutineScope()
                val navController = rememberNavController()

                val openUnlockModeNow = remember {
                    intent?.getBooleanExtra("extra_open_unlock_mode", false) == true &&
                        System.currentTimeMillis() < prefs.getLong("temp_mpin_unlock_mode_until", 0L)
                }
                var isParentModeUnlocked by remember {
                    mutableStateOf(openUnlockModeNow && SecurePrefs.getSecret(context, "parent_session_token").trim().isNotBlank())
                }
                var parentSessionToken by remember {
                    mutableStateOf(SecurePrefs.getSecret(context, "parent_session_token").trim())
                }
                var selectedRoleForAuth by remember { mutableStateOf("parent") }
                var selectedPortalChildId by remember { mutableStateOf<String?>(null) }
                var selectedAppLocksChildName by remember { mutableStateOf("Child") }
                var showParentLoginDialog by remember { mutableStateOf(false) }

                val initialRoute = remember {
                    val savedMode = prefs.getString("device_mode", "") ?: ""
                    val rememberMe = prefs.getBoolean("remember_me", false)
                    val savedToken = SecurePrefs.getSecret(context, "parent_session_token").trim()
                    val isChildActive = savedMode == "child" ||
                        (savedMode.isBlank() && (MonitorManager.isDeviceConnected(context) || MonitorManager.isConsentGranted(context)))
                    when {
                        openUnlockModeNow && savedToken.isNotBlank() -> Screen.ParentConsole.route
                        openUnlockModeNow -> Screen.ChildSetup.route
                        isChildActive -> Screen.ParentHome.route
                        savedMode == "parent" && rememberMe && savedToken.isNotBlank() -> Screen.ParentConsole.route
                        else -> Screen.ModeSelection.route
                    }
                }

                val hasLocalMpin = remember(showParentLoginDialog) { MonitorManager.hasLocalMpin(context) }
                var useMpinForParentDialog by remember(showParentLoginDialog) { mutableStateOf(MonitorManager.hasLocalMpin(context)) }
                var parentMpinInput by remember { mutableStateOf("") }
                var loginEmail by remember {
                    mutableStateOf(prefs.getString("parent_email", "") ?: "")
                }
                var loginPassword by remember { mutableStateOf("") }
                var isPasswordVisible by remember { mutableStateOf(false) }
                var isAuthenticating by remember { mutableStateOf(false) }
                var loginError by remember { mutableStateOf<String?>(null) }

                val navBackStackEntry by navController.currentBackStackEntryAsState()
                val currentRoute = navBackStackEntry?.destination?.route

                val kidBottomNavItems = listOf(
                    Screen.ParentHome,
                    Screen.Timeline,
                    Screen.ChildSetup,
                    Screen.ParentPortal
                )
                val showKidBottomBar = currentRoute == Screen.ParentHome.route ||
                    currentRoute == Screen.Timeline.route ||
                    currentRoute == Screen.ChildSetup.route

                // Guardian Authentication Dialog for entering Parent Mode
                if (showParentLoginDialog) {
                    AlertDialog(
                        onDismissRequest = {
                            if (!isAuthenticating) {
                                showParentLoginDialog = false
                                loginPassword = ""
                                parentMpinInput = ""
                                loginError = null
                            }
                        },
                        title = {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(
                                    imageVector = Icons.Default.Lock,
                                    contentDescription = null,
                                    tint = IndigoPrimary,
                                    modifier = Modifier.size(24.dp)
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(
                                    text = "Parent Authentication",
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 18.sp
                                )
                            }
                        },
                        text = {
                            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                                if (hasLocalMpin) {
                                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        FilterChip(
                                            selected = useMpinForParentDialog,
                                            onClick = {
                                                useMpinForParentDialog = true
                                                loginError = null
                                            },
                                            label = { Text("Quick MPIN", fontSize = 12.sp) }
                                        )
                                        FilterChip(
                                            selected = !useMpinForParentDialog,
                                            onClick = {
                                                useMpinForParentDialog = false
                                                loginError = null
                                            },
                                            label = { Text("Email & Password", fontSize = 12.sp) }
                                        )
                                    }
                                }

                                if (useMpinForParentDialog && hasLocalMpin) {
                                    Text(
                                        text = "Enter your 4–6 digit Parent MPIN to open Parent Unlock Mode.",
                                        fontSize = 13.sp,
                                        color = MutedText,
                                        lineHeight = 18.sp
                                    )
                                    OutlinedTextField(
                                        value = parentMpinInput,
                                        onValueChange = { raw ->
                                            parentMpinInput = raw.filter { it.isDigit() }.take(6)
                                            loginError = null
                                        },
                                        label = { Text("4–6 Digit Parent MPIN") },
                                        leadingIcon = {
                                            Icon(Icons.Default.VpnKey, contentDescription = null, tint = IndigoPrimary)
                                        },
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
                                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                                        singleLine = true,
                                        modifier = Modifier.fillMaxWidth()
                                    )
                                } else {
                                    Text(
                                        text = "Enter your parent email and password to open the Parent Control Console right inside the app.",
                                        fontSize = 13.sp,
                                        color = MutedText,
                                        lineHeight = 18.sp
                                    )

                                    OutlinedTextField(
                                        value = loginEmail,
                                        onValueChange = { loginEmail = it },
                                        label = { Text("Parent Email") },
                                        leadingIcon = {
                                            Icon(Icons.Default.Email, contentDescription = null, tint = IndigoPrimary)
                                        },
                                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email),
                                        singleLine = true,
                                        modifier = Modifier.fillMaxWidth()
                                    )

                                    OutlinedTextField(
                                        value = loginPassword,
                                        onValueChange = {
                                            loginPassword = it
                                            loginError = null
                                        },
                                        label = { Text("Parent Password") },
                                        leadingIcon = {
                                            Icon(Icons.Default.VpnKey, contentDescription = null, tint = IndigoPrimary)
                                        },
                                        trailingIcon = {
                                            IconButton(onClick = { isPasswordVisible = !isPasswordVisible }) {
                                                Icon(
                                                    imageVector = if (isPasswordVisible) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                                                    contentDescription = if (isPasswordVisible) "Hide password" else "Show password",
                                                    tint = MutedText
                                                )
                                            }
                                        },
                                        visualTransformation = if (isPasswordVisible) VisualTransformation.None else PasswordVisualTransformation(),
                                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                                        singleLine = true,
                                        modifier = Modifier.fillMaxWidth()
                                    )
                                }

                                if (loginError != null) {
                                    Text(
                                        text = loginError!!,
                                        color = DangerRed,
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                }
                            }
                        },
                        confirmButton = {
                            Button(
                                onClick = {
                                    if (useMpinForParentDialog && hasLocalMpin) {
                                        val cleanPin = parentMpinInput.trim()
                                        if (!Regex("^\\d{4,6}$").matches(cleanPin)) {
                                            loginError = "Enter your 4–6 digit numeric MPIN"
                                            return@Button
                                        }
                                        if (!MonitorManager.verifyLocalMpin(context, cleanPin)) {
                                            loginError = "Incorrect Parent MPIN"
                                            return@Button
                                        }
                                        val savedToken = SecurePrefs.getSecret(context, "parent_session_token").trim()
                                        prefs.edit().putLong("temp_mpin_unlock_mode_until", System.currentTimeMillis() + 5 * 60_000L).apply()
                                        showParentLoginDialog = false
                                        parentMpinInput = ""
                                        if (savedToken.isNotBlank()) {
                                            parentSessionToken = savedToken
                                            isParentModeUnlocked = true
                                            navController.navigate(Screen.ParentConsole.route)
                                        } else {
                                            navController.navigate(Screen.ChildSetup.route)
                                        }
                                        return@Button
                                    }

                                    val email = loginEmail.trim().lowercase()
                                    val pwd = loginPassword.trim()
                                    if (email.isEmpty() || pwd.isEmpty()) {
                                        loginError = "Please enter both email and password"
                                        return@Button
                                    }
                                    isAuthenticating = true
                                    loginError = null

                                    coroutineScope.launch {
                                        try {
                                            val rawUrl = prefs.getString("server_url", "https://kidsafe.railplus.in") ?: "https://kidsafe.railplus.in"
                                            val serverUrl = if (rawUrl.startsWith("https://")) rawUrl else "https://kidsafe.railplus.in"
                                            val api = ApiClient.create(serverUrl)
                                            val resp = api.loginWithPassword(PasswordLoginRequest(email, pwd))

                                            if (resp.isSuccessful && resp.body()?.ok == true) {
                                                val token = resp.body()?.token?.trim().orEmpty()
                                                if (token.isBlank()) {
                                                    loginError = "Authentication token missing from server"
                                                    return@launch
                                                }
                                                val md = MessageDigest.getInstance("SHA-256")
                                                val hash = md.digest(pwd.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }
                                                prefs.edit()
                                                    .putString("parent_email", email)
                                                    .putBoolean("parent_mpin_enabled", resp.body()?.parent?.mpinEnabled == true)
                                                    .apply()
                                                SecurePrefs.putSecret(context, "guardian_pwd_hash", hash)
                                                SecurePrefs.putSecret(context, "parent_session_token", token)

                                                parentSessionToken = token
                                                isParentModeUnlocked = true
                                                showParentLoginDialog = false
                                                loginPassword = ""
                                                navController.navigate(Screen.ParentConsole.route)
                                            } else {
                                                loginError = resp.body()?.error ?: "Invalid email or password"
                                            }
                                        } catch (e: Exception) {
                                            // Offline fallback
                                            val md = MessageDigest.getInstance("SHA-256")
                                            val hash = md.digest(pwd.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }
                                            val storedHash = SecurePrefs.getSecret(context, "guardian_pwd_hash")
                                            val storedEmail = prefs.getString("parent_email", "") ?: ""
                                            val savedToken = SecurePrefs.getSecret(context, "parent_session_token").trim()

                                            if (storedHash.isNotEmpty() && hash == storedHash &&
                                                savedToken.isNotBlank() &&
                                                (storedEmail.isEmpty() || storedEmail.equals(email, ignoreCase = true))
                                            ) {
                                                parentSessionToken = savedToken
                                                isParentModeUnlocked = true
                                                showParentLoginDialog = false
                                                loginPassword = ""
                                                navController.navigate(Screen.ParentConsole.route)
                                            } else {
                                                loginError = "Verification failed: ${e.message ?: "Unable to connect"}"
                                            }
                                        } finally {
                                            isAuthenticating = false
                                        }
                                    }
                                },
                                enabled = !isAuthenticating,
                                shape = RoundedCornerShape(10.dp),
                                colors = ButtonDefaults.buttonColors(containerColor = IndigoPrimary)
                            ) {
                                if (isAuthenticating) {
                                    CircularProgressIndicator(
                                        color = Color.White,
                                        modifier = Modifier.size(16.dp),
                                        strokeWidth = 2.dp
                                    )
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text("Verifying...")
                                } else {
                                    Text(if (useMpinForParentDialog && hasLocalMpin) "Unlock Mode" else "Unlock Parent Mode", fontWeight = FontWeight.Bold)
                                }
                            }
                        },
                        dismissButton = {
                            OutlinedButton(
                                onClick = {
                                    showParentLoginDialog = false
                                    loginPassword = ""
                                    parentMpinInput = ""
                                    loginError = null
                                },
                                enabled = !isAuthenticating,
                                shape = RoundedCornerShape(10.dp)
                            ) {
                                Text("Cancel", color = MutedText)
                            }
                        }
                    )
                }

                Scaffold(
                    bottomBar = {
                        // Show bottom bar only inside Kid Mode views
                        if (showKidBottomBar) {
                            NavigationBar {
                                kidBottomNavItems.forEach { screen ->
                                    val selected = currentRoute == screen.route
                                    NavigationBarItem(
                                        icon = { Icon(screen.icon, contentDescription = screen.title) },
                                        label = { Text(screen.title) },
                                        selected = selected,
                                        onClick = {
                                            if (screen == Screen.ParentPortal) {
                                                if (isParentModeUnlocked) {
                                                    navController.navigate(Screen.ParentConsole.route)
                                                } else {
                                                    showParentLoginDialog = true
                                                }
                                            } else if (currentRoute != screen.route) {
                                                navController.navigate(screen.route) {
                                                    popUpTo(Screen.ParentHome.route) {
                                                        saveState = true
                                                    }
                                                    launchSingleTop = true
                                                    restoreState = true
                                                }
                                            }
                                        },
                                        colors = NavigationBarItemDefaults.colors(
                                            selectedIconColor = IndigoPrimary,
                                            indicatorColor = IndigoPrimary.copy(alpha = 0.12f)
                                        )
                                    )
                                }
                            }
                        }
                    }
                ) { innerPadding ->
                    NavHost(
                        navController = navController,
                        startDestination = initialRoute,
                        modifier = Modifier.padding(innerPadding)
                    ) {
                        composable(Screen.ModeSelection.route) {
                            ModeSelectionScreen(
                                onSelectParent = {
                                    selectedRoleForAuth = "parent"
                                    val savedTok = SecurePrefs.getSecret(context, "parent_session_token").trim()
                                    val rem = prefs.getBoolean("remember_me", false)
                                    if (rem && savedTok.isNotBlank()) {
                                        parentSessionToken = savedTok
                                        prefs.edit().putString("device_mode", "parent").apply()
                                        navController.navigate(Screen.ParentConsole.route) {
                                            popUpTo(0) { inclusive = true }
                                        }
                                    } else {
                                        navController.navigate(Screen.AuthLogin.route)
                                    }
                                },
                                onSelectChild = {
                                    selectedRoleForAuth = "child"
                                    navController.navigate(Screen.AuthLogin.route)
                                }
                            )
                        }

                        composable(Screen.AuthLogin.route) {
                            LoginAndSignUpScreen(
                                selectedRole = selectedRoleForAuth,
                                onBackToRoleSelect = {
                                    navController.navigate(Screen.ModeSelection.route) {
                                        popUpTo(0) { inclusive = true }
                                    }
                                },
                                onParentSignedIn = { token, _, _ ->
                                    parentSessionToken = token
                                    isParentModeUnlocked = true
                                    navController.navigate(Screen.ParentConsole.route) {
                                        popUpTo(0) { inclusive = true }
                                    }
                                },
                                onChildSignedInForPicker = { token, _, _ ->
                                    parentSessionToken = token
                                    navController.navigate(Screen.ChildPicker.route)
                                },
                                onChildPairedByCode = {
                                    navController.navigate(Screen.ParentHome.route) {
                                        popUpTo(0) { inclusive = true }
                                    }
                                }
                            )
                        }

                        composable(Screen.ChildPicker.route) {
                            val rawUrl = prefs.getString("server_url", "https://kidsafe.railplus.in") ?: "https://kidsafe.railplus.in"
                            val serverUrl = if (rawUrl.startsWith("https://")) rawUrl else "https://kidsafe.railplus.in"
                            val effTok = if (parentSessionToken.isNotBlank()) parentSessionToken else SecurePrefs.getSecret(context, "parent_session_token").trim()
                            ChildSelectorAndAgeScreen(
                                parentToken = effTok,
                                serverUrl = serverUrl,
                                onBack = { navController.popBackStack() },
                                onChildLinked = {
                                    navController.navigate(Screen.ParentHome.route) {
                                        popUpTo(0) { inclusive = true }
                                    }
                                }
                            )
                        }

                        composable(Screen.ParentConsole.route) {
                            val rawUrl = prefs.getString("server_url", "https://kidsafe.railplus.in") ?: "https://kidsafe.railplus.in"
                            val serverUrl = if (rawUrl.startsWith("https://")) rawUrl else "https://kidsafe.railplus.in"
                            val effTok = if (parentSessionToken.isNotBlank()) parentSessionToken else SecurePrefs.getSecret(context, "parent_session_token").trim()
                            ParentHomeScreen(
                                parentToken = effTok,
                                serverUrl = serverUrl,
                                onOpenAppLocks = { childId, childName ->
                                    selectedPortalChildId = childId
                                    selectedAppLocksChildName = childName
                                    navController.navigate(Screen.AppLocks.route)
                                },
                                onOpenChildDashboard = { childId ->
                                    selectedPortalChildId = childId
                                    navController.navigate(Screen.ParentPortal.route)
                                },
                                onSwitchToRoleSelection = {
                                    if ((prefs.getString("device_mode", "") ?: "") == "child") {
                                        isParentModeUnlocked = false
                                        navController.navigate(Screen.ParentHome.route) {
                                            popUpTo(0) { inclusive = true }
                                        }
                                    } else {
                                        prefs.edit().remove("device_mode").apply()
                                        navController.navigate(Screen.ModeSelection.route) {
                                            popUpTo(0) { inclusive = true }
                                        }
                                    }
                                },
                                onLogout = {
                                    isParentModeUnlocked = false
                                    parentSessionToken = ""
                                    prefs.edit().putBoolean("remember_me", false).remove("device_mode").apply()
                                    SecurePrefs.putSecret(context, "parent_session_token", "")
                                    navController.navigate(Screen.ModeSelection.route) {
                                        popUpTo(0) { inclusive = true }
                                    }
                                }
                            )
                        }

                        composable(Screen.AppLocks.route) {
                            val rawUrl = prefs.getString("server_url", "https://kidsafe.railplus.in") ?: "https://kidsafe.railplus.in"
                            val serverUrl = if (rawUrl.startsWith("https://")) rawUrl else "https://kidsafe.railplus.in"
                            val effTok = if (parentSessionToken.isNotBlank()) parentSessionToken else SecurePrefs.getSecret(context, "parent_session_token").trim()
                            val targetChildId = selectedPortalChildId ?: ""
                            AppLocksManagerScreen(
                                childId = targetChildId,
                                childName = selectedAppLocksChildName,
                                parentToken = effTok,
                                serverUrl = serverUrl,
                                onBack = { navController.popBackStack() },
                                onOpenWebPortal = { navController.navigate(Screen.ParentPortal.route) }
                            )
                        }

                        composable(Screen.ParentHome.route) {
                            ParentDashboardScreen(
                                onNavigateTimeline = { navController.navigate(Screen.Timeline.route) },
                                onNavigateLimits = { navController.navigate(Screen.ParentHome.route) },
                                onSwitchParentMode = {
                                    if (isParentModeUnlocked) {
                                        navController.navigate(Screen.ParentConsole.route)
                                    } else {
                                        showParentLoginDialog = true
                                    }
                                }
                            )
                        }
                        composable(Screen.Timeline.route) {
                            TimelineScreen(onBack = { navController.popBackStack() })
                        }
                        composable(Screen.ChildSetup.route) {
                            ChildConsentScreen(
                                onNavigateHome = {
                                    navController.navigate(Screen.ParentHome.route) {
                                        popUpTo(Screen.ParentHome.route) {
                                            saveState = true
                                        }
                                        launchSingleTop = true
                                        restoreState = true
                                    }
                                },
                                onSwitchMode = {
                                    isParentModeUnlocked = false
                                    navController.navigate(Screen.ModeSelection.route) {
                                        popUpTo(0) { inclusive = true }
                                    }
                                }
                            )
                        }
                        composable(Screen.ParentPortal.route) {
                            val rawUrl = prefs.getString("server_url", "https://kidsafe.railplus.in") ?: "https://kidsafe.railplus.in"
                            val serverUrl = if (rawUrl.startsWith("https://")) rawUrl else "https://kidsafe.railplus.in"
                            val savedToken = SecurePrefs.getSecret(context, "parent_session_token")
                            val effectiveToken = if (parentSessionToken.isNotBlank()) parentSessionToken else savedToken
                            ParentPortalScreen(
                                serverUrl = serverUrl,
                                sessionToken = effectiveToken,
                                selectedChildId = selectedPortalChildId,
                                onExitKidMode = {
                                    if ((prefs.getString("device_mode", "") ?: "") == "parent") {
                                        navController.navigate(Screen.ParentConsole.route) {
                                            popUpTo(Screen.ParentConsole.route) { inclusive = true }
                                        }
                                    } else {
                                        isParentModeUnlocked = false
                                        navController.navigate(Screen.ParentHome.route) {
                                            popUpTo(0) { inclusive = true }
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

    override fun onDestroy() {
        super.onDestroy()
        try {
            unregisterReceiver(screenReceiver)
        } catch (_: Exception) {}
    }
}
