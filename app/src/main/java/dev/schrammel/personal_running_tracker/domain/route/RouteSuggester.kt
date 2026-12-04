package dev.schrammel.personal_running_tracker.domain.route

import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.round
import kotlin.math.sin

/** One recent run reduced to the data route suggestions need. */
data class RouteRun(
    val runId: Long,
    val startTimestampMs: Long,
    val distanceMeters: Double,
    val points: List<RoutePoint>,
)

/**
 * A cluster of runs that started in roughly the same place, with the common
 * distance and overall heading the user tends to run from there.
 */
data class RouteSuggestion(
    val start: RoutePoint,
    val runIds: List<Long>,
    val representativeRunId: Long,
    val averageDistanceMeters: Double,
    val commonDistanceMeters: Double,
    val averageHeadingDegrees: Double,
    val headingLabel: String,
    val lastRunTimestampMs: Long,
) {
    val runCount: Int get() = runIds.size
}

private const val HEADING_SAMPLE_METERS = 500.0

/**
 * Groups recent run start points into nearby clusters and summarises each
 * cluster. All computation is local and deterministic; the UI only supplies
 * runs that already have GPS tracks.
 */
object RouteSuggester {

    fun suggest(
        runs: List<RouteRun>,
        clusterRadiusMeters: Double = 300.0,
        distanceBucketMeters: Double = 500.0,
        maxSuggestions: Int = 5,
    ): List<RouteSuggestion> {
        if (runs.isEmpty() || maxSuggestions <= 0) return emptyList()
        val radius = clusterRadiusMeters.coerceAtLeast(1.0)
        val bucket = distanceBucketMeters.coerceAtLeast(1.0)

        val usable = runs.filter { run ->
            run.distanceMeters > 0.0 && run.points.count { it.isValid } >= 2
        }
        if (usable.isEmpty()) return emptyList()

        // Most recent first so ties and cluster seeds are stable and fresh.
        val ordered = usable.sortedByDescending { it.startTimestampMs }
        val clusters = mutableListOf<MutableCluster>()
        for (run in ordered) {
            val start = run.points.first { it.isValid }
            val nearest = clusters.minByOrNull { it.seed.distanceMetersTo(start) }
            if (nearest != null && nearest.seed.distanceMetersTo(start) <= radius) {
                nearest.members.add(run)
            } else {
                clusters.add(MutableCluster(start, mutableListOf(run)))
            }
        }

        return clusters
            .map { cluster -> cluster.toSuggestion(bucket) }
            .sortedWith(
                compareByDescending<RouteSuggestion> { it.runCount }
                    .thenByDescending { it.lastRunTimestampMs }
                    .thenBy { it.averageDistanceMeters }
            )
            .take(maxSuggestions)
    }

    private class MutableCluster(
        val seed: RoutePoint,
        val members: MutableList<RouteRun>,
    ) {
        fun toSuggestion(distanceBucketMeters: Double): RouteSuggestion {
            val starts = members.map { it.points.first { point -> point.isValid } }
            val meanLatitude = starts.map { it.latitude }.average()
            val meanLongitude = starts.map { it.longitude }.average()
            val averageDistance = members.map { it.distanceMeters }.average()
            val commonDistance =
                (round(averageDistance / distanceBucketMeters) * distanceBucketMeters)
                    .coerceAtLeast(distanceBucketMeters / 2.0)
            val headings = members.mapNotNull { it.headingDegrees() }
            val averageHeading = circularMeanDegrees(headings)
            val representative = members.minWithOrNull(
                compareBy<RouteRun> { kotlin.math.abs(it.distanceMeters - averageDistance) }
                    .thenByDescending { it.startTimestampMs }
            ) ?: members.first()
            return RouteSuggestion(
                start = RoutePoint(meanLatitude, meanLongitude),
                runIds = members.sortedByDescending { it.startTimestampMs }.map { it.runId },
                representativeRunId = representative.runId,
                averageDistanceMeters = averageDistance,
                commonDistanceMeters = commonDistance,
                averageHeadingDegrees = averageHeading,
                headingLabel = compassLabel(averageHeading),
                lastRunTimestampMs = members.maxOf { it.startTimestampMs },
            )
        }
    }
}

/** Bearing from the start towards the first point at least 500 m along the track. */
internal fun RouteRun.headingDegrees(): Double? {
    val valid = points.filter { it.isValid }
    if (valid.size < 2) return null
    val start = valid.first()
    var travelled = 0.0
    var index = 1
    while (index < valid.lastIndex) {
        travelled += valid[index - 1].distanceMetersTo(valid[index])
        if (travelled >= HEADING_SAMPLE_METERS) break
        index++
    }
    val target = valid[index]
    return bearingDegrees(start, target)
}

internal fun bearingDegrees(from: RoutePoint, to: RoutePoint): Double {
    val lat1 = from.latitude * PI / 180.0
    val lat2 = to.latitude * PI / 180.0
    val deltaLon = (to.longitude - from.longitude) * PI / 180.0
    val y = sin(deltaLon) * cos(lat2)
    val x = cos(lat1) * sin(lat2) - sin(lat1) * cos(lat2) * cos(deltaLon)
    val degrees = atan2(y, x) * 180.0 / PI
    return (degrees + 360.0) % 360.0
}

internal fun circularMeanDegrees(degrees: List<Double>): Double {
    if (degrees.isEmpty()) return 0.0
    val sinSum = degrees.sumOf { sin(it * PI / 180.0) }
    val cosSum = degrees.sumOf { cos(it * PI / 180.0) }
    if (kotlin.math.abs(sinSum) < 1e-9 && kotlin.math.abs(cosSum) < 1e-9) return 0.0
    val mean = atan2(sinSum, cosSum) * 180.0 / PI
    return (mean + 360.0) % 360.0
}

internal fun compassLabel(degrees: Double): String {
    val directions = listOf("N", "NE", "E", "SE", "S", "SW", "W", "NW")
    val normalized = ((degrees % 360.0) + 360.0) % 360.0
    val index = ((normalized + 22.5) / 45.0).toInt() % 8
    return directions[index]
}
