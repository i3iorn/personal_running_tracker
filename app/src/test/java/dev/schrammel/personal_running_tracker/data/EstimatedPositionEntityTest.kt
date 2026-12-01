package dev.schrammel.personal_running_tracker.data

import org.junit.Assert.assertEquals
import org.junit.Test

class EstimatedPositionEntityTest {

    @Test
    fun `estimated position preserves all fields`() {
        val entity = EstimatedPositionEntity(
            id = 1L,
            runId = 1L,
            timestampMs = 1_700_000_000_000L,
            latitude = 47.0,
            longitude = 11.0,
            estimatedSpeedMps = 3.33,
            estimatedHeadingDegrees = 45.0,
            estimatedDistanceMeters = 200.0,
            positionConfidence = 0.95,
            source = "GPS",
            uncertaintyMeters = 10.0,
        )

        assertEquals(1L, entity.id)
        assertEquals(1L, entity.runId)
        assertEquals(1_700_000_000_000L, entity.timestampMs)
        assertEquals(47.0, entity.latitude, 0.001)
        assertEquals(11.0, entity.longitude, 0.001)
        assertEquals(3.33, entity.estimatedSpeedMps, 0.001)
        assertEquals(45.0, entity.estimatedHeadingDegrees, 0.001)
        assertEquals(200.0, entity.estimatedDistanceMeters, 0.001)
        assertEquals(0.95, entity.positionConfidence, 0.001)
        assertEquals("GPS", entity.source)
        assertEquals(10.0, entity.uncertaintyMeters, 0.001)
    }
}