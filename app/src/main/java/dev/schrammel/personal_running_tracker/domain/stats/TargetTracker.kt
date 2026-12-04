package dev.schrammel.personal_running_tracker.domain.stats

import dev.schrammel.personal_running_tracker.model.RunRecord
import java.util.Calendar
import java.util.TimeZone

/** Tracks progress toward a specific target (distance, pace, or duration) within a time window. */
class TargetTracker(private val target: dev.schrammel.personal_running_tracker.data.TargetEntity) {

    /** Calculate progress as a fraction (0..1) toward the target over the window. */
    fun progress(runs: List<RunRecord>, nowMs: Long): Double {
        val windowStart = target.periodStartMs
        val windowEnd = minOf(target.periodEndMs, nowMs)
        if (windowEnd <= windowStart) return 0.0
        val relevantRuns = runs.filter { it.startTimestamp in windowStart until windowEnd &&
            (target.activityType == null || it.activityType == target.activityType) }
        
        return when (target.kind) {
            "DISTANCE", "RACE" -> {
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

}
