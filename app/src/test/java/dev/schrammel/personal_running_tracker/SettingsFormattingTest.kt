package dev.schrammel.personal_running_tracker

import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner

/** Unit tests for the SettingsActivity number-formatting helpers. */
@RunWith(RobolectricTestRunner::class)
class SettingsFormattingTest {

    private fun activity(): SettingsActivity =
        Robolectric.buildActivity(SettingsActivity::class.java).setup().get()

    @Test
    fun `formatValue renders integer-valued numbers as whole numbers`() {
        val a = activity()
        assertEquals("5", a.formatValue(5.0, 1.0))
        assertEquals("10", a.formatValue(10.0, 2.0))
        assertEquals("0", a.formatValue(0.0, 1.0))
    }

    @Test
    fun `formatValue keeps one decimal for fractional values`() {
        val a = activity()
        assertEquals("1.5", a.formatValue(1.5, 0.5))
    }

    @Test
    fun `formatValue uses step precision without trailing zeros`() {
        val a = activity()
        assertEquals("0.3", a.formatValue(0.3, 0.1))
        assertEquals("0.05", a.formatValue(0.05, 0.05))
        assertEquals("1.05", a.formatValue(1.05, 0.05))
    }

    @Test
    fun `fmtNum renders whole numbers without decimals`() {
        val a = activity()
        assertEquals("5", a.fmtNum(5.0))
        assertEquals("10", a.fmtNum(10.0))
        assertEquals("0", a.fmtNum(0.0))
    }

    @Test
    fun `fmtNum keeps one decimal for fractional values`() {
        val a = activity()
        assertEquals("0.3", a.fmtNum(0.3))
        assertEquals("1.5", a.fmtNum(1.5))
    }
}
