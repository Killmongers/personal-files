package com.swastik.files.ui

import android.os.Build
import android.view.LayoutInflater
import android.view.View
import android.widget.Toast
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.swastik.files.databinding.DialogPinEntryBinding
import com.swastik.files.security.SecurityPreferences

object AuthUiHelper {
    fun canUseBiometric(activity: FragmentActivity, prefs: SecurityPreferences): Boolean {
        if (!prefs.isBiometricEnabled()) return false
        val manager = BiometricManager.from(activity)
        val authenticators = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            BiometricManager.Authenticators.BIOMETRIC_STRONG or
                BiometricManager.Authenticators.BIOMETRIC_WEAK or
                BiometricManager.Authenticators.DEVICE_CREDENTIAL
        } else {
            BiometricManager.Authenticators.BIOMETRIC_WEAK
        }
        return manager.canAuthenticate(authenticators) == BiometricManager.BIOMETRIC_SUCCESS
    }

    fun showBiometricPrompt(
        activity: FragmentActivity,
        title: String,
        subtitle: String,
        onSuccess: () -> Unit,
        onFallbackToPin: () -> Unit,
    ) {
        val executor = ContextCompat.getMainExecutor(activity)
        val prompt = BiometricPrompt(
            activity,
            executor,
            object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                    onSuccess()
                }

                override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                    if (errorCode == BiometricPrompt.ERROR_NEGATIVE_BUTTON) {
                        onFallbackToPin()
                    } else if (errorCode != BiometricPrompt.ERROR_USER_CANCELED &&
                        errorCode != BiometricPrompt.ERROR_CANCELED
                    ) {
                        Toast.makeText(activity, errString, Toast.LENGTH_SHORT).show()
                    }
                }
            },
        )

        val builder = BiometricPrompt.PromptInfo.Builder()
            .setTitle(title)
            .setSubtitle(subtitle)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            builder.setAllowedAuthenticators(
                BiometricManager.Authenticators.BIOMETRIC_STRONG or
                    BiometricManager.Authenticators.BIOMETRIC_WEAK or
                    BiometricManager.Authenticators.DEVICE_CREDENTIAL,
            )
        } else {
            builder.setNegativeButtonText("Use PIN")
        }

        prompt.authenticate(builder.build())
    }

    fun showPinSetupDialog(
        activity: FragmentActivity,
        prefs: SecurityPreferences,
        title: String = "Set Safe Folder PIN",
        message: String = "Choose a 4 to 8 digit PIN stored hashed & sealed by Android Keystore.",
        onPinSaved: () -> Unit,
    ) {
        val dlgBinding = DialogPinEntryBinding.inflate(LayoutInflater.from(activity))
        dlgBinding.tvPinDialogMessage.text = message
        dlgBinding.tilPinConfirm.visibility = View.VISIBLE

        val dialog = MaterialAlertDialogBuilder(activity)
            .setTitle(title)
            .setView(dlgBinding.root)
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Save", null)
            .create()

        dialog.setOnShowListener {
            dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val p1 = dlgBinding.etPinInput.text?.toString().orEmpty()
                val p2 = dlgBinding.etPinConfirm.text?.toString().orEmpty()
                when {
                    p1.length !in 4..8 || !p1.all { it.isDigit() } -> {
                        dlgBinding.tilPin.error = "Enter 4 to 8 digits"
                    }
                    p1 != p2 -> {
                        dlgBinding.tilPin.error = null
                        dlgBinding.tilPinConfirm.error = "PINs do not match"
                    }
                    else -> {
                        val chars = p1.toCharArray()
                        prefs.setPin(chars)
                        chars.fill('\u0000')
                        dialog.dismiss()
                        onPinSaved()
                    }
                }
            }
        }
        dialog.show()
    }

    fun showPinVerifyDialog(
        activity: FragmentActivity,
        prefs: SecurityPreferences,
        title: String = "Unlock Safe Folder",
        onVerified: () -> Unit,
    ) {
        if (!prefs.hasPin()) {
            showPinSetupDialog(activity, prefs, onPinSaved = onVerified)
            return
        }

        val lockout = prefs.getLockoutStatus()
        if (lockout.isLockedOut) {
            Toast.makeText(
                activity,
                "Too many wrong attempts. Try again in ${lockout.remainingSeconds}s",
                Toast.LENGTH_SHORT,
            ).show()
            return
        }

        val dlgBinding = DialogPinEntryBinding.inflate(LayoutInflater.from(activity))
        dlgBinding.tvPinDialogMessage.text = "Enter your PIN to unlock."

        val dialog = MaterialAlertDialogBuilder(activity)
            .setTitle(title)
            .setView(dlgBinding.root)
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Unlock", null)
            .create()

        dialog.setOnShowListener {
            dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val entered = dlgBinding.etPinInput.text?.toString().orEmpty()
                val chars = entered.toCharArray()
                val (ok, status) = prefs.verifyPin(chars)
                chars.fill('\u0000')
                if (ok) {
                    dialog.dismiss()
                    onVerified()
                } else if (status.isLockedOut) {
                    dlgBinding.tilPin.error = "Locked for ${status.remainingSeconds}s"
                } else {
                    dlgBinding.tilPin.error = "Incorrect PIN"
                }
            }
        }
        dialog.show()
    }
}
