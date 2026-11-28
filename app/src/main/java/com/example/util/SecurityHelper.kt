package com.example.util

import android.content.Context
import androidx.biometric.BiometricManager
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

sealed class BiometricAvailability {
    object Available : BiometricAvailability()
    data class Unavailable(val reasonFa: String) : BiometricAvailability()
}

object SecurityHelper {

    private const val ALGORITHM = "PBKDF2WithHmacSHA256"
    private const val ITERATIONS = 210000
    private const val KEY_LENGTH = 256
    private const val SALT_LENGTH = 16
    private const val VERSION = "v1"

    // Only non-secret attempt counters and timestamps are persisted here.
    private const val STATE_PREFERENCES = "mika_security_state"
    private const val KEY_FAILED_ATTEMPTS = "failed_attempts"
    private const val KEY_LOCKOUT_UNTIL = "lockout_until"
    private const val KEY_BACKGROUND_AT = "background_at"
    private const val KEY_BACKGROUND_TIMEOUT_MINUTES = "background_timeout_minutes"
    private const val MAX_FAILED_ATTEMPTS = 5
    private const val LOCKOUT_DURATION_MS = 30_000L // 30 seconds

    private fun statePreferences(context: Context) =
        context.applicationContext.getSharedPreferences(STATE_PREFERENCES, Context.MODE_PRIVATE)

    /**
     * Hashes a password using PBKDF2-HMAC-SHA256 with a cryptographically secure random salt.
     * Output format: v1:12000:<saltHex>:<hashHex>
     */
    fun hashPassword(password: String): String {
        require(password.length in 4..32) { "طول رمز عبور باید بین ۴ تا ۳۲ کاراکتر باشد." }
        val random = SecureRandom()
        val salt = ByteArray(SALT_LENGTH)
        random.nextBytes(salt)

        val spec = PBEKeySpec(password.toCharArray(), salt, ITERATIONS, KEY_LENGTH)
        val factory = SecretKeyFactory.getInstance(ALGORITHM)
        val hash = factory.generateSecret(spec).encoded

        val saltHex = bytesToHex(salt)
        val hashHex = bytesToHex(hash)

        return "$VERSION:$ITERATIONS:$saltHex:$hashHex"
    }

    /**
     * Verifies password against stored versioned hash or legacy raw pin.
     * Uses constant-time comparison to prevent timing attacks.
     */
    fun verifyPassword(password: String, storedHash: String, legacyPin: String = ""): Boolean {
        if (storedHash.isBlank()) {
            // Check legacy plain pin fallback
            return legacyPin.isNotBlank() && password == legacyPin
        }

        return try {
            val parts = storedHash.split(":")
            if (parts.size != 4 || parts[0] != VERSION) return false

            val iterations = parts[1].toIntOrNull() ?: return false
            val salt = hexToBytes(parts[2])
            val expectedHash = hexToBytes(parts[3])

            val spec = PBEKeySpec(password.toCharArray(), salt, iterations, expectedHash.size * 8)
            val factory = SecretKeyFactory.getInstance(ALGORITHM)
            val computedHash = factory.generateSecret(spec).encoded

            MessageDigest.isEqual(expectedHash, computedHash)
        } catch (_: Exception) {
            false
        }
    }

    /**
     * Checks if user is currently locked out due to multiple failed attempts.
     */
    @Synchronized
    fun isLockedOut(
        context: Context,
        nowMillis: Long = System.currentTimeMillis()
    ): Boolean {
        val prefs = statePreferences(context)
        val now = nowMillis
        val lockoutUntil = prefs.getLong(KEY_LOCKOUT_UNTIL, 0L)
        if (now < lockoutUntil) return true
        if (lockoutUntil > 0L) {
            prefs.edit()
                .putInt(KEY_FAILED_ATTEMPTS, 0)
                .putLong(KEY_LOCKOUT_UNTIL, 0L)
                .commit()
        }
        return false
    }

    @Synchronized
    fun getRemainingLockoutSeconds(
        context: Context,
        nowMillis: Long = System.currentTimeMillis()
    ): Long {
        val lockoutUntil = statePreferences(context).getLong(KEY_LOCKOUT_UNTIL, 0L)
        val remainingMs = lockoutUntil - nowMillis
        return if (remainingMs > 0L) (remainingMs + 999L) / 1000L else 0L
    }

