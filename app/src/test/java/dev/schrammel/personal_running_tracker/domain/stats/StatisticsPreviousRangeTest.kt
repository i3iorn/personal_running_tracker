package dev.schrammel.personal_running_tracker.domain.stats

import dev.schrammel.personal_running_tracker.model.TimeRange
import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.Calendar
import java.util.GregorianCalendar
import java.util.TimeZone

class StatisticsPreviousRangeTest {
    private val utc = TimeZone.getTimeZone("UTC")

    private fun timestamp(year: Int, month: Int, day: Int, hour: Int = 12): Long =
        GregorianCalendar(utc).apply {
            clear()
            set(year, month, day, hour, 0, 0)
        }.timeInMillis

    @Test
    fun `current month compares with the previous calendar month`() {
        val now = timestamp(2026, Calendar.JUNE, 15)
        val current = StatisticsEngine.rangeBounds(TimeRange.CURRENT_MONTH, now)!!
        val previous = StatisticsEngine.previousRangeBounds(TimeRange.CURRENT_MONTH, now)!!

        assertEquals(timestamp(2026, Calendar.MAY, 1, 0), previous.first)
        assertEquals(current.first, previous.second)
    }

    @Test
    fun `rolling range compares with the preceding equal window`() {
        val now = timestamp(2026, Calendar.JUNE, 15)
        val current = StatisticsEngine.rangeBounds(TimeRange.LAST_7_DAYS, now)!!
        val previous = StatisticsEngine.previousRangeBounds(TimeRange.LAST_7_DAYS, now)!!
        val length = current.second - current.first

        assertEquals(current.first - length, previous.first)
        assertEquals(current.first, previous.second)
    }
}
