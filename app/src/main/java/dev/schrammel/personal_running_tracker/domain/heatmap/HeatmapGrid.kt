package dev.schrammel.personal_running_tracker.domain.heatmap

import dev.schrammel.personal_running_tracker.domain.route.RoutePoint
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.floor

/** One populated grid cell. Intensity is normalised to [0, 1]. */
data class HeatmapCell(
    val latitude: Double,
    val longitude: Double,
    val count: Int,
    val intensity: Float,
)

/** Aggregated GPS density on a local metric grid. */
data class HeatmapGrid(
    val cells: List<HeatmapCell>,
    val maxCount: Int,
    val cellSizeMeters: Double,
    val pointCount: Int,
) {
    val isEmpty: Boolean get() = cells.isEmpty()

    companion object {
        val EMPTY = HeatmapGrid(emptyList(), 0, 0.0, 0)
    }
}

/**
 * Bins GPS points into square-ish latitude/longitude cells sized in metres and
 * normalises each cell's visit count by the busiest cell. Pure JVM code so the
 * heatmap math is unit-testable without Android.
 */
object HeatmapGridBuilder {

    private const val METERS_PER_DEGREE = 111_320.0
    private const val MAX_CELLS_DEFAULT = 5_000

    fun build(
        points: List<RoutePoint>,
        cellSizeMeters: Double,
        maxCells: Int = MAX_CELLS_DEFAULT,
    ): HeatmapGrid {
        if (points.isEmpty() || cellSizeMeters <= 0.0 || maxCells <= 0) return HeatmapGrid.EMPTY
        val size = cellSizeMeters.coerceAtLeast(1.0)
        val latStep = size / METERS_PER_DEGREE

        data class Key(val latIndex: Long, val lonIndex: Long)

        val counts = HashMap<Key, Int>()
        var validPoints = 0
        for (point in points) {
            if (!point.isValid) continue
            validPoints++
            val latIndex = floor(point.latitude / latStep).toLong()
            val centerLatitude = (latIndex + 0.5) * latStep
            val cosLatitude = cos(centerLatitude * PI / 180.0).coerceAtLeast(0.01)
            val lonStep = size / (METERS_PER_DEGREE * cosLatitude)
            val lonIndex = floor(point.longitude / lonStep).toLong()
            val key = Key(latIndex, lonIndex)
            counts[key] = (counts[key] ?: 0) + 1
        }
        if (counts.isEmpty()) return HeatmapGrid.EMPTY

        val maxCount = counts.values.maxOrNull() ?: 0
        var cells = counts.map { (key, count) ->
            val centerLatitude = (key.latIndex + 0.5) * latStep
            val cosLatitude = cos(centerLatitude * PI / 180.0).coerceAtLeast(0.01)
            val lonStep = size / (METERS_PER_DEGREE * cosLatitude)
            val centerLongitude = (key.lonIndex + 0.5) * lonStep
            HeatmapCell(
                latitude = centerLatitude,
                longitude = centerLongitude,
                count = count,
                intensity = (count.toDouble() / maxCount.toDouble()).toFloat().coerceIn(0f, 1f),
            )
        }
        if (cells.size > maxCells) {
            cells = cells.sortedWith(
                compareByDescending<HeatmapCell> { it.count }
                    .thenBy { it.latitude }
                    .thenBy { it.longitude }
            ).take(maxCells)
        }
        return HeatmapGrid(
            cells = cells,
            maxCount = maxCount,
            cellSizeMeters = size,
            pointCount = validPoints,
        )
    }
}
