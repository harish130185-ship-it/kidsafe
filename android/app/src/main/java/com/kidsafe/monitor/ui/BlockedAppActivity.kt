package com.kidsafe.monitor.ui

import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.HourglassDisabled
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.LockOpen
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kidsafe.monitor.data.local.SecurePrefs
import com.kidsafe.monitor.data.remote.ApiClient
import com.kidsafe.monitor.data.remote.PasswordLoginRequest
import com.kidsafe.monitor.ui.theme.DangerRed
import com.kidsafe.monitor.ui.theme.IndigoPrimary
import com.kidsafe.monitor.ui.theme.KidSafeTheme
import com.kidsafe.monitor.ui.theme.MutedText
import kotlinx.coroutines.launch
import java.security.MessageDigest

class BlockedAppActivity : ComponentActivity() {

    companion object {
        const val EXTRA_PACKAGE = "extra_package"
        const val EXTRA_APP_NAME = "extra_app_name"
        const val EXTRA_REASON = "extra_reason" // "locked" | "timelock" | "schedule" | "overlimit"
        const val EXTRA_USED_MINS = "extra_used_mins"
        const val EXTRA_LIMIT_MINS = "extra_limit_mins"
        const val EXTRA_LOCK_REMAINING_MINS = "extra_lock_remaining_mins"
        const val EXTRA_SCHEDULE_WINDOW = "extra_schedule_window"
    }

