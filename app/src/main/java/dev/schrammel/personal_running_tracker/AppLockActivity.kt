package dev.schrammel.personal_running_tracker

import android.app.KeyguardManager
import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.ProcessLifecycleOwner
import dev.schrammel.personal_running_tracker.settings.TrackingPreferences

/** Shared device-credential gate for screens that expose personal running history. */
abstract class AppLockActivity : AppCompatActivity() {
    companion object {
        private const val REQUEST_UNLOCK = 7314
        @Volatile private var unlocked = false
        @Volatile private var observerInstalled = false
    }

    private var unlockRequestInFlight = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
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
            val keyguard = getSystemService(Context.KEYGUARD_SERVICE) as KeyguardManager
            val intent: Intent? = keyguard.createConfirmDeviceCredentialIntent(
                "Unlock Personal Running Tracker",
                "Verify your device PIN, pattern or password to view your data.",
            )
            if (intent == null) {
                TrackingPreferences(this).appLockEnabled = false
            } else {
                unlockRequestInFlight = true
                @Suppress("DEPRECATION")
                startActivityForResult(intent, REQUEST_UNLOCK)
            }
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
        }
    }
}
