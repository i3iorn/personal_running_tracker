package dev.schrammel.personal_running_tracker

import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import androidx.test.core.app.ApplicationProvider
import dev.schrammel.personal_running_tracker.settings.TrackingPreferences
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class SettingsRegressionTest {

    private lateinit var activity: SettingsActivity
    private lateinit var prefs: TrackingPreferences

    @Before
    fun setUp() {
        prefs = TrackingPreferences(ApplicationProvider.getApplicationContext())
        prefs.resetAll()
        activity = Robolectric.buildActivity(SettingsActivity::class.java).setup().get()
    }

    private fun container(): LinearLayout = activity.findViewById(R.id.settingsContainer)

    private fun collectAllViews(root: ViewGroup, acc: MutableList<View>) {
        for (i in 0 until root.childCount) {
            val child = root.getChildAt(i)
            acc.add(child)
            if (child is ViewGroup) collectAllViews(child, acc)
        }
    }

    private fun allViews(): List<View> = mutableListOf<View>().also { collectAllViews(container(), it) }

    private fun expandAllSections() {
        for (i in 0 until container().childCount) {
            val section = container().getChildAt(i) as? ViewGroup ?: continue
            val header = section.getChildAt(0) ?: continue
            if (header.isClickable) header.performClick()
        }
    }

    private fun dragSlider(bar: SeekBar, value: Int) {
        val field = SeekBar::class.java.getDeclaredField("mOnSeekBarChangeListener")
        field.isAccessible = true
        val listener = field.get(bar) as SeekBar.OnSeekBarChangeListener
        bar.progress = value
        listener.onProgressChanged(bar, value, true)
    }

    @Test
    fun `fractional slider reaches its advertised maximum`() {
        val bar = allViews().filterIsInstance<SeekBar>().first {
            it.contentDescription?.toString()?.startsWith("Pace: min speed") == true
        }
        assertEquals(12, bar.max)
        dragSlider(bar, bar.max)
        assertEquals(0.6, prefs.paceMinSpeedMps.toDouble(), 0.001)
    }

    @Test
    fun `invalid gear distance stays visible and valid distance is saved`() {
        expandAllSections()
        val field = allViews().filterIsInstance<EditText>().first {
            it.contentDescription == "Retire after (meters)"
        }
        val original = prefs.gearRetireDistanceMeters

        field.requestFocus()
        field.setText("not-a-number")
        field.clearFocus()
        assertNotNull(field.error)
        assertEquals(original, prefs.gearRetireDistanceMeters)

        field.requestFocus()
        field.setText("900000")
        field.clearFocus()
        assertNull(field.error)
        assertEquals(900_000, prefs.gearRetireDistanceMeters)
    }

    @Test
    fun `search cannot reveal expert sections when expert mode is off`() {
        prefs.showExpertSettings = false
        activity.findViewById<EditText>(R.id.settingsSearch).setText("GPS scheduling")

        val expertSection = (0 until container().childCount).mapNotNull { index ->
            container().getChildAt(index) as? ViewGroup
        }.first { section ->
            val header = section.getChildAt(0) as? ViewGroup
            val title = header?.getChildAt(0) as? TextView
            title?.text?.toString()?.startsWith("GPS scheduling") == true
        }
        assertEquals(View.GONE, expertSection.visibility)
    }

    @Test
    fun `search with no matches shows an empty state`() {
        activity.findViewById<EditText>(R.id.settingsSearch).setText("no-such-setting-123")
        assertEquals(
            View.VISIBLE,
            activity.findViewById<TextView>(R.id.settingsNoResults).visibility,
        )
    }
}
