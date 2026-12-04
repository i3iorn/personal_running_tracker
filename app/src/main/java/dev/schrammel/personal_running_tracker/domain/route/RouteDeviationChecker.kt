package dev.schrammel.personal_running_tracker.domain.route

import kotlin.math.cos
import kotlin.math.min

/**
 * Pure off-route check against a saved route polyline.
 *
 * A local equirectangular projection is used for point-to-segment distance; it is
 * accurate at the scale of a single run (kilometres, not degrees of latitude).
 */
class RouteDeviationChecker(routePoints: List<RoutePoint>) {
    private val points: List<RoutePoint> = routePoints.filter { it.isValid }

    val isEmpty: Boolean get() = points.isEmpty()

    /** Length of the route polyline in metres. */
    val routeLengthMeters: Double
        get() {
            if (points.size < 2) return 0.0
            var total = 0.0
            for (index in 1 until points.size) {
                total += points[index - 1].distanceMetersTo(points[index])
            }
            return total
        }

    /** Shortest distance from [point] to any segment of the route. */
    fun distanceToRouteMeters(point: RoutePoint): Double {
        if (!point.isValid) return Double.POSITIVE_INFINITY
        if (points.isEmpty()) return Double.POSITIVE_INFINITY
        if (points.size == 1) return point.distanceMetersTo(points[0])

        val referenceLatitude = point.latitude
        val metersPerDegreeLongitude =
            111_195.0 * cos(Math.toRadians(referenceLatitude)).coerceAtLeast(1e-6)
        fun x(p: RoutePoint): Double = p.longitude * metersPerDegreeLongitude
        fun y(p: RoutePoint): Double = p.latitude * 111_195.0

        val px = x(point)
        val py = y(point)
        var best = Double.POSITIVE_INFINITY
        for (index in 0 until points.size - 1) {
            val ax = x(points[index])
            val ay = y(points[index])
            val bx = x(points[index + 1])
            val by = y(points[index + 1])
            best = min(best, pointToSegmentDistance(px, py, ax, ay, bx, by))
        }
        return best
    }

    fun isOffRoute(point: RoutePoint, thresholdMeters: Double): Boolean {
        if (points.isEmpty()) return false
        return distanceToRouteMeters(point) > thresholdMeters.coerceAtLeast(0.0)
    }

    private fun pointToSegmentDistance(
        px: Double,
        py: Double,
        ax: Double,
        ay: Double,
        bx: Double,
        by: Double,
    ): Double {
        val dx = bx - ax
        val dy = by - ay
        val lengthSquared = dx * dx + dy * dy
        if (lengthSquared <= 1e-12) return hypot(px - ax, py - ay)
        val t = (((px - ax) * dx + (py - ay) * dy) / lengthSquared).coerceIn(0.0, 1.0)
        val closestX = ax + t * dx
        val closestY = ay + t * dy
        return hypot(px - closestX, py - closestY)
    }

    private fun hypot(dx: Double, dy: Double): Double = kotlin.math.sqrt(dx * dx + dy * dy)
}
