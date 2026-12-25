package dev.schrammel.personal_running_tracker

import android.view.View
import android.os.Looper
import android.widget.EditText
import androidx.appcompat.app.AlertDialog
import androidx.test.core.app.ApplicationProvider
import dev.schrammel.personal_running_tracker.data.AppDatabase
import dev.schrammel.personal_running_tracker.settings.TrackingPreferences
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.shadows.ShadowDialog
import org.robolectric.Shadows.shadowOf

@RunWith(RobolectricTestRunner::class)
class TargetGoalDialogTest {

    @Before
    fun setUp() {
        AppDatabase.closeInstance()
        val prefs = TrackingPreferences(ApplicationProvider.getApplicationContext())
        prefs.resetAll()
        prefs.appLockEnabled = false
    }

    @Test
    fun `invalid target stays open with an inline error`() {
        val activity = Robolectric.buildActivity(TargetsActivity::class.java).setup().get()
        activity.findViewById<View>(R.id.targetsFAB).performClick()
        shadowOf(Looper.getMainLooper()).idle()
        val dialog = ShadowDialog.getLatestDialog() as AlertDialog
        val input = dialog.findViewById<EditText>(R.id.valueEditText)!!
        input.setText("")

        dialog.getButton(AlertDialog.BUTTON_POSITIVE).performClick()
        shadowOf(Looper.getMainLooper()).idle()

        assertTrue(dialog.isShowing)
        assertNotNull(input.error)
    }

    @Test
    fun `invalid goal stays open with an inline error`() {
        val activity = Robolectric.buildActivity(GoalsActivity::class.java).setup().get()
        activity.findViewById<View>(R.id.goalsFAB).performClick()
        shadowOf(Looper.getMainLooper()).idle()
        val dialog = ShadowDialog.getLatestDialog() as AlertDialog
        val input = dialog.findViewById<EditText>(R.id.valueEditText)!!
        input.setText("")

        dialog.getButton(AlertDialog.BUTTON_POSITIVE).performClick()
        shadowOf(Looper.getMainLooper()).idle()

        assertTrue(dialog.isShowing)
        assertNotNull(input.error)
    }
}
