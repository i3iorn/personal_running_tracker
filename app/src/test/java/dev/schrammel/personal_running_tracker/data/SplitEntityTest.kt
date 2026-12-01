package dev.schrammel.personal_running_tracker.data

import org.junit.Assert.assertEquals
import org.junit.Test

class SplitEntityTest {

    @Test
    fun `entity preserves all fields`() {
        val entity = SplitEntity(
            id = 0,
            runId = 1L,
            splitNumber = 1,
            distanceMeters = 1000.0,
            durationSeconds = 60,
            averagePaceSecondsPerMeter = 60.0,
            averageSpeedMetersPerSecond = 16.67,
            elevationChangeMeters = 50.0,
        )
        assertEquals(0, entity.id)
        assertEquals(1L, entity.runId)
        assertEquals(1, entity.splitNumber)
        assertEquals(1000.0, entity.distanceMeters, 0.001)
        assertEquals(60L, entity.durationSeconds)
        assertEquals(60.0, entity.averagePaceSecondsPerMeter, 0.001)
        assertEquals(16.67, entity.averageSpeedMetersPerSecond, 0.001)
        assertEquals(50.0, entity.elevationChangeMeters, 0.001)
    }

    @Test
    fun `copy constructor preserves unchanged fields`() {
        val entity = SplitEntity(
            id = 0,
            runId = 1L,
            splitNumber = 1,
            distanceMeters = 1000.0,
            durationSeconds = 60,
            averagePaceSecondsPerMeter = 60.0,
            averageSpeedMetersPerSecond = 16.67,
            elevationChangeMeters = 50.0,
        )
        val copied = entity.copy(splitNumber = 5, distanceMeters = 3000.0)
        assertEquals(5, copied.splitNumber)
        assertEquals(3000.0, copied.distanceMeters, 0.001)
        assertEquals(entity.runId, copied.runId)
    }
}