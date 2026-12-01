package dev.schrammel.personal_running_tracker.data

import org.junit.Assert.assertEquals
import org.junit.Test

class RunDiagnosticTest {

    @Test
    fun `diagnostic preserves all fields`() {
        val diagnostic = RunDiagnostic(
            runId = 1L,
            batteryStartPercent = 88,
            batteryEndPercent = 81,
            batteryConsumedPercent = 7,
            batteryDurationMs = 3600_000L,
            gpsFixCount = 10,
            sensorFixCount = 2,
            fusedVsGpsDeltaMeters = 0.5,
            maxAccuracyMeters = 5.0f,
            accuracyRating = 5,
        )
        assertEquals(1L, diagnostic.runId)
        assertEquals(88, diagnostic.batteryStartPercent)
        assertEquals(81, diagnostic.batteryEndPercent)
        assertEquals(7, diagnostic.batteryConsumedPercent)
        assertEquals(3600_000L, diagnostic.batteryDurationMs)
        assertEquals(10, diagnostic.gpsFixCount)
        assertEquals(2, diagnostic.sensorFixCount)
        assertEquals(0.5, diagnostic.fusedVsGpsDeltaMeters, 0.001)
        assertEquals(5.0f, diagnostic.maxAccuracyMeters)
        assertEquals(5, diagnostic.accuracyRating)
    }

    @Test
    fun `diagnostic allows null battery values`() {
        val diagnostic = RunDiagnostic(
            runId = 1L,
            batteryStartPercent = null,
            batteryEndPercent = null,
            batteryConsumedPercent = null,
            batteryDurationMs = 0L,
            gpsFixCount = 0,
            sensorFixCount = 0,
            fusedVsGpsDeltaMeters = 0.0,
            maxAccuracyMeters = null,
            accuracyRating = null,
        )
        assertEquals(null, diagnostic.batteryStartPercent)
        assertEquals(null, diagnostic.batteryEndPercent)
        assertEquals(null, diagnostic.batteryConsumedPercent)
        assertEquals(null, diagnostic.maxAccuracyMeters)
        assertEquals(null, diagnostic.accuracyRating)
    }
}