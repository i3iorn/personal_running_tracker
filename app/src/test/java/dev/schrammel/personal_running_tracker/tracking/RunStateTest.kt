package dev.schrammel.personal_running_tracker.tracking

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import android.location.Criteria
import android.location.Location

@RunWith(RobolectricTestRunner::class)
class RunStateTest {

    @Test
    fun `run state defaults are zero and null`() {
        val state = RunState()
        assertEquals(0L, state.elapsedMs)
        assertEquals(0L, state.movingMs)
        assertEquals(0.0, state.distanceMeters, 0.001)
        assertEquals(0.0, state.currentSpeedMps, 0.001)
        assertEquals(0.0, state.currentPaceSpm, 0.001)
        assertEquals("Balanced", state.trackingProfile)
        assertEquals("1.0.0", state.algorithmVersion)
        assertFalse(state.isRunning)
        assertFalse(state.isPaused)
        assertNull(state.lastLocation)
        assertEquals(0L, state.lastFixTimeMs)
        assertEquals(0.0, state.lastDistanceMeters, 0.001)
    }

    @Test
    fun `run state can be constructed with all fields`() {
        val loc = Location("test").apply { latitude = 47.0; longitude = 11.0 }
        val state = RunState(
            startTimeMs = 1_700_000_000_000L,
            elapsedMs = 3600_000L,
            movingMs = 3000_000L,
            distanceMeters = 5000.0,
            currentSpeedMps = 3.0,
            currentPaceSpm = 0.33,
            trackingProfile = "High Accuracy",
            algorithmVersion = "2.0.0",
            isRunning = true,
            isPaused = false,
            lastLocation = loc,
            lastFixTimeMs = 1_700_000_001_000L,
            lastDistanceMeters = 100.0,
        )
        assertEquals(1_700_000_000_000L, state.startTimeMs)
        assertEquals(3600_000L, state.elapsedMs)
        assertEquals(3000_000L, state.movingMs)
        assertEquals(5000.0, state.distanceMeters, 0.001)
        assertEquals(3.0, state.currentSpeedMps, 0.01)
        assertEquals(0.33, state.currentPaceSpm, 0.01)
        assertEquals("High Accuracy", state.trackingProfile)
        assertEquals("2.0.0", state.algorithmVersion)
        assertTrue(state.isRunning)
        assertFalse(state.isPaused)
        assertEquals(47.0, state.lastLocation!!.latitude, 0.001)
        assertEquals(1_700_000_001_000L, state.lastFixTimeMs)
        assertEquals(100.0, state.lastDistanceMeters, 0.001)
    }

    @Test
    fun `run state copy preserves unchanged fields`() {
        val state = RunState()
        val updated = state.copy(isRunning = true, elapsedMs = 1000L)
        assertTrue(updated.isRunning)
        assertEquals(1000L, updated.elapsedMs)
        assertEquals(state.distanceMeters, updated.distanceMeters, 0.001)
        assertEquals(state.trackingProfile, updated.trackingProfile)
    }

    @Test
    fun `criteria accuracy stays within Android 35 valid range`() {
        val criteria = android.location.Criteria()
        val acc = criteria.accuracy
        assertTrue("Criteria accuracy must be in range [0,2] on Android 35+, was $acc", acc in 0..2)
    }
}