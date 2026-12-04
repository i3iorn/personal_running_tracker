package dev.schrammel.personal_running_tracker.domain.route

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/** A historical run that may be compared with the run currently being viewed. */
data class RouteMatchCandidate(
    val runId: Long,
    val fingerprint: RouteFingerprint,
    val distanceMeters: Double,
    val durationSeconds: Long,
    val averagePaceSecondsPerKm: Double,
    val startTimestampMs: Long,
)

/** The result of matching two fingerprints, including the deltas shown in the UI. */
data class MatchedRun(
    val runId: Long,
    val similarityMeters: Double,
    val reversed: Boolean,
    val distanceMeters: Double,
    val durationSeconds: Long,
    val averagePaceSecondsPerKm: Double,
    val startTimestampMs: Long,
    /** current distance - matched distance (positive means the current run is longer). */
    val distanceDeltaMeters: Double,
    /** current pace - matched pace (positive means the matched run was faster). */
    val paceDeltaSecondsPerKm: Double,
)

/**
 * Matches GPS polylines by shape rather than by exact coordinates. A route is
 * considered the same when its length is within a tolerance and its distance
 * samples stay close to the reference, either forwards or backwards.
 */
object RouteMatcher {
    const val DEFAULT_TOLERANCE_METERS = 75.0
    const val DEFAULT_LENGTH_RATIO_TOLERANCE = 0.25

    fun match(
        current: RouteFingerprint,
        currentPaceSecondsPerKm: Double,
        candidate: RouteMatchCandidate,
        toleranceMeters: Double = DEFAULT_TOLERANCE_METERS,
        lengthRatioTolerance: Double = DEFAULT_LENGTH_RATIO_TOLERANCE,
        currentDistanceMeters: Double = current.totalDistanceMeters,
    ): MatchedRun? {
        if (toleranceMeters <= 0.0 || current.totalDistanceMeters <= 0.0) return null
        val longer = max(current.totalDistanceMeters, candidate.fingerprint.totalDistanceMeters)
        if (longer <= 0.0) return null
        val lengthDifference = abs(current.totalDistanceMeters - candidate.fingerprint.totalDistanceMeters)
        if (lengthDifference / longer > lengthRatioTolerance.coerceIn(0.0, 1.0)) return null

        val forward = current.averageDistanceMetersTo(candidate.fingerprint, reversed = false)
        val backward = current.averageDistanceMetersTo(candidate.fingerprint, reversed = true)
        val reversed = backward != null && (forward == null || backward < forward)
        val similarity = min(forward ?: Double.POSITIVE_INFINITY, backward ?: Double.POSITIVE_INFINITY)
        if (!similarity.isFinite() || similarity > toleranceMeters) return null

        return MatchedRun(
            runId = candidate.runId,
            similarityMeters = similarity,
            reversed = reversed,
            distanceMeters = candidate.distanceMeters,
            durationSeconds = candidate.durationSeconds,
            averagePaceSecondsPerKm = candidate.averagePaceSecondsPerKm,
            startTimestampMs = candidate.startTimestampMs,
            distanceDeltaMeters = currentDistanceMeters - candidate.distanceMeters,
            paceDeltaSecondsPerKm = currentPaceSecondsPerKm - candidate.averagePaceSecondsPerKm,
        )
    }

    /**
     * Returns up to [maxResults] prior runs whose shape matches [current], closest first.
     * [candidates] should already exclude the current run.
     */
    fun findMatches(
        current: RouteFingerprint,
        currentPaceSecondsPerKm: Double,
        candidates: List<RouteMatchCandidate>,
        toleranceMeters: Double = DEFAULT_TOLERANCE_METERS,
        lengthRatioTolerance: Double = DEFAULT_LENGTH_RATIO_TOLERANCE,
        maxResults: Int = 5,
        currentDistanceMeters: Double = current.totalDistanceMeters,
    ): List<MatchedRun> {
        if (maxResults <= 0) return emptyList()
        return candidates
            .mapNotNull {
                match(
                    current,
                    currentPaceSecondsPerKm,
                    it,
                    toleranceMeters,
                    lengthRatioTolerance,
                    currentDistanceMeters,
                )
            }
            .sortedWith(compareBy<MatchedRun> { it.similarityMeters }.thenByDescending { it.startTimestampMs })
            .take(maxResults)
    }
}
