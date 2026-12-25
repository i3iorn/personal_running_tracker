package dev.schrammel.personal_running_tracker

import android.content.Context
import androidx.appcompat.view.ContextThemeWrapper
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.math.pow

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "night")
class UiProtectionTest {

    @Test
    fun `all personal-data screens use the app lock`() {
        val screens = listOf(
            MainActivity::class.java,
            RunDetailActivity::class.java,
            SettingsActivity::class.java,
            StatisticsActivity::class.java,
            TargetsActivity::class.java,
            GoalsActivity::class.java,
            LapActivity::class.java,
            SafetyContactsActivity::class.java,
            RouteActivity::class.java,
            OfflineMapsActivity::class.java,
            SuggestedRoutesActivity::class.java,
            HeatmapActivity::class.java,
        )

        screens.forEach { screen ->
            assertTrue(
                "${screen.simpleName} must inherit AppLockActivity",
                AppLockActivity::class.java.isAssignableFrom(screen),
            )
        }
    }

    @Test
    fun `night theme keeps primary and secondary labels readable`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val themedContext = ContextThemeWrapper(context, R.style.BaseApplicationTheme)
        val attrs = intArrayOf(
            com.google.android.material.R.attr.colorPrimary,
            com.google.android.material.R.attr.colorOnPrimary,
            com.google.android.material.R.attr.colorSecondary,
            com.google.android.material.R.attr.colorOnSecondary,
        )
        val values = themedContext.obtainStyledAttributes(attrs)
        try {
            assertContrast(values.getColor(0, 0), values.getColor(1, 0), "primary")
            assertContrast(values.getColor(2, 0), values.getColor(3, 0), "secondary")
        } finally {
            values.recycle()
        }
    }

    private fun assertContrast(background: Int, foreground: Int, label: String) {
        val ratio = contrastRatio(background, foreground)
        assertTrue("$label contrast was $ratio", ratio >= 4.5)
    }

    private fun contrastRatio(first: Int, second: Int): Double {
        val firstLuminance = luminance(first)
        val secondLuminance = luminance(second)
        val lighter = maxOf(firstLuminance, secondLuminance)
        val darker = minOf(firstLuminance, secondLuminance)
        return (lighter + 0.05) / (darker + 0.05)
    }

    private fun luminance(color: Int): Double {
        fun channel(value: Int): Double {
            val linear = value / 255.0
            return if (linear <= 0.04045) linear / 12.92 else ((linear + 0.055) / 1.055).pow(2.4)
        }
        return 0.2126 * channel(android.graphics.Color.red(color)) +
            0.7152 * channel(android.graphics.Color.green(color)) +
            0.0722 * channel(android.graphics.Color.blue(color))
    }
}
