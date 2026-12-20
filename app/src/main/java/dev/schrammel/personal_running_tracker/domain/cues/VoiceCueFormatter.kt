package dev.schrammel.personal_running_tracker.domain.cues

import dev.schrammel.personal_running_tracker.domain.units.Units
import dev.schrammel.personal_running_tracker.domain.units.fmtUs
import kotlin.math.roundToInt

/**
 * Pure, deterministic text for spoken running cues. Kept Android-free so the
 * wording and unit handling can be unit-tested without a TTS engine.
 */
object VoiceCueFormatter {

    fun spokenDuration(ms: Long): String {
        val totalSeconds = (ms / 1000.0).roundToInt().coerceAtLeast(0)
        val hours = totalSeconds / 3600
        val minutes = (totalSeconds % 3600) / 60
        val seconds = totalSeconds % 60
        val parts = mutableListOf<String>()
        if (hours > 0) parts += plural(hours, "hour")
        if (minutes > 0) parts += plural(minutes, "minute")
        if (seconds > 0 || parts.isEmpty()) parts += plural(seconds, "second")
        return parts.joinToString(" ")
    }

    fun distanceCue(
        distanceMeters: Double,
        elapsedMs: Long,
        averagePaceSecondsPerMeter: Double,
        distanceUnit: String,
        paceUnit: String,
    ): String {
        val distance = Units.distance(distanceMeters, distanceUnit)
        val distanceText = if (distance == distance.toLong().toDouble()) {
            distance.toLong().toString()
        } else {
            fmtUs("%.1f", distance)
        }
        val unitWord = if (Units.isMetricDistance(distanceUnit)) {
            if (distance == 1.0) "kilometer" else "kilometers"
        } else {
            if (distance == 1.0) "mile" else "miles"
        }
        val paceWord = if (paceUnit == "MIN_PER_MILE") "mile" else "kilometer"
        val paceText = Units.paceText(averagePaceSecondsPerMeter, paceUnit)
        return "$distanceText $unitWord. ${spokenDuration(elapsedMs)}. " +
            "Average pace $paceText per $paceWord."
    }

    fun lapCue(
        lapNumber: Int,
        lapDistanceMeters: Double,
        lapDurationMs: Long,
        distanceUnit: String,
    ): String {
        val distance = Units.distance(lapDistanceMeters, distanceUnit)
        val distanceText = if (distance == distance.toLong().toDouble()) {
            distance.toLong().toString()
        } else {
            fmtUs("%.1f", distance)
        }
        val unitWord = if (Units.isMetricDistance(distanceUnit)) {
            if (distance == 1.0) "kilometer" else "kilometers"
        } else {
            if (distance == 1.0) "mile" else "miles"
        }
        return "Lap $lapNumber. $distanceText $unitWord in ${spokenDuration(lapDurationMs)}."
    }

    fun pauseCue(paused: Boolean): String = if (paused) "Paused." else "Resumed."

    fun finishCue(distanceMeters: Double, elapsedMs: Long, distanceUnit: String): String {
        val distance = Units.distance(distanceMeters, distanceUnit)
        val distanceText = fmtUs("%.2f", distance)
        val unitWord = if (Units.isMetricDistance(distanceUnit)) {
            if (distance == 1.0) "kilometer" else "kilometers"
        } else {
            if (distance == 1.0) "mile" else "miles"
        }
        return "Run finished. $distanceText $unitWord in ${spokenDuration(elapsedMs)}."
    }

    private fun plural(count: Int, unit: String): String =
        "$count $unit" + if (count == 1) "" else "s"
}
