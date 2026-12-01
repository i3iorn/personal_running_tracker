package dev.schrammel.personal_running_tracker.data

import org.junit.Assert.assertEquals
import org.junit.Test

class RunStateEntityTest {

    @Test
    fun `entity preserves all fields`() {
        val state = RunStateEntity(
            id = 1,
            runId = 42L,
            isRunning = true,
            isPaused = false,
            accumElapsedMs = 1000L,
            accumMovingMs = 800L,
            segmentStartMs = 500L,
            distanceMeters = 100.0,
            stepCount = 100L,
            trackingProfile = "Balanced",
            batteryStartPct = 88,
        )
        assertEquals(1, state.id)
        assertEquals(42L, state.runId)
        assertEquals(true, state.isRunning)
        assertEquals(false, state.isPaused)
        assertEquals(1000L, state.accumElapsedMs)
        assertEquals(800L, state.accumMovingMs)
        assertEquals(500L, state.segmentStartMs)
        assertEquals(100.0, state.distanceMeters, 0.001)
        assertEquals(100L, state.stepCount)
        assertEquals("Balanced", state.trackingProfile)
        assertEquals(88, state.batteryStartPct)
    }

    @Test
    fun `batteryStartPct defaults to null`() {
        val state = RunStateEntity(
            runId = 42L,
            isRunning = false,
            isPaused = false,
            accumElapsedMs = 0L,
            accumMovingMs = 0L,
            segmentStartMs = 0L,
            distanceMeters = 0.0,
            stepCount = 0L,
            trackingProfile = "Balanced",
            batteryStartPct = null,
        )
        assertEquals(null, state.batteryStartPct)
    }

    @Test
    fun `id defaults to 1`() {
        val state = RunStateEntity(
            runId = 1L,
            isRunning = true,
            isPaused = true,
            accumElapsedMs = 0L,
            accumMovingMs = 0L,
            segmentStartMs = 0L,
            distanceMeters = 0.0,
            stepCount = 0L,
            trackingProfile = "Saver",
            batteryStartPct = null,
        )
        assertEquals(1, state.id)
    }
}