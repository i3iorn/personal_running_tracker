package dev.schrammel.personal_running_tracker.domain.gps

/**
 * Chooses the final outdoor distance and whether splits must be computed from the
 * smoothed or the raw track, keeping distance and splits on a consistent basis.
 *
 * Invariant: Gaussian smoothing reduces jitter, so the smoothed track length must not
 * exceed the raw track's chord length (beyond a 1 m rounding tolerance).
 * When smoothing inflates distance beyond that tolerance, we fall back to the raw
 * track and compute splits from that same track so distance and splits agree.
 */
object PostRunDistance {

    data class Choice(
        val finalDistanceMeters: Double,
        val useSmoothedTrack: Boolean,
    )

    fun chooseOutdoor(
        runtimeDistanceMeters: Double,
        rawGpsChordMeters: Double,
        smoothedDistanceMeters: Double,
        smoothingApplied: Boolean,
    ): Choice {
        if (!smoothingApplied || rawGpsChordMeters <= 0.0) {
            return Choice(runtimeDistanceMeters, useSmoothedTrack = false)
        }
        val smoothedValid = smoothedDistanceMeters > 0.0 &&
            smoothedDistanceMeters <= rawGpsChordMeters + 1.0
        return if (smoothedValid) {
            Choice(smoothedDistanceMeters, useSmoothedTrack = true)
        } else {
            Choice(rawGpsChordMeters, useSmoothedTrack = false)
        }
    }
}
