package dev.schrammel.personal_running_tracker.domain.gps

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PostRunDistanceTest {

    @Test
    fun `smoothing that reduces distance is used with smoothed track for splits`() {
        val c = PostRunDistance.chooseOutdoor(
            runtimeDistanceMeters = 9_013.0,
            rawGpsChordMeters = 9_800.0,
            smoothedDistanceMeters = 9_400.0,
            smoothingApplied = true,
        )
        assertEquals(9_400.0, c.finalDistanceMeters, 1e-9)
        assertTrue(c.useSmoothedTrack)
    }

    @Test
    fun `smoothing that increases distance falls back to raw track for both distance and splits`() {
        val c = PostRunDistance.chooseOutdoor(
            runtimeDistanceMeters = 9_013.0,
            rawGpsChordMeters = 10_736.0,
            smoothedDistanceMeters = 11_200.0,
            smoothingApplied = true,
        )
        assertFalse(c.useSmoothedTrack)
        assertEquals(10_736.0, c.finalDistanceMeters, 1e-9)
    }

    @Test
    fun `no-op smoothing is self-consistent between distance and splits`() {
        // When smoothing is a no-op on sparse tracks, final distance and splits still
        // both come from the same (raw-equivalent) track rather than runtime distance.
        val c = PostRunDistance.chooseOutdoor(
            runtimeDistanceMeters = 9_013.0,
            rawGpsChordMeters = 10_736.0,
            smoothedDistanceMeters = 10_736.0,
            smoothingApplied = true,
        )
        assertTrue(c.useSmoothedTrack)
        assertEquals(10_736.0, c.finalDistanceMeters, 1e-9)
    }

    @Test
    fun `smoothing disabled uses runtime distance`() {
        val c = PostRunDistance.chooseOutdoor(
            runtimeDistanceMeters = 9_443.0,
            rawGpsChordMeters = 9_402.0,
            smoothedDistanceMeters = 0.0,
            smoothingApplied = false,
        )
        assertFalse(c.useSmoothedTrack)
        assertEquals(9_443.0, c.finalDistanceMeters, 1e-9)
    }

    @Test
    fun `zero or invalid smoothed distance falls back to raw chord`() {
        val c = PostRunDistance.chooseOutdoor(
            runtimeDistanceMeters = 8_000.0,
            rawGpsChordMeters = 8_100.0,
            smoothedDistanceMeters = 0.0,
            smoothingApplied = true,
        )
        assertEquals(8_100.0, c.finalDistanceMeters, 1e-9)
        assertFalse(c.useSmoothedTrack)
    }
}
