package dev.schrammel.personal_running_tracker.domain.stats

import dev.schrammel.personal_running_tracker.domain.units.fmtUs

/** Shared labels for target and goal values, whose storage units are meters, seconds, or seconds/km. */
object TargetGoalPresentation {
    fun kindLabel(kind: String): String = when (kind) {
        "DISTANCE" -> "Distance"
        "PACE" -> "Pace"
        "DURATION", "TIME" -> "Duration"
        "RACE" -> "Race"
        else -> kind.lowercase().replaceFirstChar { it.uppercase() }
    }

    fun valueLabel(kind: String): String = when (kind) {
        "DISTANCE", "RACE" -> "Distance (m)"
        "PACE" -> "Pace (s/km)"
        "DURATION", "TIME" -> "Duration (s)"
        else -> "Value"
    }

    fun formatValue(kind: String, value: Double): String = when (kind) {
        "DISTANCE", "RACE" -> fmtUs("%.1f m", value)
        "PACE" -> fmtUs("%.1f s/km", value)
        "DURATION", "TIME" -> fmtUs("%.1f s", value)
        else -> fmtUs("%.1f", value)
    }
}
