package dev.schrammel.personal_running_tracker.domain.stats

import dev.schrammel.personal_running_tracker.model.RunRecord
import java.util.Calendar
import java.util.TimeZone

/** Tracks progress toward a specific target (distance, pace, or duration) within a time window. */
class TargetTracker(private val target: dev.schrammel.personal_running_tracker.data.TargetEntity) {

    /** Calculate progress as a fraction (0..1) toward the target over the window. */
    fun progress(runs: List<RunRecord>, nowMs: Long): Double {
        val windowStart = _windowStart(nowMs, target)
        val relevantRuns = runs.filter { it.startTimestamp in windowStart until nowMs }
        
        return when (target.kind) {
            "DISTANCE" -> {
                val distance = relevantRuns.sumOf { it.distanceMeters }
                if (target.targetValue > 0.0) distance / target.targetValue else 0.0
            }
            "PACE" -> {
                val paces = relevantRuns.map { it.averagePaceSecondsPerKm }
                val pace = if (paces.isNotEmpty()) paces.sum() / paces.size else 0.0
                if (pace > 0.0 && target.targetValue > 0.0) {
                    (target.targetValue / pace).coerceIn(0.0, 1.0)
                } else 0.0
            }
            "DURATION" -> {
                val timeSpent = relevantRuns.sumOf { it.elapsedDurationSeconds }
                if (target.targetValue > 0.0) timeSpent / target.targetValue else 0.0
            }
            else -> 0.0
        }
    }

    /** Determine if target is complete within the window (progress >= 1.0). */
    fun isComplete(runs: List<RunRecord>, nowMs: Long): Boolean {
        return progress(runs, nowMs) >= 1.0
    }

    /** Window start for the target's period. */
    private fun _windowStart(nowMs: Long, target: dev.schrammel.personal_running_tracker.data.TargetEntity): Long {
        val cal = Calendar.getInstance(TimeZone.getTimeZone("UTC")).apply { timeInMillis = nowMs }
        return when (target.periodStartMs) {
            else -> {
                cal.set(Calendar.HOUR_OF_DAY, 0)
                cal.set(Calendar.MINUTE, 0)
                cal.set(Calendar.SECOND, 0)
                cal.set(Calendar.MILLISECOND, 0)
                cal.timeInMillis
            }
        }
    }
}
