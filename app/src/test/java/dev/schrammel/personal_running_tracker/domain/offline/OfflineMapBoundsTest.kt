package dev.schrammel.personal_running_tracker.domain.offline

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OfflineMapBoundsTest {

    @Test
    fun `fromCorners normalizes reversed coordinates`() {
        val bounds = OfflineMapBounds.fromCorners(52.6, 13.5, 52.4, 13.3)
        assertEquals(52.4, bounds.minLatitude, 1e-9)
        assertEquals(13.3, bounds.minLongitude, 1e-9)
        assertEquals(52.6, bounds.maxLatitude, 1e-9)
        assertEquals(13.5, bounds.maxLongitude, 1e-9)
        assertTrue(bounds.isValid)
    }

    @Test
    fun `center is the midpoint of the box`() {
        val bounds = OfflineMapBounds(10.0, 20.0, 20.0, 40.0)
        assertEquals(15.0, bounds.centerLatitude, 1e-9)
        assertEquals(30.0, bounds.centerLongitude, 1e-9)
    }

    @Test
    fun `degenerate and out of range boxes are invalid`() {
        assertFalse(OfflineMapBounds(10.0, 20.0, 10.0, 40.0).isValid)
        assertFalse(OfflineMapBounds(10.0, 20.0, 20.0, 20.0).isValid)
        assertFalse(OfflineMapBounds(-95.0, 20.0, 20.0, 40.0).isValid)
        assertFalse(OfflineMapBounds(10.0, -200.0, 20.0, 40.0).isValid)
        assertFalse(OfflineMapBounds(20.0, 40.0, 10.0, 20.0).isValid)
    }

    @Test
    fun `whole world at zoom zero is a single tile`() {
        val world = OfflineMapBounds(-85.0, -180.0, 85.0, 180.0)
        assertEquals(1L, world.estimatedTileCount(0, 0))
    }

    @Test
    fun `tile count grows with zoom`() {
        val berlin = OfflineMapBounds.fromCorners(52.55, 13.45, 52.48, 13.35)
        val low = berlin.estimatedTileCount(8, 8)
        val mid = berlin.estimatedTileCount(10, 10)
        val high = berlin.estimatedTileCount(12, 12)
        assertTrue(low > 0)
        assertTrue(mid >= low)
        assertTrue(high >= mid)
    }

    @Test
    fun `zoom range includes every level`() {
        val berlin = OfflineMapBounds.fromCorners(52.55, 13.45, 52.48, 13.35)
        val single = berlin.estimatedTileCount(9, 9)
        val range = berlin.estimatedTileCount(8, 9)
        assertTrue(range > single)
    }

    @Test
    fun `invalid bounds produce zero tiles`() {
        val invalid = OfflineMapBounds(10.0, 20.0, 10.0, 20.0)
        assertEquals(0L, invalid.estimatedTileCount(0, 10))
    }

    @Test
    fun `zoom values are clamped to the supported range`() {
        val berlin = OfflineMapBounds.fromCorners(52.55, 13.45, 52.48, 13.35)
        assertEquals(
            berlin.estimatedTileCount(20, 20),
            berlin.estimatedTileCount(25, 30),
        )
    }
}
