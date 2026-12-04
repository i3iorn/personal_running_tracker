package dev.schrammel.personal_running_tracker.domain.route

/**
 * A fixed-size, distance-resampled representation of a GPS polyline.
 *
 * Sampling evenly by distance (rather than by raw fix count) keeps two recordings
 * of the same route comparable even when one device logged many more GPS fixes.
 */
data class RouteFingerprint(
    val points: List<RoutePoint>,
    val totalDistanceMeters: Double,
) {
    val start: RoutePoint? get() = points.firstOrNull()
    val end: RoutePoint? get() = points.lastOrNull()

    /** Mean point-to-point distance to [other], optionally comparing against its reversed order. */
    fun averageDistanceMetersTo(other: RouteFingerprint, reversed: Boolean = false): Double? {
        if (points.isEmpty() || points.size != other.points.size) return null
        val target = if (reversed) other.points.asReversed() else other.points
        var sum = 0.0
        for (index in points.indices) {
            sum += points[index].distanceMetersTo(target[index])
        }
        return sum / points.size
    }

    companion object {
        const val DEFAULT_SAMPLE_COUNT = 20

        /**
         * Resample [points] evenly by cumulative distance.
         *
         * Returns null for fewer than two valid points or a zero-length polyline,
         * because such a track cannot be meaningfully fingerprinted.
         */
        fun from(
            points: List<RoutePoint>,
            sampleCount: Int = DEFAULT_SAMPLE_COUNT,
        ): RouteFingerprint? {
            val valid = points.filter { it.isValid }
            if (valid.size < 2 || sampleCount < 2) return null

            val cumulative = DoubleArray(valid.size)
            for (index in 1 until valid.size) {
                cumulative[index] = cumulative[index - 1] + valid[index - 1].distanceMetersTo(valid[index])
            }
            val total = cumulative.last()
            if (!total.isFinite() || total <= 0.0) return null

            val sampled = ArrayList<RoutePoint>(sampleCount)
            sampled += valid.first()
            var segment = 0
            for (sample in 1 until sampleCount - 1) {
                val target = total * sample / (sampleCount - 1)
                while (segment < cumulative.size - 2 && cumulative[segment + 1] < target) segment++
                val segmentStart = cumulative[segment]
                val segmentEnd = cumulative[segment + 1]
                val fraction = if (segmentEnd > segmentStart) {
                    ((target - segmentStart) / (segmentEnd - segmentStart)).coerceIn(0.0, 1.0)
                } else {
                    0.0
                }
                sampled += interpolate(valid[segment], valid[segment + 1], fraction)
            }
            sampled += valid.last()
            return RouteFingerprint(sampled, total)
        }

        private fun interpolate(start: RoutePoint, end: RoutePoint, fraction: Double): RoutePoint =
            RoutePoint(
                latitude = start.latitude + (end.latitude - start.latitude) * fraction,
                longitude = start.longitude + (end.longitude - start.longitude) * fraction,
            )
    }
}
