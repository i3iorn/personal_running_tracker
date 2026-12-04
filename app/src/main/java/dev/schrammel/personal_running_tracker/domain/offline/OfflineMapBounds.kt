package dev.schrammel.personal_running_tracker.domain.offline

import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.PI
import kotlin.math.tan

/** A rectangular geographic area selected for an offline tile download. */
data class OfflineMapBounds(
    val minLatitude: Double,
    val minLongitude: Double,
    val maxLatitude: Double,
    val maxLongitude: Double,
) {
    val isValid: Boolean
        get() = minLatitude in -85.05112878..85.05112878 &&
            maxLatitude in -85.05112878..85.05112878 &&
            minLongitude in -180.0..180.0 &&
            maxLongitude in -180.0..180.0 &&
            maxLatitude > minLatitude &&
            maxLongitude > minLongitude

    val centerLatitude: Double get() = (minLatitude + maxLatitude) / 2.0
    val centerLongitude: Double get() = (minLongitude + maxLongitude) / 2.0

    /**
     * Rough number of slippy-map tiles covered between [minZoom] and [maxZoom].
     * Used to warn before a download that would consume a lot of storage.
     */
    fun estimatedTileCount(minZoom: Int, maxZoom: Int): Long {
        if (!isValid) return 0L
        val low = min(minZoom, maxZoom).coerceIn(0, 20)
        val high = max(minZoom, maxZoom).coerceIn(0, 20)
        var total = 0L
        for (zoom in low..high) {
            val n = 1L shl zoom
            val xMin = longitudeToTileX(minLongitude, n)
            val xMax = longitudeToTileX(maxLongitude, n)
            val yMin = latitudeToTileY(maxLatitude, n)
            val yMax = latitudeToTileY(minLatitude, n)
            val width = abs(xMax - xMin) + 1
            val height = abs(yMax - yMin) + 1
            total = saturatingAdd(total, saturatingMultiply(width, height))
        }
        return total
    }

    companion object {
        fun fromCorners(lat1: Double, lon1: Double, lat2: Double, lon2: Double): OfflineMapBounds =
            OfflineMapBounds(
                minLatitude = min(lat1, lat2),
                minLongitude = min(lon1, lon2),
                maxLatitude = max(lat1, lat2),
                maxLongitude = max(lon1, lon2),
            )

        private fun longitudeToTileX(longitude: Double, n: Long): Long {
            val normalized = (longitude + 180.0) / 360.0
            return (normalized * n).toLong().coerceIn(0L, n - 1L)
        }

        private fun latitudeToTileY(latitude: Double, n: Long): Long {
            val clamped = latitude.coerceIn(-85.05112878, 85.05112878)
            val radians = clamped * PI / 180.0
            val mercator = ln(tan(radians) + 1.0 / cos(radians))
            val normalized = (1.0 - mercator / PI) / 2.0
            return (normalized * n).toLong().coerceIn(0L, n - 1L)
        }

        private fun saturatingMultiply(a: Long, b: Long): Long =
            if (a == 0L || b == 0L) 0L else if (a > Long.MAX_VALUE / b) Long.MAX_VALUE else a * b

        private fun saturatingAdd(a: Long, b: Long): Long =
            if (a > Long.MAX_VALUE - b) Long.MAX_VALUE else a + b
    }
}
