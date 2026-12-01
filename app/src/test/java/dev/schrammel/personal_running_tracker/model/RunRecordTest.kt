package dev.schrammel.personal_running_tracker.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RunRecordTest {

    @Test
    fun `run record defaults are sensible`() {
        val record = RunRecord(
            startTimestamp = 1_700_000_000_000L,
            endTimestamp = 1_700_000_060_000L,
            elapsedDurationSeconds = 60,
            movingDurationSeconds = 55,
            pausedDurationSeconds = 5,
            distanceMeters = 250.0,
            originalDistanceMeters = 200.0,
            averagePaceSecondsPerMeter = 0.24,
            averageSpeedMetersPerSecond = 4.16,
            elevationGainMeters = 12.0,
            elevationLossMeters = 3.0,
            stepCount = 320,
            trackingProfile = "Balanced",
            trackingAlgorithmVersion = "1.0.0",
            createdAt = 1L,
            modifiedAt = 2L,
        )
        assertEquals(0L, record.id)
        assertEquals(false, record.userAdjusted)
        assertEquals("", record.notes)
        assertEquals(0L, record.runningDurationSeconds)
        assertEquals(0L, record.walkingDurationSeconds)
    }

    @Test
    fun `gps observation defaults id to zero`() {
        val obs = GpsObservation(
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
        assertEquals(0L, obs.id)
    }

    @Test
    fun `time range enum lists all ranges`() {
        val ranges = TimeRange.values().map { it.name }
        assertEquals(
            listOf(
                "LAST_7_DAYS",
                "LAST_30_DAYS",
                "LAST_90_DAYS",
                "LAST_365_DAYS",
                "CUSTOM",
                "CURRENT_WEEK",
                "CURRENT_MONTH",
                "CURRENT_YEAR",
                "PREVIOUS_YEAR",
                "ALL_TIME",
            ),
            ranges,
        )
    }

    @Test
    fun `time range labels are human readable`() {
        assertEquals("Last 7 days", TimeRange.LAST_7_DAYS.label)
        assertEquals("All time", TimeRange.ALL_TIME.label)
        assertEquals("Custom date range", TimeRange.CUSTOM.label)
    }
}