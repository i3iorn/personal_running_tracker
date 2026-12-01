package dev.schrammel.personal_running_tracker.data

import org.junit.Assert.assertEquals
import org.junit.Test

class GpsEntityTest {

    @Test
    fun `toObservation converts all fields`() {
        val entity = GpsEntity(
            runId = 1L,
            timestamp = 1_700_000_000_000L,
            latitude = 47.0,
            longitude = 11.0,
            altitudeMeters = 500.0,
            horizontalAccuracyMeters = 5f,
            verticalAccuracyMeters = 0f,
            speedMetersPerSecond = 3f,
            bearingDegrees = 0f,
            provider = "gps",
            measurementQuality = 1,
        )
        val obs = entity.toObservation()
        assertEquals(1, obs.runId)
        assertEquals(1_700_000_000_000L, obs.timestamp)
        assertEquals(47.0, obs.latitude, 0.001)
        assertEquals(11.0, obs.longitude, 0.001)
        assertEquals(500.0, obs.altitudeMeters, 0.001)
        assertEquals(5f, obs.horizontalAccuracyMeters)
        assertEquals(0f, obs.verticalAccuracyMeters)
        assertEquals(3f, obs.speedMetersPerSecond)
        assertEquals(0f, obs.bearingDegrees)
        assertEquals("gps", obs.provider)
        assertEquals(1, obs.measurementQuality)
    }

}