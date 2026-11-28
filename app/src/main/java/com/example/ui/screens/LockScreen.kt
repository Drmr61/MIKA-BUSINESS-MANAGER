package com.example.ui.screens

import androidx.biometric.BiometricPrompt
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import com.example.ui.theme.EmeraldSuccess
import com.example.ui.theme.NavyLight
import com.example.ui.theme.RoseExpense
import com.example.util.PersianDateHelper
import com.example.util.SecurityHelper
import kotlinx.coroutines.delay

@Composable
fun LockScreen(
    isSetupMode: Boolean = false,
    isBiometricEnabled: Boolean = false,
    onSetupPassword: (password: String, confirm: String) -> Pair<Boolean, String>,
    onUnlockPassword: (password: String) -> Pair<Boolean, String?>,
    onBiometricSuccess: () -> Unit
) {
    val context = LocalContext.current
    var enteredPin by remember { mutableStateOf("") }
    var confirmPin by remember { mutableStateOf("") }
    var isConfirmStep by remember { mutableStateOf(false) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    var lockoutSeconds by remember { mutableStateOf(SecurityHelper.getRemainingLockoutSeconds(context)) }

    // Lockout countdown timer
    LaunchedEffect(lockoutSeconds) {
        if (lockoutSeconds > 0) {
            delay(1000L)
            lockoutSeconds = SecurityHelper.getRemainingLockoutSeconds(context)
            if (lockoutSeconds == 0L) {
                errorMessage = null
            }
        }
    }

    // Helper to launch biometric prompt
    val launchBiometric = {
        val activity = context as? FragmentActivity
        if (activity != null) {
            val executor = ContextCompat.getMainExecutor(activity)
            val biometricPrompt = BiometricPrompt(
                activity,
                executor,
                object : BiometricPrompt.AuthenticationCallback() {
                    override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                        super.onAuthenticationSucceeded(result)
                        onBiometricSuccess()
                    }

                    override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                        super.onAuthenticationError(errorCode, errString)
                        // Error or user chose "ورود با رمز عبور"
                        if (errorCode != BiometricPrompt.ERROR_USER_CANCELED && errorCode != BiometricPrompt.ERROR_NEGATIVE_BUTTON) {
                            errorMessage = errString.toString()
                        }
                    }

                    override fun onAuthenticationFailed() {
                        super.onAuthenticationFailed()
                        errorMessage = "اثر انگشت شناسایی نشد. مجدداً تلاش کنید."
                    }
                }
            )

            val promptInfo = BiometricPrompt.PromptInfo.Builder()
                .setTitle("ورود با اثر انگشت")
                .setSubtitle("مدیریت کسب و کار میکا")
                .setNegativeButtonText("ورود با رمز عبور")
                .build()

            biometricPrompt.authenticate(promptInfo)
        }
    }

    // Auto-launch biometric on start if enabled and not locked out
    LaunchedEffect(isBiometricEnabled) {
        if (!isSetupMode && isBiometricEnabled && !SecurityHelper.isLockedOut(context)) {
            launchBiometric()
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        // Icon
        Box(
            modifier = Modifier
                .size(76.dp)
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.primaryContainer),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = if (isSetupMode) Icons.Default.VpnKey else Icons.Default.Lock,
                contentDescription = "Lock",
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(40.dp)
            )
        }

        Spacer(modifier = Modifier.height(16.dp))

        Text(
            text = "مدیریت کسب و کار میکا",
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.Bold
        )

        Spacer(modifier = Modifier.height(6.dp))

        Text(
            text = when {
                isSetupMode && !isConfirmStep -> "تعیین رمز عبور اولیه برنامه (۴ تا ۶ رقم)"
                isSetupMode && isConfirmStep -> "تکرار رمز عبور جهت تأیید"
                lockoutSeconds > 0 -> "ورود موقتاً مسدود شده است (${PersianDateHelper.toPersianDigits(lockoutSeconds.toString())} ثانیه)"
                else -> "لطفاً رمز عبور را وارد فرمایید"
            },
            style = MaterialTheme.typography.bodyMedium,
            color = if (lockoutSeconds > 0) RoseExpense else MaterialTheme.colorScheme.onSurfaceVariant
        )

        Spacer(modifier = Modifier.height(20.dp))

        // Dots indicator
        val activeInput = if (isSetupMode && isConfirmStep) confirmPin else enteredPin
        Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            val maxDots = maxOf(4, activeInput.length.coerceAtMost(6))
            repeat(maxDots) { idx ->
                val isFilled = idx < activeInput.length
                Box(
                    modifier = Modifier
                        .size(16.dp)
                        .clip(CircleShape)
                        .background(
                            when {
                                errorMessage != null -> RoseExpense
                                isFilled -> MaterialTheme.colorScheme.primary
                                else -> MaterialTheme.colorScheme.surfaceVariant
                            }
                        )
                )
            }
        }

        if (errorMessage != null) {
            Spacer(modifier = Modifier.height(12.dp))
            Text(
                text = errorMessage ?: "",
                color = RoseExpense,
                style = MaterialTheme.typography.bodySmall,
                fontWeight = FontWeight.Bold
            )
        }

        Spacer(modifier = Modifier.height(24.dp))

        // Biometric Shortcut Button (if available)
        if (!isSetupMode && isBiometricEnabled && lockoutSeconds == 0L) {
            OutlinedButton(
                onClick = { launchBiometric() },
                modifier = Modifier
                    .fillMaxWidth(0.8f)
                    .testTag("biometric_login_button"),
                shape = RoundedCornerShape(12.dp)
            ) {
                Icon(Icons.Default.Fingerprint, contentDescription = "اثر انگشت", tint = MaterialTheme.colorScheme.primary)
                Spacer(modifier = Modifier.width(8.dp))
                Text("ورود با اثر انگشت")
            }
            Spacer(modifier = Modifier.height(16.dp))
        }

        // Keypad (3x4)
        val keypad = listOf(
            listOf("1", "2", "3"),
            listOf("4", "5", "6"),
            listOf("7", "8", "9"),
            listOf(if (isSetupMode && isConfirmStep) "بازگشت" else "", "0", "DEL")
        )

        val isLocked = lockoutSeconds > 0

        keypad.forEach { row ->
            Row(
                modifier = Modifier.fillMaxWidth(0.82f),
                horizontalArrangement = Arrangement.SpaceEvenly
            ) {
                row.forEach { key ->
                    when (key) {
                        "" -> {
                            Spacer(modifier = Modifier.size(64.dp))
                        }
                        "بازگشت" -> {
                            TextButton(
                                onClick = {
                                    isConfirmStep = false
                                    confirmPin = ""
                                    errorMessage = null
                                },
                                modifier = Modifier.size(64.dp)
                            ) {
                                Text("بازگشت", fontSize = 11.sp)
                            }
                        }
                        "DEL" -> {
                            IconButton(
                                onClick = {
                                    if (isSetupMode && isConfirmStep) {
                                        if (confirmPin.isNotEmpty()) confirmPin = confirmPin.dropLast(1)
                                    } else {
                                        if (enteredPin.isNotEmpty()) enteredPin = enteredPin.dropLast(1)
                                    }
                                    errorMessage = null
                                },
                                enabled = !isLocked,
                                modifier = Modifier.size(64.dp)
                            ) {
                                Icon(Icons.Default.Backspace, contentDescription = "Delete")
                            }
                        }
                        else -> {
                            FilledTonalButton(
                                onClick = {
                                    if (isLocked) return@FilledTonalButton
                                    errorMessage = null

                                    if (isSetupMode) {
                                        if (!isConfirmStep) {
                                            if (enteredPin.length < 6) {
                                                enteredPin += key
                                                if (enteredPin.length >= 4) {
                                                    // When 4 to 6 digits, can proceed to confirm
                                                }
                                            }
                                        } else {
                                            if (confirmPin.length < 6) {
                                                val newConfirm = confirmPin + key
                                                confirmPin = newConfirm
                                                if (newConfirm.length == enteredPin.length) {
                                                    val (success, msg) = onSetupPassword(enteredPin, newConfirm)
                                                    if (!success) {
                                                        errorMessage = msg
                                                        confirmPin = ""
                                                    }
                                                }
                                            }
                                        }
                                    } else {
                                        if (enteredPin.length < 6) {
                                            val newPin = enteredPin + key
                                            enteredPin = newPin
                                            if (newPin.length >= 4) {
                                                val (success, err) = onUnlockPassword(newPin)
                                                if (!success) {
                                                    if (newPin.length >= 6 || err?.contains("مسدود") == true) {
                                                        errorMessage = err ?: "رمز عبور اشتباه است."
                                                        enteredPin = ""
                                                        lockoutSeconds = SecurityHelper.getRemainingLockoutSeconds(context)
                                                    }
                                                }
                                            }
                                        }
                                    }
                                },
                                enabled = !isLocked,
                                modifier = Modifier.size(64.dp),
                                shape = CircleShape
                            ) {
                                Text(
                                    text = PersianDateHelper.toPersianDigits(key),
                                    fontSize = 20.sp,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }
                    }
                }
            }
            Spacer(modifier = Modifier.height(10.dp))
        }

        // Action button for Setup Mode (e.g. "مرحله بعد" when enteredPin.length in 4..6)
        if (isSetupMode && !isConfirmStep) {
            Spacer(modifier = Modifier.height(10.dp))
            Button(
                onClick = {
                    if (enteredPin.length < 4) {
                        errorMessage = "طول رمز باید حداقل ۴ رقم باشد."
                    } else {
                        isConfirmStep = true
                        confirmPin = ""
                        errorMessage = null
                    }
                },
                enabled = enteredPin.length in 4..6,
                modifier = Modifier
                    .fillMaxWidth(0.82f)
                    .testTag("setup_next_step_button"),
                shape = RoundedCornerShape(12.dp)
            ) {
                Text("مرحله بعد: تأیید رمز عبور")
            }
        }
    }
}