    private fun goHome() {
        val homeIntent = Intent(Intent.ACTION_MAIN).apply {
            addCategory(Intent.CATEGORY_HOME)
            flags = Intent.FLAG_ACTIVITY_NEW_TASK
        }
        startActivity(homeIntent)
        finish()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        renderFromIntent(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        renderFromIntent(intent)
    }

    private fun renderFromIntent(currentIntent: Intent?) {
        val targetPackage = currentIntent?.getStringExtra(EXTRA_PACKAGE).orEmpty()
        val appName = currentIntent?.getStringExtra(EXTRA_APP_NAME).orEmpty().ifBlank { "This App" }
        val reason = currentIntent?.getStringExtra(EXTRA_REASON).orEmpty().ifBlank { "locked" }
        val usedMins = currentIntent?.getIntExtra(EXTRA_USED_MINS, 0) ?: 0
        val limitMins = currentIntent?.getIntExtra(EXTRA_LIMIT_MINS, 0) ?: 0
        val lockRemainingMins = currentIntent?.getIntExtra(EXTRA_LOCK_REMAINING_MINS, 0) ?: 0
        val scheduleWindow = currentIntent?.getStringExtra(EXTRA_SCHEDULE_WINDOW).orEmpty()

        setContent {
            KidSafeTheme {
                val context = this
                val prefs = remember { context.getSharedPreferences("kidsafe_prefs", Context.MODE_PRIVATE) }
                val scope = rememberCoroutineScope()

                var showUnlockDialog by remember { mutableStateOf(false) }
                var emailInput by remember { mutableStateOf(prefs.getString("parent_email", "") ?: "") }
                var passwordInput by remember { mutableStateOf("") }
                var showPassword by remember { mutableStateOf(false) }
                var isVerifying by remember { mutableStateOf(false) }
                var unlockError by remember { mutableStateOf<String?>(null) }

                BackHandler {
                    goHome()
                }

                val isOverlimit = reason == "overlimit"
                val isTimerLock = reason == "timelock"
                val isScheduleLock = reason == "schedule"

                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = MaterialTheme.colorScheme.background
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(28.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center
                    ) {
                        Box(
                            modifier = Modifier
                                .size(92.dp)
                                .clip(CircleShape)
                                .background(DangerRed.copy(alpha = 0.14f)),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = if (isOverlimit || isTimerLock || isScheduleLock) Icons.Default.HourglassDisabled else Icons.Default.Lock,
                                contentDescription = "Locked",
                                tint = DangerRed,
                                modifier = Modifier.size(46.dp)
                            )
                        }

                        Spacer(modifier = Modifier.height(22.dp))

                        Surface(
                            color = DangerRed.copy(alpha = 0.12f),
                            shape = RoundedCornerShape(20.dp)
                        ) {
                            Text(
                                text = when {
                                    isOverlimit -> "DAILY TIME LIMIT REACHED"
                                    isTimerLock -> "TIME LOCK ACTIVE"
                                    isScheduleLock -> "SCHEDULED LOCK WINDOW"
                                    else -> "APP LOCKED BY PARENT"
                                },
                                color = DangerRed,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.ExtraBold,
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp)
                            )
                        }

                        Spacer(modifier = Modifier.height(14.dp))

                        Text(
                            text = when {
                                isOverlimit -> "$appName Time Over"
                                isTimerLock -> "$appName Time Locked"
                                isScheduleLock -> "$appName Paused Now"
                                else -> "$appName is Locked"
                            },
                            fontSize = 24.sp,
                            fontWeight = FontWeight.ExtraBold,
                            color = MaterialTheme.colorScheme.onBackground,
                            textAlign = TextAlign.Center
                        )

                        Spacer(modifier = Modifier.height(10.dp))

                        Text(
                            text = when {
                                isOverlimit -> "Today's ${limitMins}m daily limit for $appName has been reached (${usedMins}m used). Access is paused until tomorrow or unlocked by a parent."
                                isTimerLock -> "$appName is under a timed lock by your parent. It will unlock automatically in about ${lockRemainingMins.coerceAtLeast(1)} minute(s)."
                                isScheduleLock -> "$appName is paused during your parent's scheduled time window${if (scheduleWindow.isNotBlank()) " ($scheduleWindow)" else ""}."
                                else -> "Your parent has locked $appName on this device. Take a break or ask your parent to unlock it from the KidSafe Parent Console."
                            },
                            fontSize = 14.sp,
                            color = MutedText,
                            textAlign = TextAlign.Center,
                            lineHeight = 20.sp
                        )

                        Spacer(modifier = Modifier.height(28.dp))

                        Button(
                            onClick = { goHome() },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(50.dp),
                            shape = RoundedCornerShape(14.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = IndigoPrimary)
                        ) {
                            Icon(imageVector = Icons.Default.Home, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("Go Back to Home Screen", fontWeight = FontWeight.Bold, fontSize = 15.sp)
                        }

                        Spacer(modifier = Modifier.height(12.dp))

                        if (targetPackage.isNotBlank()) {
                            OutlinedButton(
                                onClick = {
                                    unlockError = null
                                    showUnlockDialog = true
                                },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(46.dp),
                                shape = RoundedCornerShape(14.dp)
                            ) {
                                Icon(imageVector = Icons.Default.LockOpen, contentDescription = null, modifier = Modifier.size(17.dp), tint = IndigoPrimary)
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Parent Unlock (15 min)", fontWeight = FontWeight.SemiBold, color = IndigoPrimary)
                            }
                        }
                    }
                }

                if (showUnlockDialog) {
                    AlertDialog(
                        onDismissRequest = { if (!isVerifying) showUnlockDialog = false },
                        title = { Text("Parent Password Unlock", fontWeight = FontWeight.Bold, fontSize = 18.sp) },
                        text = {
                            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                Text(
                                    text = "Enter parent credentials to grant 15 minutes of temporary access to $appName.",
                                    fontSize = 13.sp,
                                    color = MutedText
                                )
                                OutlinedTextField(
                                    value = emailInput,
                                    onValueChange = { emailInput = it },
                                    label = { Text("Parent Email") },
                                    singleLine = true,
                                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email),
                                    modifier = Modifier.fillMaxWidth()
                                )
                                OutlinedTextField(
                                    value = passwordInput,
                                    onValueChange = {
                                        passwordInput = it
                                        unlockError = null
                                    },
                                    label = { Text("Parent Password") },
                                    singleLine = true,
                                    visualTransformation = if (showPassword) VisualTransformation.None else PasswordVisualTransformation(),
                                    trailingIcon = {
                                        IconButton(onClick = { showPassword = !showPassword }) {
                                            Icon(
                                                imageVector = if (showPassword) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                                                contentDescription = null
                                            )
                                        }
                                    },
                                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                                    modifier = Modifier.fillMaxWidth()
                                )
                                if (unlockError != null) {
                                    Text(text = unlockError!!, color = DangerRed, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                                }
                            }
                        },
                        confirmButton = {
                            Button(
                                onClick = {
                                    val cleanEmail = emailInput.trim().lowercase()
                                    val cleanPwd = passwordInput.trim()
                                    if (cleanEmail.isEmpty() || cleanPwd.isEmpty()) {
                                        unlockError = "Enter parent email and password"
                                        return@Button
                                    }
                                    isVerifying = true
                                    unlockError = null
                                    scope.launch {
                                        val md = MessageDigest.getInstance("SHA-256")
                                        val hash = md.digest(cleanPwd.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }
                                        var verified = false
                                        try {
                                            val rawUrl = prefs.getString("server_url", "https://kidsafe.railplus.in") ?: "https://kidsafe.railplus.in"
                                            val safeUrl = if (rawUrl.startsWith("https://")) rawUrl else "https://kidsafe.railplus.in"
                                            val resp = ApiClient.create(safeUrl).loginWithPassword(PasswordLoginRequest(cleanEmail, cleanPwd))
                                            if (resp.isSuccessful && resp.body()?.ok == true) {
                                                verified = true
                                                prefs.edit().putString("parent_email", cleanEmail).apply()
                                                SecurePrefs.putSecret(context, "guardian_pwd_hash", hash)
                                            } else {
                                                unlockError = resp.body()?.error ?: "Invalid email or password"
                                            }
                                        } catch (_: Exception) {
                                            val cachedHash = SecurePrefs.getSecret(context, "guardian_pwd_hash")
                                            val cachedEmail = prefs.getString("parent_email", "") ?: ""
                                            if (cachedHash.isNotEmpty() && hash == cachedHash &&
                                                (cachedEmail.isEmpty() || cachedEmail.equals(cleanEmail, ignoreCase = true))
                                            ) {
                                                verified = true
                                            } else {
                                                unlockError = "Verification failed. Check connection or password."
                                            }
                                        } finally {
                                            isVerifying = false
                                        }

                                        if (verified) {
                                            prefs.edit()
                                                .putLong("temp_unlock_$targetPackage", System.currentTimeMillis() + 15 * 60_000L)
                                                .apply()
                                            showUnlockDialog = false
                                            finish()
                                        }
                                    }
                                },
                                enabled = !isVerifying,
                                colors = ButtonDefaults.buttonColors(containerColor = IndigoPrimary)
                            ) {
                                Text(if (isVerifying) "Checking..." else "Unlock 15m")
                            }
                        },
                        dismissButton = {
                            OutlinedButton(onClick = { showUnlockDialog = false }, enabled = !isVerifying) {
                                Text("Cancel")
                            }
                        }
                    )
                }
            }
        }
    }
}
