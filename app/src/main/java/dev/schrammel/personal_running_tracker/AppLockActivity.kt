package dev.schrammel.personal_running_tracker

import android.app.KeyguardManager
import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.os.Bundle
import android.view.WindowManager
import androidx.appcompat.app.AppCompatActivity
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.ProcessLifecycleOwner
import dev.schrammel.personal_running_tracker.settings.TrackingPreferences
import java.util.concurrent.Executor

/** Shared device-credential gate for screens that expose personal running history. */
abstract class AppLockActivity : AppCompatActivity() {
    companion object {
        private const val REQUEST_UNLOCK = 7314
        private const val REQUEST_BIOMETRIC = 7315
        @Volatile private var unlocked = false
        @Volatile private var observerInstalled = false
    }

    private var unlockRequestInFlight = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Block screenshots and screen recording on all app-locked screens.
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        if (!observerInstalled) synchronized(AppLockActivity::class.java) {
            if (!observerInstalled) {
                ProcessLifecycleOwner.get().lifecycle.addObserver(LifecycleEventObserver { _, event ->
                    if (event == Lifecycle.Event.ON_STOP) unlocked = false
                })
                observerInstalled = true
            }
        }
    }

    override fun onResume() {
        super.onResume()
        if (TrackingPreferences(this).appLockEnabled && !unlocked && !unlockRequestInFlight) {
            if (TrackingPreferences(this).useBiometricUnlock) {
                requestBiometricUnlock()
            } else {
                requestCredentialUnlock()
            }
        }
    }

    private fun requestBiometricUnlock() {
        val executor = MainThreadExecutor()
        val promptInfo = BiometricPrompt.PromptInfo.Builder()
            .setTitle("Unlock Personal Running Tracker")
            .setDescription("Use your fingerprint or face to view your data.")
            .setAllowedAuthenticators(
                BiometricManager.Authenticators.BIOMETRIC_STRONG or
                    BiometricManager.Authenticators.DEVICE_CREDENTIAL,
            )
            .build()

        val biometricPrompt = BiometricPrompt(this, executor, object : BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                super.onAuthenticationError(errorCode, errString)
                unlockRequestInFlight = false
                if (errorCode == BiometricPrompt.ERROR_NEGATIVE_BUTTON) {
                    requestCredentialUnlock()
                } else {
                    finish()
                }
            }

            override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                super.onAuthenticationSucceeded(result)
                unlocked = true
                unlockRequestInFlight = false
            }

            override fun onAuthenticationFailed() {
                super.onAuthenticationFailed()
            }
        })
        unlockRequestInFlight = true
        biometricPrompt.authenticate(promptInfo)
    }

    private fun requestCredentialUnlock() {
        val keyguard = getSystemService(Context.KEYGUARD_SERVICE) as KeyguardManager
        val intent: Intent? = keyguard.createConfirmDeviceCredentialIntent(
            "Unlock Personal Running Tracker",
            "Verify your device PIN, pattern or password to view your data.",
        )
        if (intent == null) {
            unlockRequestInFlight = false
            TrackingPreferences(this).appLockEnabled = false
        } else {
            unlockRequestInFlight = true
            @Suppress("DEPRECATION")
            startActivityForResult(intent, REQUEST_UNLOCK)
        }
    }

    @Deprecated("Uses the system credential confirmation activity")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQUEST_UNLOCK) {
            unlockRequestInFlight = false
            if (resultCode == RESULT_OK) {
                unlocked = true
            } else {
                finish()
            }
        } else if (requestCode == REQUEST_BIOMETRIC) {
            unlockRequestInFlight = false
        }
    }
}

/** Runs callbacks on the main thread for BiometricPrompt. */
private class MainThreadExecutor : java.util.concurrent.Executor {
    private val handler = Handler(Looper.getMainLooper())
    override fun execute(command: Runnable) {
        handler.post(command)
    }
}
