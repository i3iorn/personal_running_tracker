package dev.schrammel.personal_running_tracker.domain.gps

import dev.schrammel.personal_running_tracker.data.GpsEntity
import org.junit.Assert.*
import org.junit.Test

class GpxSmootherTest {

    private fun fix(lat: Double, lng: Double, ts: Long) = GpsEntity(
        id = 0L, runId = 1L, timestamp = ts, latitude = lat, longitude = lng,
        altitudeMeters = 0.0, horizontalAccuracyMeters = 10f, verticalAccuracyMeters = 0f,
        speedMetersPerSecond = 0f, bearingDegrees = 0f, provider = "test", measurementQuality = 1,
    )

    @Test
    fun `empty track returns empty list`() {
        val smoothed = GpxSmoother.smooth(emptyList())
        assertTrue(smoothed.isEmpty())
    }

    @Test
    fun `single point returns same point`() {
        val raw = listOf(fix(52.5200, 13.4050, 0L))
        val smoothed = GpxSmoother.smooth(raw)
        assertEquals(1, smoothed.size)
        assertEquals(raw[0].latitude, smoothed[0].latitude, 0.0)
        assertEquals(raw[0].longitude, smoothed[0].longitude, 0.0)
    }

    @Test
    fun `two points are returned unchanged`() {
        val raw = listOf(
            fix(52.5200, 13.4050, 0L),
            fix(52.5201, 13.4051, 1_000L),
        )
        val smoothed = GpxSmoother.smooth(raw)
        assertEquals(2, smoothed.size)
        assertEquals(raw[0].latitude, smoothed[0].latitude, 1e-4)
        assertEquals(raw[1].latitude, smoothed[1].latitude, 1e-4)
    }

    @Test
    fun `smoothing a noisy track reduces total distance`() {
        // Create a straight line of 100 points (1 m apart) with ±2 m jitter added
        val baseLat = 52.5200
        val baseLng = 13.4050
        val dLatPerMeter = 1.0 / 111_000.0
        val jitter = doubleArrayOf(
            0.5, -0.5, 0.8, -0.8, 1.2, -1.2, 0.6, -0.6, 1.0, -1.0,
            0.4, -0.4, 0.9, -0.9, 1.5, -1.5, 0.3, -0.3, 0.7, -0.7,
            0.5, -0.5, 0.8, -0.8, 1.2, -1.2, 0.6, -0.6, 1.0, -1.0,
            0.4, -0.4, 0.9, -0.9, 1.5, -1.5, 0.3, -0.3, 0.7, -0.7,
            0.5, -0.5, 0.8, -0.8, 1.2, -1.2, 0.6, -0.6, 1.0, -1.0,
            0.4, -0.4, 0.9, -0.9, 1.5, -1.5, 0.3, -0.3, 0.7, -0.7,
            0.5, -0.5, 0.8, -0.8, 1.2, -1.2, 0.6, -0.6, 1.0, -1.0,
            0.4, -0.4, 0.9, -0.9, 1.5, -1.5, 0.3, -0.3, 0.7, -0.7,
            0.5, -0.5, 0.8, -0.8, 1.2, -1.2, 0.6, -0.6, 1.0, -1.0,
            0.4, -0.4, 0.9, -0.9, 1.5, -1.5, 0.3, -0.3, 0.7, -0.7,
        )

        val raw = mutableListOf<GpsEntity>()
        for (i in 0 until 100) {
            val latOffset = (i * dLatPerMeter) + (jitter[i] * dLatPerMeter)
            val lngOffset = if (i % 2 == 0) 0.5 else -0.5
            raw.add(fix(baseLat + latOffset, baseLng + (lngOffset / 111_000.0), i * 1_000L))
        }

        val rawDistance = GpxSmoother.computeDistanceFromRaw(raw)
        val smoothed = GpxSmoother.smooth(raw)
        val smoothedDistance = GpxSmoother.computeDistanceFromSmoothed(smoothed)

        assertTrue("smoothed distance ($smoothedDistance) should be <= raw distance ($rawDistance)",
            smoothedDistance <= rawDistance + 1e-6)
        assertTrue("smoothed distance ($smoothedDistance) should be > 50 meters for a 100 m line",
            smoothedDistance > 50.0)
    }

    @Test
    fun `smoothed timestamps are preserved`() {
        val raw = listOf(
            fix(52.5200, 13.4050, 0L),
            fix(52.5201, 13.4051, 1_000L),
            fix(52.5202, 13.4052, 2_000L),
        )
        val smoothed = GpxSmoother.smooth(raw)
        for (i in raw.indices) {
            assertEquals(raw[i].timestamp, smoothed[i].timestamp)
        }
    }

    @Test
    fun `runId is preserved after smoothing`() {
        val raw = listOf(
            fix(52.5200, 13.4050, 0L),
            fix(52.5201, 13.4051, 1_000L),
        )
        val smoothed = GpxSmoother.smooth(raw)
        for (p in smoothed) {
            assertEquals(1L, p.runId)
        }
    }
}