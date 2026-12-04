package dev.schrammel.personal_running_tracker.domain.stats

/** Grade Adjusted Pace calculator.
 *
 * Converts observed pace on hilly terrain to equivalent flat-ground pace using
 * the GAP model: GAP pace = observed pace / (1 + coefficient × grade).
 *
 * A positive grade (uphill) makes GAP pace slower (higher seconds/km).
 * A negative grade (downhill) makes GAP pace faster (lower seconds/km).
 *
 * Computed from run-level elevation gain/loss already stored on RunEntity —
 * no noisy per-point GPS altitude required.
 */
object GradeAdjustedPaceCalculator {

    /** Compute GAP pace for a run given its observed pace and elevation deltas. */
    fun gapPace(
        observedPaceSecondsPerKm: Double,
        elevationGainMeters: Double,
        elevationLossMeters: Double,
        totalDistanceMeters: Double,
        coefficient: Double = 10.0,
    ): Double {
        require(coefficient >= 0.0) { "coefficient must be non-negative" }
        if (observedPaceSecondsPerKm <= 0.0 || totalDistanceMeters <= 0.0) {
            return observedPaceSecondsPerKm
        }

        val netGain = elevationGainMeters - elevationLossMeters
        val gradePercent = (netGain / totalDistanceMeters) * 100.0
        // Clamp grade to realistic range
        val clampedGrade = gradePercent.coerceIn(-15.0, 15.0)

        return observedPaceSecondsPerKm / (1.0 + coefficient * clampedGrade / 100.0)
    }
}