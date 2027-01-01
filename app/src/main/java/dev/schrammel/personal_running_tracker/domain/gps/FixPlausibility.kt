package dev.schrammel.personal_running_tracker.domain.gps

/**
 * Implausible-fix rejection (ultra review #10): a single wild fix must not
 * poison the route, distance, splits or map. A fix is rejected when the implied
 * segment speed is beyond human or vehicle plausibility AND the fix itself is
 * not high-accuracy (accurate high-speed fixes — e.g. riding in a car home —
 * are legitimate and kept). Pure Kotlin.
 */
object FixPlausibility {

    const val MAX_IMPLIED_SPEED_MPS = 15.0   // 54 km/h
    const val ACCURACY_TRUST_METERS = 10.0

    enum class OutdoorRejection { POOR_ACCURACY, IMPLAUSIBLE_SPEED, TELEPORT_JUMP }

    fun isImplausible(
        segmentDistanceMeters: Double,
        segmentDurationMs: Long,
        accuracyMeters: Float,
    ): Boolean {
        if (segmentDurationMs <= 0) return false
        if (accuracyMeters <= ACCURACY_TRUST_METERS) return false
        val speed = segmentDistanceMeters / (segmentDurationMs / 1000.0)
        return speed > MAX_IMPLIED_SPEED_MPS
    }

    /**
     * Outdoor running gate. Unlike [isImplausible], this checks fix accuracy first,
     * bounds implied segment speed to human running plausibility across gaps of ANY length
     * (not just sub-10s gaps), and returns a reason so callers can skip the fix without
     * moving their last accepted anchor (the next good fix then bridges the gap cleanly).
     *
     * @param hasAnchor true when a previous accepted anchor exists (segment was measured from it)
     * @param maxAcceptedAccuracyMeters fixes worse than this are rejected outright
     * @param maxSpeedMps implied segment speed ceiling for non-precision fixes (e.g. 7 m/s)
     * @param maxJumpMeters absolute jump ceiling for short (<10 s) gaps
     */
    fun rejectForOutdoorRun(
        segmentMeters: Double,
        gapMs: Long,
        hasAnchor: Boolean,
        accuracyMeters: Float,
        maxAcceptedAccuracyMeters: Float,
        maxSpeedMps: Double,
        maxJumpMeters: Double,
    ): OutdoorRejection? {
        // Accuracy <= 0 means the provider did not supply accuracy (or a bogus value).
        if (accuracyMeters <= 0f || accuracyMeters > maxAcceptedAccuracyMeters) {
            return OutdoorRejection.POOR_ACCURACY
        }
        if (!hasAnchor || gapMs <= 0L) return null

        val segmentSpeedMps = segmentMeters / (gapMs / 1000.0)
        // High-speed fixes are only kept when the fix itself is accurate (< 10 m).
        if (segmentSpeedMps > maxSpeedMps && accuracyMeters > ACCURACY_TRUST_METERS) {
            return OutdoorRejection.IMPLAUSIBLE_SPEED
        }
        if (segmentMeters > maxJumpMeters && gapMs < 10_000L) {
            return OutdoorRejection.TELEPORT_JUMP
        }
        return null
    }
}
