package com.swastik.files.security

import android.content.Context
import android.util.Base64
import com.swastik.files.core.FileSecurityPolicy
import com.swastik.files.core.LockoutStatus
import com.swastik.files.core.SortDirection
import com.swastik.files.core.SortField
import com.swastik.files.core.SortOption
import org.json.JSONObject

class SecurityPreferences(context: Context, private val cipher: KeystoreCipher) {
    private val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun hasPin(): Boolean = !prefs.getString(KEY_SEALED_PIN, null).isNullOrBlank()

    fun setPin(pin: CharArray) {
        val salt = FileSecurityPolicy.generateSaltHex()
        val hash = FileSecurityPolicy.hashPin(pin, salt)
        val json = JSONObject().apply {
            put("salt", salt)
            put("hash", hash)
        }.toString()
        val sealed = Base64.encodeToString(cipher.sealMetadata(json.toByteArray(Charsets.UTF_8)), Base64.NO_WRAP)
        prefs.edit()
            .putString(KEY_SEALED_PIN, sealed)
            .putInt(KEY_FAILED_ATTEMPTS, 0)
            .putLong(KEY_LOCKED_UNTIL, 0L)
            .apply()
    }

    fun getLockoutStatus(nowMs: Long = System.currentTimeMillis()): LockoutStatus {
        val failed = prefs.getInt(KEY_FAILED_ATTEMPTS, 0)
        val until = prefs.getLong(KEY_LOCKED_UNTIL, 0L)
        return if (nowMs < until) {
            FileSecurityPolicy.evaluateAttemptLockout(failed, nowMs, until)
        } else {
            LockoutStatus(false, 0L, 0L)
        }
    }

    fun verifyPin(pin: CharArray, nowMs: Long = System.currentTimeMillis()): Pair<Boolean, LockoutStatus> {
        val currentLockout = getLockoutStatus(nowMs)
        if (currentLockout.isLockedOut) return false to currentLockout

        val sealedRaw = prefs.getString(KEY_SEALED_PIN, null) ?: return false to LockoutStatus(false, 0L, 0L)
        val verified = runCatching {
            val plain = cipher.unsealMetadata(Base64.decode(sealedRaw, Base64.NO_WRAP))
            val obj = JSONObject(String(plain, Charsets.UTF_8))
            FileSecurityPolicy.verifyPin(pin, obj.getString("salt"), obj.getString("hash"))
        }.getOrDefault(false)

        if (verified) {
            prefs.edit()
                .putInt(KEY_FAILED_ATTEMPTS, 0)
                .putLong(KEY_LOCKED_UNTIL, 0L)
                .apply()
            return true to LockoutStatus(false, 0L, 0L)
        }

        val nextFailed = prefs.getInt(KEY_FAILED_ATTEMPTS, 0) + 1
        val nextLockout = FileSecurityPolicy.evaluateAttemptLockout(nextFailed, nowMs, 0L)
        prefs.edit()
            .putInt(KEY_FAILED_ATTEMPTS, nextFailed)
            .putLong(KEY_LOCKED_UNTIL, nextLockout.lockedUntilMs)
            .apply()
        return false to nextLockout
    }

    fun isBiometricEnabled(): Boolean = prefs.getBoolean(KEY_BIOMETRIC_ENABLED, true)

    fun setBiometricEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_BIOMETRIC_ENABLED, enabled).apply()
    }

    fun isAppLockEnabled(): Boolean = prefs.getBoolean(KEY_APP_LOCK_ENABLED, false)

    fun setAppLockEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_APP_LOCK_ENABLED, enabled).apply()
    }

    fun isScreenSecurityEnabled(): Boolean = prefs.getBoolean(KEY_SCREEN_SECURITY, true)

    fun setScreenSecurityEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_SCREEN_SECURITY, enabled).apply()
    }

    fun isAutoLockEnabled(): Boolean = prefs.getBoolean(KEY_AUTO_LOCK, true)

    fun setAutoLockEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_AUTO_LOCK, enabled).apply()
    }

    fun isShowHiddenFiles(): Boolean = prefs.getBoolean(KEY_SHOW_HIDDEN, false)

    fun setShowHiddenFiles(show: Boolean) {
        prefs.edit().putBoolean(KEY_SHOW_HIDDEN, show).apply()
    }

    fun isGridView(): Boolean = prefs.getBoolean(KEY_GRID_VIEW, false)

    fun setGridView(grid: Boolean) {
        prefs.edit().putBoolean(KEY_GRID_VIEW, grid).apply()
    }

    fun getSortOption(): SortOption {
        val fieldName = prefs.getString(KEY_SORT_FIELD, SortField.NAME.name) ?: SortField.NAME.name
        val dirName = prefs.getString(KEY_SORT_DIR, SortDirection.ASC.name) ?: SortDirection.ASC.name
        val field = runCatching { SortField.valueOf(fieldName) }.getOrDefault(SortField.NAME)
        val dir = runCatching { SortDirection.valueOf(dirName) }.getOrDefault(SortDirection.ASC)
        return SortOption(field, dir)
    }

    fun setSortOption(option: SortOption) {
        prefs.edit()
            .putString(KEY_SORT_FIELD, option.field.name)
            .putString(KEY_SORT_DIR, option.direction.name)
            .apply()
    }

    companion object {
        private const val PREFS_NAME = "personal_files_sec_prefs"
        private const val KEY_SEALED_PIN = "sealed_pin_blob"
        private const val KEY_FAILED_ATTEMPTS = "failed_pin_attempts"
        private const val KEY_LOCKED_UNTIL = "locked_until_ms"
        private const val KEY_BIOMETRIC_ENABLED = "biometric_enabled"
        private const val KEY_APP_LOCK_ENABLED = "app_lock_enabled"
        private const val KEY_SCREEN_SECURITY = "screen_security_enabled"
        private const val KEY_AUTO_LOCK = "auto_lock_vault"
        private const val KEY_SHOW_HIDDEN = "show_hidden_files"
        private const val KEY_GRID_VIEW = "grid_view"
        private const val KEY_SORT_FIELD = "sort_field"
        private const val KEY_SORT_DIR = "sort_dir"
    }
}
