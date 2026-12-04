package dev.schrammel.personal_running_tracker.domain.stats

import dev.schrammel.personal_running_tracker.model.RunRecord
import java.util.Calendar
import java.util.TimeZone

/** Engine for tracking progress toward recurring period goals (weekly, monthly, yearly, race). */
class GoalEngine(private val goal: dev.schrammel.personal_running_tracker.data.GoalEntity) {

    /** Calculate progress for a time window. */
    fun progress(runs: List<RunRecord>, nowMs: Long): Double {
        // Get the period bounds
        val bounds = _periodBounds(goal.period, nowMs)
        val startMs = bounds.first
        val endMs = bounds.second
        
        // Filter runs within the period
        val relevantRuns = runs.filter { it.startTimestamp in startMs until endMs }
        
        return when (goal.kind) {
            "DISTANCE" -> {
                val distance = relevantRuns.sumOf { it.distanceMeters }
                if (goal.targetValue > 0.0) distance / goal.targetValue else 0.0
            }
            "TIME" -> {
                val timeSpent = relevantRuns.sumOf { it.elapsedDurationSeconds }
                if (goal.targetValue > 0.0) timeSpent / goal.targetValue else 0.0
            }
            "PACE" -> {
                val paces = relevantRuns.map { it.averagePaceSecondsPerKm }
                val pace = if (paces.isNotEmpty()) paces.sum() / paces.size else 0.0
                if (pace > 0.0 && goal.targetValue > 0.0) {
                    (goal.targetValue / pace).coerceIn(0.0, 1.0)
                } else 0.0
            }
            "RACE" -> {
                val distance = relevantRuns.sumOf { it.distanceMeters }
                if (goal.targetValue > 0.0) distance / goal.targetValue else 0.0
            }
            else -> 0.0
        }
    }

    /** Determine if goal is complete within the time window. */
    fun isComplete(runs: List<RunRecord>, nowMs: Long): Boolean {
        return progress(runs, nowMs) >= 1.0
    }

    private fun _periodBounds(period: String, nowMs: Long): Pair<Long, Long> {
        val cal = Calendar.getInstance(TimeZone.getTimeZone("UTC")).apply { timeInMillis = nowMs }
        
        return when (period) {
            "WEEKLY" -> {
                cal.set(Calendar.HOUR_OF_DAY, 0)
                cal.set(Calendar.MINUTE, 0)
                cal.set(Calendar.SECOND, 0)
                cal.set(Calendar.MILLISECOND, 0)
                cal.set(Calendar.DAY_OF_WEEK, cal.firstDayOfWeek)
                val weekStart = cal.timeInMillis
                cal.add(Calendar.DAY_OF_YEAR, 7)
                val weekEnd = cal.timeInMillis
                weekStart to weekEnd
            }
            "MONTHLY" -> {
                cal.set(Calendar.DAY_OF_MONTH, 1)
                cal.set(Calendar.HOUR_OF_DAY, 0)
                cal.set(Calendar.MINUTE, 0)
                cal.set(Calendar.SECOND, 0)
                cal.set(Calendar.MILLISECOND, 0)
                val monthStart = cal.timeInMillis
                cal.add(Calendar.MONTH, 1)
                val monthEnd = cal.timeInMillis
                monthStart to monthEnd
            }
            "YEARLY" -> {
                cal.set(Calendar.DAY_OF_YEAR, 1)
                cal.set(Calendar.HOUR_OF_DAY, 0)
                cal.set(Calendar.MINUTE, 0)
                cal.set(Calendar.SECOND, 0)
                cal.set(Calendar.MILLISECOND, 0)
                val yearStart = cal.timeInMillis
                cal.add(Calendar.YEAR, 1)
                val yearEnd = cal.timeInMillis
                yearStart to yearEnd
            }
            "RACE" -> {
                goal.startMs to minOf(goal.endMs, nowMs)
            }
            else -> {
                nowMs to nowMs + 1L
            }
        }
    }
}
