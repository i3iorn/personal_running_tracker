package dev.schrammel.personal_running_tracker.domain.heatmap

import dev.schrammel.personal_running_tracker.domain.route.RoutePoint
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class HeatmapGridTest {

    @Test
    fun `empty input yields empty grid`() {
        val grid = HeatmapGridBuilder.build(emptyList(), 100.0)
        assertTrue(grid.isEmpty)
        assertEquals(0, grid.pointCount)
    }

    @Test
    fun `non positive cell size yields empty grid`() {
        val grid = HeatmapGridBuilder.build(listOf(RoutePoint(52.0, 13.0)), 0.0)
        assertTrue(grid.isEmpty)
    }

    @Test
    fun `nearby points share a cell`() {
        val grid = HeatmapGridBuilder.build(
            listOf(RoutePoint(52.0, 13.0), RoutePoint(52.0, 13.0001)),
            cellSizeMeters = 100.0,
        )
        assertEquals(1, grid.cells.size)
        assertEquals(2, grid.cells[0].count)
        assertEquals(1f, grid.cells[0].intensity, 1e-6f)
    }

    @Test
    fun `far apart points land in separate cells`() {
        val grid = HeatmapGridBuilder.build(
            listOf(RoutePoint(52.0, 13.0), RoutePoint(52.02, 13.02)),
            cellSizeMeters = 100.0,
        )
        assertEquals(2, grid.cells.size)
        assertTrue(grid.cells.all { it.count == 1 && it.intensity == 1f })
    }

    @Test
    fun `intensity is normalised by the busiest cell`() {
        val points = listOf(
            RoutePoint(52.0, 13.0),
            RoutePoint(52.0, 13.0001),
            RoutePoint(52.0, 13.0002),
            RoutePoint(52.02, 13.02),
        )
        val grid = HeatmapGridBuilder.build(points, cellSizeMeters = 100.0)
        assertEquals(2, grid.cells.size)
        assertEquals(3, grid.maxCount)
        val busiest = grid.cells.first { it.count == 3 }
        val quiet = grid.cells.first { it.count == 1 }
        assertEquals(1f, busiest.intensity, 1e-6f)
        assertEquals(1f / 3f, quiet.intensity, 1e-6f)
        assertTrue(grid.cells.all { it.intensity in 0f..1f })
    }

    @Test
    fun `invalid points are ignored`() {
        val grid = HeatmapGridBuilder.build(
            listOf(
                RoutePoint(52.0, 13.0),
                RoutePoint(Double.NaN, 13.0),
                RoutePoint(200.0, 13.0),
            ),
            cellSizeMeters = 100.0,
        )
        assertEquals(1, grid.pointCount)
        assertEquals(1, grid.cells.size)
    }

    @Test
    fun `cell limit keeps the busiest cells`() {
        val points = listOf(
            RoutePoint(52.0, 13.0),
            RoutePoint(52.0, 13.0001),
            RoutePoint(52.0, 13.0002),
            RoutePoint(52.02, 13.02),
            RoutePoint(52.02, 13.0201),
            RoutePoint(52.04, 13.04),
        )
        val grid = HeatmapGridBuilder.build(points, cellSizeMeters = 100.0, maxCells = 2)
        assertEquals(2, grid.cells.size)
        assertEquals(3, grid.cells[0].count)
        assertEquals(2, grid.cells[1].count)
        assertEquals(3, grid.maxCount)
    }

    @Test
    fun `cell centre is close to the source point`() {
        val point = RoutePoint(52.0, 13.0)
        val grid = HeatmapGridBuilder.build(listOf(point), cellSizeMeters = 100.0)
        val cell = grid.cells.single()
        assertTrue(cell.latitude in 51.999..52.001)
        assertTrue(cell.longitude in 12.999..13.001)
    }
}
