package com.swastik.files.ui

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.WindowManager
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import com.swastik.files.data.FileRepository
import com.swastik.files.databinding.ActivitySettingsBinding
import com.swastik.files.security.KeystoreCipher
import com.swastik.files.security.SecurityPreferences

class SecuritySettingsActivity : AppCompatActivity() {
    private lateinit var binding: ActivitySettingsBinding
    private lateinit var prefs: SecurityPreferences
    private lateinit var fileRepo: FileRepository

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val cipher = KeystoreCipher(this)
        prefs = SecurityPreferences(this, cipher)
        fileRepo = FileRepository(this)

        if (prefs.isScreenSecurityEnabled()) {
            window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        }

        binding = ActivitySettingsBinding.inflate(layoutInflater)
        setContentView(binding.root)

        binding.toolbarSecurity.setNavigationOnClickListener { finish() }

        binding.rowSetPin.setOnClickListener { handleChangeOrSetPin() }

        binding.switchBiometric.isChecked = prefs.isBiometricEnabled()
        binding.switchBiometric.setOnCheckedChangeListener { _, checked ->
            prefs.setBiometricEnabled(checked)
        }

        binding.switchAppLock.isChecked = prefs.isAppLockEnabled()
        binding.switchAppLock.setOnCheckedChangeListener { _, checked ->
            if (checked && !prefs.hasPin()) {
                binding.switchAppLock.isChecked = false
                AuthUiHelper.showPinSetupDialog(
                    this,
                    prefs,
                    title = "Set App & Safe PIN",
                    message = "Create a fallback PIN before enabling full app lock.",
                ) {
                    prefs.setAppLockEnabled(true)
                    refreshStatus()
                }
            } else {
                prefs.setAppLockEnabled(checked)
            }
        }

        binding.switchAutoLockVault.isChecked = prefs.isAutoLockEnabled()
        binding.switchAutoLockVault.setOnCheckedChangeListener { _, checked ->
            prefs.setAutoLockEnabled(checked)
        }

        binding.switchScreenSecure.isChecked = prefs.isScreenSecurityEnabled()
        binding.switchScreenSecure.setOnCheckedChangeListener { _, checked ->
            prefs.setScreenSecurityEnabled(checked)
            if (checked) {
                window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
            } else {
                window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
            }
        }

        binding.switchShowHidden.isChecked = prefs.isShowHiddenFiles()
        binding.switchShowHidden.setOnCheckedChangeListener { _, checked ->
            prefs.setShowHiddenFiles(checked)
        }

        binding.btnManageStorageAccess.setOnClickListener {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                try {
                    startActivity(
                        Intent(
                            Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                            Uri.parse("package:$packageName"),
                        ),
                    )
                } catch (_: Exception) {
                    startActivity(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION))
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        refreshStatus()
    }

    private fun refreshStatus() {
        binding.tvPinStatus.text = if (prefs.hasPin()) {
            "PIN configured (PBKDF2 + Android Keystore sealed) — tap to change"
        } else {
            "Not configured — tap to set a Safe Folder PIN"
        }
        binding.switchAppLock.isChecked = prefs.isAppLockEnabled()
        val hasAll = fileRepo.hasAllFilesAccess()
        binding.btnManageStorageAccess.text = if (hasAll) {
            "All Files Access: Granted"
        } else {
            "Grant All Files Access permission"
        }
    }

    private fun handleChangeOrSetPin() {
        if (!prefs.hasPin()) {
            AuthUiHelper.showPinSetupDialog(this, prefs) {
                Toast.makeText(this, "PIN saved", Toast.LENGTH_SHORT).show()
                refreshStatus()
            }
            return
        }
        AuthUiHelper.showPinVerifyDialog(this, prefs, title = "Verify current PIN") {
            AuthUiHelper.showPinSetupDialog(this, prefs, title = "Enter new PIN") {
                Toast.makeText(this, "PIN updated", Toast.LENGTH_SHORT).show()
                refreshStatus()
            }
        }
    }
}
