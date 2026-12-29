package dev.schrammel.personal_running_tracker.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import dev.schrammel.personal_running_tracker.model.GpsObservation
import dev.schrammel.personal_running_tracker.data.GpxImporter
import java.io.StringReader
import java.time.Instant

class GpxImporterTest {

    private val gpxContent = """
            <gpx version="1.1" creator="Personal Running Tracker" name="Run">
              <metadata><name>Imported Run</name></metadata>
              <trk>
                <name>Imported Run</name>
                <trkseg>
                  <trkpt lat="40.7128" lon="-74.0060" elevation="10" time="2026-11-26T08:00:00"/>
                  <trkpt lat="40.7130" lon="-74.0065" elevation="12" time="2026-11-26T08:05:00"/>
                  <trkpt lat="40.7140" lon="-74.0070" elevation="15" time="2026-11-26T08:10:00"/>
                </trkseg>
              </trk>
            </gpx>
          """;

    @Test
    fun `invalid timestamps fall back to import time instead of epoch`() {
        val before = System.currentTimeMillis()
        val result = GpxImporter().importGpx(
            """
            <gpx version="1.1" xmlns="http://www.topografix.com/GPX/1/1">
              <trk><trkseg>
                <trkpt lat="40.7128" lon="-74.0060"><ele>10</ele><time>not-a-time</time></trkpt>
              </trkseg></trk>
            </gpx>
            """.trimIndent(),
        )
        val after = System.currentTimeMillis()
        val observation = result.gpsObservations.single()

        assertTrue(observation.timestamp in before..after)
        assertEquals(observation.timestamp, result.run.startTimestamp)
        assertEquals(observation.timestamp, result.run.endTimestamp)
    }

    @Test
    fun `import reads standard child elevation`() {
        val result = GpxImporter().importGpx(
            """
            <gpx version="1.1" xmlns="http://www.topografix.com/GPX/1/1">
              <trk><trkseg>
                <trkpt lat="40.7128" lon="-74.0060"><ele>42.5</ele><time>2026-11-26T08:00:00Z</time></trkpt>
              </trkseg></trk>
            </gpx>
            """.trimIndent(),
        )

        assertEquals(42.5, result.gpsObservations.single().altitudeMeters, 0.001)
    }

    @Test
    fun `import computes pace in seconds per meter`() {
        val result = GpxImporter().importGpx(
            """
            <gpx version="1.1" xmlns="http://www.topografix.com/GPX/1/1">
              <trk><trkseg>
                <trkpt lat="40.7128" lon="-74.0060"><ele>10</ele><time>2026-11-26T08:00:00Z</time></trkpt>
                <trkpt lat="40.7130" lon="-74.0065"><ele>12</ele><time>2026-11-26T08:01:00Z</time></trkpt>
              </trkseg></trk>
            </gpx>
            """.trimIndent(),
        )

        assertTrue(result.run.distanceMeters > 0.0)
        assertEquals(60.0, result.run.elapsedDurationSeconds.toDouble(), 0.001)
        assertEquals(
            result.run.elapsedDurationSeconds.toDouble() / result.run.distanceMeters,
            result.run.averagePaceSecondsPerMeter,
            0.000001,
        )
    }

    @Test
    fun `imports simple trkpt points into run`() {
        val result = GpxImporter().importGpx(gpxContent)
        assertTrue(result.run.id > 0)
        assertEquals(3, result.gpsObservations.size)
        assertNotNull(result.gpsObservations[0].latitude)
        assertNotNull(result.gpsObservations[0].longitude)
    }

    @Test
    fun `smoothed import shortens a track containing a GPS outlier`() {
        // Five fixes 10 s apart on a straight line, with one obvious outlier in the middle.
        val gpx = """
            <gpx version="1.1" xmlns="http://www.topografix.com/GPX/1/1">
              <trk><trkseg>
                <trkpt lat="40.7128" lon="-74.0060"><ele>10</ele><time>2026-11-26T08:00:00Z</time></trkpt>
                <trkpt lat="40.7129" lon="-74.0062"><ele>10</ele><time>2026-11-26T08:00:10Z</time></trkpt>
                <trkpt lat="40.7140" lon="-74.0060"><ele>10</ele><time>2026-11-26T08:00:20Z</time></trkpt>
                <trkpt lat="40.7131" lon="-74.0066"><ele>10</ele><time>2026-11-26T08:00:30Z</time></trkpt>
                <trkpt lat="40.7132" lon="-74.0068"><ele>10</ele><time>2026-11-26T08:00:40Z</time></trkpt>
              </trkseg></trk>
            </gpx>
        """.trimIndent()

        val rawResult = GpxImporter().importGpx(gpx, runId = 200L)
        val smoothedResult = GpxImporter().importGpx(
            gpx,
            runId = 201L,
            smoothTrack = true,
            smoothingWindowMs = 30_000L,
            smoothingStddevMs = 10_000L,
        )

        assertTrue(rawResult.run.distanceMeters > 0.0)
        assertTrue(smoothedResult.run.distanceMeters > 0.0)
        // Smoothing pulls the outlier back onto the line, so distance shrinks.
        assertTrue(
            "smoothed ${smoothedResult.run.distanceMeters} should be < raw ${rawResult.run.distanceMeters}",
            smoothedResult.run.distanceMeters < rawResult.run.distanceMeters,
        )
        // Raw GPS observations are never rewritten by import smoothing.
        assertEquals(rawResult.gpsObservations.map { it.latitude }, smoothedResult.gpsObservations.map { it.latitude })
        assertEquals(rawResult.gpsObservations.map { it.longitude }, smoothedResult.gpsObservations.map { it.longitude })
    }
}