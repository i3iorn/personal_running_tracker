package dev.schrammel.personal_running_tracker.domain.stats

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

data class StreakSummary(
    val currentDays: Int,
    val longestDays: Int,
    val activeDaysLast30: Int,
)

/** Consecutive active-day streaks and 30-day consistency from local run dates. */
object StreakCalculator {

    fun compute(
        runStartTimestamps: List<Long>,
        nowMs: Long,
        zone: ZoneId = ZoneId.systemDefault(),
    ): StreakSummary {
        if (runStartTimestamps.isEmpty()) return StreakSummary(0, 0, 0)
        val days = runStartTimestamps
            .map { Instant.ofEpochMilli(it).atZone(zone).toLocalDate() }
            .toSortedSet()

        var longest = 0
        var run = 0
        var previous: LocalDate? = null
        for (day in days) {
            run = if (previous != null && previous.plusDays(1) == day) run + 1 else 1
            if (run > longest) longest = run
            previous = day
        }

        val today = Instant.ofEpochMilli(nowMs).atZone(zone).toLocalDate()
        var cursor: LocalDate? = when {
            days.contains(today) -> today
            days.contains(today.minusDays(1)) -> today.minusDays(1)
            else -> null
        }
        var current = 0
        while (cursor != null && days.contains(cursor)) {
            current++
            cursor = cursor.minusDays(1)
        }

        val cutoff = today.minusDays(29)
        val activeLast30 = days.count { !it.isBefore(cutoff) && !it.isAfter(today) }
        return StreakSummary(current, longest, activeLast30)
    }
}
