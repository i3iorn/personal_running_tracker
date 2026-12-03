package dev.schrammel.personal_running_tracker.data

import dev.schrammel.personal_running_tracker.model.RunRecord
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class JsonExporterTest {
    @Test
    fun `export is versioned and includes runs and private route coordinates`() {
        val run = RunRecord(
            id = 42,
            startTimestamp = 1_000,
            endTimestamp = 2_000,
            elapsedDurationSeconds = 1,
            movingDurationSeconds = 1,
            pausedDurationSeconds = 0,
            distanceMeters = 1.0,
            originalDistanceMeters = 1.0,
            averagePaceSecondsPerMeter = 1.0,
            averageSpeedMetersPerSecond = 1.0,
            elevationGainMeters = 0.0,
            elevationLossMeters = 0.0,
            stepCount = 0,
            trackingProfile = "balanced",
            trackingAlgorithmVersion = "test",
            notes = "morning, quiet",
            createdAt = 1_000,
            modifiedAt = 2_000,
        )
        val fix = GpsEntity(
            runId = run.id, timestamp = 1_500, latitude = 59.3, longitude = 18.0,
            altitudeMeters = 20.0, horizontalAccuracyMeters = 4f, verticalAccuracyMeters = 5f,
            speedMetersPerSecond = 2f, bearingDegrees = 90f, provider = "gps", measurementQuality = 1,
        )
        val encoded = JsonExporter().export(listOf(run), mapOf(run.id to listOf(fix)), emptyList(), emptyList(), emptyList())
        val root = JSONObject(encoded)
        assertEquals("personal-running-tracker-export", root.getString("format"))
        assertEquals(1, root.getInt("formatVersion"))
        assertEquals("morning, quiet", root.getJSONArray("runs").getJSONObject(0).getString("notes"))
        assertEquals(59.3, root.getJSONArray("runs").getJSONObject(0)
            .getJSONArray("gps").getJSONObject(0).getDouble("latitude"), 0.0001)
        assertTrue(root.has("diagnostics"))
    }
}
