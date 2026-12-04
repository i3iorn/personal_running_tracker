package dev.schrammel.personal_running_tracker.domain.stats

import dev.schrammel.personal_running_tracker.model.GpsObservation

/** Pace Zone Calculator — computes pace zones for a run based on speed samples.
 *
 * 5 Zones based on percentage of threshold speed:
 *   Zone 1: < 70% of threshold speed (easy)
 *   Zone 2: 70-85% of threshold speed (moderate)
 *   Zone 3: 85-95% of threshold speed (hard)
 *   Zone 4: 95-105% of threshold speed (very hard)
 *   Zone 5: > 105% of threshold speed (all-out)
 *
 * Input: time-ordered GpsObservation samples
 * Output: map of zone number (1-5) to total seconds spent in that zone
 *
 * Threshold speed is derived from gapCoefficient:
 *   thresholdPaceSecondsPerKm = gapCoefficient × 30 seconds/km (e.g. 10 → 300 sec/km = 5:00/km)
 *   thresholdSpeedMps = 1000 / thresholdPaceSecondsPerKm
 *
 * All calculations are pure and Android-independent.
 */
object PaceZoneCalculator {

    /** Compute time spent in each pace zone for each run.
     *
     * @param observations time-ordered GpsObservation samples by timestamp
     * @param gapCoefficient multiplier for threshold pace (default 10.0 → 300 sec/km)
     * @return map of zone index (1-5) to total time in seconds
     */
    fun computeZones(
        observations: List<GpsObservation>,
        gapCoefficient: Double = 10.0,
        zoneBoundariesPercent: List<Int> = listOf(70, 85, 95, 105),
    ): Map<Int, Long> {
        if (observations.size < 2) return emptyMap()

        val thresholdPaceSecondsPerKm = 300.0 * (gapCoefficient / 10.0)
        val thresholdSpeedMps = 1000.0 / thresholdPaceSecondsPerKm

        // Zone boundaries as fractions of threshold speed
        val zoneRatios = zoneBoundariesPercent.take(4).let { values ->
            if (values.size == 4 && values.zipWithNext().all { it.first < it.second }) values.map { it / 100.0 }
            else listOf(0.7, 0.85, 0.95, 1.05)
        }

        val zoneSeconds = mutableListOf<Double>(0.0, 0.0, 0.0, 0.0, 0.0) // 5 entries, index 0-4

        for (i in 0 until observations.size - 1) {
            val current = observations[i]
            val next = observations[i + 1]
            val timeDeltaMs = next.timestamp - current.timestamp
            if (timeDeltaMs <= 0) continue

            // Determine zone based on current speed
            val speedRatio = current.speedMetersPerSecond / thresholdSpeedMps
            val zoneIndex = when {
                speedRatio < zoneRatios[0] -> 0   // Zone 1
                speedRatio < zoneRatios[1] -> 1   // Zone 2
                speedRatio < zoneRatios[2] -> 2   // Zone 3
                speedRatio < zoneRatios[3] -> 3   // Zone 4
                else -> 4                         // Zone 5
            }

            zoneSeconds[zoneIndex] += timeDeltaMs / 1000.0 // convert ms to seconds
        }

        // Build result map with zone numbers 1-5
        val result = mutableMapOf<Int, Long>()
        for ((index, seconds) in zoneSeconds.withIndex()) {
            result[index + 1] = seconds.toLong()
        }
        return result
    }

    /** Return a human-readable summary of pace zones for a run. */
    fun zoneSummary(zoneTimes: Map<Int, Long>): String {
        return "Z1: ${zoneTimes[1] ?: 0}s | Z2: ${zoneTimes[2] ?: 0}s | Z3: ${zoneTimes[3] ?: 0}s | Z4: ${zoneTimes[4] ?: 0}s | Z5: ${zoneTimes[5] ?: 0}s"
    }
}
