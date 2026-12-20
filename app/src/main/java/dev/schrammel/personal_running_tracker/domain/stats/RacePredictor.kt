package dev.schrammel.personal_running_tracker.domain.stats

import dev.schrammel.personal_running_tracker.model.RunRecord
import kotlin.math.pow

data class RacePrediction(
    val label: String,
    val distanceMeters: Double,
    val seconds: Long,
)

/** Local race-time estimates using the Riegel formula from recent best runs. */
object RacePredictor {

    private const val RIEGEL_EXPONENT = 1.06
    private const val DAY_MS = 86_400_000L

    private val distances = listOf(
        "5 km" to 5000.0,
        "10 km" to 10_000.0,
        "Half" to 21_097.5,
        "Marathon" to 42_195.0,
    )

    fun predict(
        runs: List<RunRecord>,
        nowMs: Long,
        recentDays: Int = 90,
    ): List<RacePrediction> {
        val cutoff = nowMs - recentDays * DAY_MS
        val eligible = runs.filter {
            it.startTimestamp >= cutoff &&
                it.distanceMeters >= 1000.0 &&
                it.elapsedDurationSeconds > 0L
        }
        if (eligible.isEmpty()) return emptyList()

        val best5kSeconds = eligible.minOf { run ->
            run.elapsedDurationSeconds * (5000.0 / run.distanceMeters).pow(RIEGEL_EXPONENT)
        }
        return distances.map { (label, distance) ->
            RacePrediction(
                label = label,
                distanceMeters = distance,
                seconds = (best5kSeconds * (distance / 5000.0).pow(RIEGEL_EXPONENT)).toLong(),
            )
        }
    }
}
