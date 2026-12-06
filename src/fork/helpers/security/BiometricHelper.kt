@file:Suppress("DEPRECATION")

package desu.inugram.helpers.security

import android.app.Activity
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import desu.inugram.InuConfig
import org.telegram.messenger.ApplicationLoader
import org.telegram.messenger.FileLog
import org.telegram.messenger.LocaleController
import org.telegram.messenger.R

object BiometricHelper {
    @Volatile
    private var guardUntil = 0L

    @JvmStatic
    fun beginAuth() {
        guardUntil = android.os.SystemClock.elapsedRealtime() + 120_000L
    }

    @JvmStatic
    fun endAuth() {
        guardUntil = android.os.SystemClock.elapsedRealtime() + 2_500L
    }

    @JvmStatic
    fun isAuthenticating(): Boolean = android.os.SystemClock.elapsedRealtime() < guardUntil

    @JvmStatic
    fun canAuthenticate(): Boolean {
        val manager = BiometricManager.from(ApplicationLoader.applicationContext)
        // entiny: the prompt itself accepts weak sensors, so requiring a strong one here left many phones without any fingerprint unlock
        if (manager.canAuthenticate(BiometricManager.Authenticators.BIOMETRIC_STRONG) == BiometricManager.BIOMETRIC_SUCCESS ||
            manager.canAuthenticate(BiometricManager.Authenticators.BIOMETRIC_WEAK) == BiometricManager.BIOMETRIC_SUCCESS
        ) {
            return true
        }
        if (InuConfig.BIOMETRIC_ALLOW_DEVICE_CREDENTIAL.value && Build.VERSION.SDK_INT >= 30) {
            return manager.canAuthenticate(BiometricManager.Authenticators.DEVICE_CREDENTIAL) == BiometricManager.BIOMETRIC_SUCCESS
        }
        return false
    }

    fun isSupported(): Boolean {
        val manager = BiometricManager.from(ApplicationLoader.applicationContext)
        if (manager.canAuthenticate(BiometricManager.Authenticators.BIOMETRIC_STRONG) == BiometricManager.BIOMETRIC_SUCCESS) {
            return true
        }
        if (Build.VERSION.SDK_INT >= 30) {
            return manager.canAuthenticate(BiometricManager.Authenticators.DEVICE_CREDENTIAL) == BiometricManager.BIOMETRIC_SUCCESS
        }
        return false
    }

    // confirmationRequired only affects passive biometrics, and AndroidX ignores it before Android 10
    fun hasPassiveBiometricSensor(): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return false
        val pm = ApplicationLoader.applicationContext.packageManager
        return pm.hasSystemFeature(PackageManager.FEATURE_FACE) || pm.hasSystemFeature(PackageManager.FEATURE_IRIS)
    }

    @JvmStatic
    fun gate(context: Context?, enabled: Boolean, onSuccess: Runnable) {
        gate(context, enabled, onSuccess, null)
    }

    @JvmStatic
    fun gate(context: Context?, enabled: Boolean, onSuccess: Runnable, onCancel: Runnable?) {
        val activity = context as? Activity
        if (!enabled || activity !is FragmentActivity || !canAuthenticate()) {
            onSuccess.run()
            return
        }
        val executor = ContextCompat.getMainExecutor(activity)
        val prompt = BiometricPrompt(activity, executor, object : BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                endAuth()
                onSuccess.run()
            }

            override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                endAuth()
                onCancel?.run()
            }
        })
        val allowCredential = InuConfig.BIOMETRIC_ALLOW_DEVICE_CREDENTIAL.value
        val builder = BiometricPrompt.PromptInfo.Builder()
            .setTitle(LocaleController.getString(R.string.InuBiometricConfirmTitle))
            .setConfirmationRequired(InuConfig.BIOMETRIC_REQUIRE_CONFIRMATION_ACTIONS.value)
            .setDeviceCredentialAllowed(allowCredential)
        if (!allowCredential) {
            builder.setNegativeButtonText(LocaleController.getString(R.string.Cancel))
        }
        try {
            beginAuth()
            prompt.authenticate(builder.build())
        } catch (e: Exception) {
            endAuth()
            FileLog.e(e)
        }
    }
}