    @Synchronized
    fun recordFailedAttempt(
        context: Context,
        nowMillis: Long = System.currentTimeMillis()
    ): Long {
        if (isLockedOut(context, nowMillis)) return getRemainingLockoutSeconds(context, nowMillis)
        val prefs = statePreferences(context)
        val failedAttempts = prefs.getInt(KEY_FAILED_ATTEMPTS, 0) + 1
        return if (failedAttempts >= MAX_FAILED_ATTEMPTS) {
            prefs.edit()
                .putInt(KEY_FAILED_ATTEMPTS, failedAttempts)
                .putLong(KEY_LOCKOUT_UNTIL, nowMillis + LOCKOUT_DURATION_MS)
                .commit()
            LOCKOUT_DURATION_MS / 1000L
        } else {
            prefs.edit().putInt(KEY_FAILED_ATTEMPTS, failedAttempts).commit()
            0L
        }
    }

    @Synchronized
    fun recordSuccessfulAttempt(context: Context) {
        statePreferences(context).edit()
            .putInt(KEY_FAILED_ATTEMPTS, 0)
            .putLong(KEY_LOCKOUT_UNTIL, 0L)
            .commit()
    }

    @Synchronized
    fun resetLockout(context: Context) {
        recordSuccessfulAttempt(context)
    }

    @Synchronized
    fun getFailedAttempts(context: Context): Int =
        statePreferences(context).getInt(KEY_FAILED_ATTEMPTS, 0)

    @Synchronized
    fun recordAppBackgrounded(
        context: Context,
        timeoutMinutes: Int,
        backgroundAtMillis: Long = System.currentTimeMillis()
    ) {
        statePreferences(context).edit()
            .putLong(KEY_BACKGROUND_AT, backgroundAtMillis)
            .putInt(KEY_BACKGROUND_TIMEOUT_MINUTES, timeoutMinutes.coerceAtLeast(0))
            .commit()
    }

    @Synchronized
    fun shouldLockAfterBackground(context: Context, nowMillis: Long = System.currentTimeMillis()): Boolean {
        val prefs = statePreferences(context)
        val backgroundAt = prefs.getLong(KEY_BACKGROUND_AT, 0L)
        if (backgroundAt <= 0L) return false
        val timeoutMinutes = prefs.getInt(KEY_BACKGROUND_TIMEOUT_MINUTES, 0).coerceAtLeast(0)
        val elapsed = nowMillis - backgroundAt
        prefs.edit()
            .remove(KEY_BACKGROUND_AT)
            .remove(KEY_BACKGROUND_TIMEOUT_MINUTES)
            .commit()
        return timeoutMinutes == 0 || elapsed < 0L || elapsed >= timeoutMinutes * 60_000L
    }

    @Synchronized
    fun clearBackgroundState(context: Context) {
        statePreferences(context).edit()
            .remove(KEY_BACKGROUND_AT)
            .remove(KEY_BACKGROUND_TIMEOUT_MINUTES)
            .commit()
    }

    /**
     * Checks biometric availability on the device using AndroidX BiometricManager.
     */
    fun checkBiometricAvailability(context: Context): BiometricAvailability {
        val biometricManager = BiometricManager.from(context)
        val authenticators = BiometricManager.Authenticators.BIOMETRIC_STRONG or BiometricManager.Authenticators.BIOMETRIC_WEAK
        return when (biometricManager.canAuthenticate(authenticators)) {
            BiometricManager.BIOMETRIC_SUCCESS -> BiometricAvailability.Available
            BiometricManager.BIOMETRIC_ERROR_NO_HARDWARE -> BiometricAvailability.Unavailable("این دستگاه حسگر اثر انگشت ندارد.")
            BiometricManager.BIOMETRIC_ERROR_HW_UNAVAILABLE -> BiometricAvailability.Unavailable("حسگر اثر انگشت در حال حاضر در دسترس نیست.")
            BiometricManager.BIOMETRIC_ERROR_NONE_ENROLLED -> BiometricAvailability.Unavailable("هیچ اثر انگشتی در تنظیمات امنیتی دستگاه ثبت نشده است.")
            BiometricManager.BIOMETRIC_ERROR_SECURITY_UPDATE_REQUIRED -> BiometricAvailability.Unavailable("به‌روزرسانی امنیتی دستگاه برای استفاده از بیومتریک لازم است.")
            else -> BiometricAvailability.Unavailable("احراز هویت بیومتریک در این دستگاه پشتیبانی نمی‌شود.")
        }
    }

    private fun bytesToHex(bytes: ByteArray): String {
        val hexChars = "0123456789abcdef"
        val result = StringBuilder(bytes.size * 2)
        for (b in bytes) {
            val i = b.toInt() and 0xFF
            result.append(hexChars[i ushr 4])
            result.append(hexChars[i and 0x0F])
        }
        return result.toString()
    }

    private fun hexToBytes(hex: String): ByteArray {
        val len = hex.length
        val data = ByteArray(len / 2)
        var i = 0
        while (i < len) {
            data[i / 2] = ((Character.digit(hex[i], 16) shl 4) + Character.digit(hex[i + 1], 16)).toByte()
            i += 2
        }
        return data
    }
}
