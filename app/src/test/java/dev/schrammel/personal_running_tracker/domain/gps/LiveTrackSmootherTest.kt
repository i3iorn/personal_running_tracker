package dev.schrammel.personal_running_tracker.domain.gps

import dev.schrammel.personal_running_tracker.data.GpsEntity
import org.junit.Assert.assertEquals
import org.junit.Test

class LiveTrackSmootherTest {
    @Test
    fun `empty snapshot returns empty list`() {
        val smoother = LiveTrackSmoother()
        assertEquals(0, smoother.snapshot().size)
    }

    @Test
    fun `single point passes through unchanged`() {
        val smoother = LiveTrackSmoother(windowMs = 10_000L, stddevMs = 1_000L)
        smoother.add(10.0, 20.0, 1_000L)
        val snapshot = smoother.snapshot()
        assertEquals(1, snapshot.size)
        assertEquals(10.0, snapshot[0].first, 1e-9)
        assertEquals(20.0, snapshot[0].second, 1e-9)
    }

    @Test
    fun `two points unchanged with small time gap`() {
        val smoother = LiveTrackSmoother(windowMs = 10_000L, stddevMs = 1_000L)
        smoother.add(10.0, 20.0, 1_000L)
        smoother.add(10.0, 20.0, 1_001L)
        val snapshot = smoother.snapshot()
        assertEquals(2, snapshot.size)
        // First point unchanged; second point weighted by first point (close in time)
        assertEquals(10.0, snapshot[0].first, 1e-9)
        assertEquals(20.0, snapshot[1].second, 1e-9)
    }

    @Test
    fun `stableCount grows as points are added`() {
        val smoother = LiveTrackSmoother(windowMs = 10_000L, stddevMs = 1_000L)
        smoother.add(10.0, 20.0, 0L)
        assertEquals(0, smoother.stableCount())
        smoother.add(10.0, 20.0, 20_000L)
        assertEquals(1, smoother.stableCount())
        smoother.add(10.0, 20.0, 40_000L)
        assertEquals(2, smoother.stableCount())
    }

    @Test
    fun `out-of-order points reset stability`() {
        val smoother = LiveTrackSmoother(windowMs = 10_000L, stddevMs = 1_000L)
        smoother.add(10.0, 20.0, 2_000L)
        smoother.add(10.0, 20.0, 1_000L) // out-of-order
        assertEquals(0, smoother.stableCount())
        assertEquals(2, smoother.snapshot().size)
    }

    @Test
    fun `snapshot matches batch smoothing for stable prefix`() {
        // Create a noisy track with timestamps spaced by 1 second
        val points = mutableListOf<Triple<Double, Double, Long>>()
        val rnd = java.util.Random(123)
        for (i in 0 until 10) {
            val lat = 52.5 + i * 0.00001 + (rnd.nextDouble() - 0.5) * 0.00002
            val lng = 13.5 + i * 0.000015 + (rnd.nextDouble() - 0.5) * 0.00002
            val ts = i * 1_000L
            points.add(Triple(lat, lng, ts))
        }
        // Batch smoothing using GpxSmoother
        val gpsEntities = points.map { (lat, lng, ts) ->
            GpsEntity(
                runId = 0L,
                timestamp = ts,
                latitude = lat,
                longitude = lng,
                altitudeMeters = 0.0,
                horizontalAccuracyMeters = 10f,
                verticalAccuracyMeters = 10f,
                speedMetersPerSecond = 0f,
                bearingDegrees = 0f,
                provider = "gps",
                measurementQuality = 0
            )
        }
        val batchSmoothed = GpxSmoother.smooth(gpsEntities, windowMs = 10_000L, stddevMs = 10_000L)
        val batchSmoothedLat = batchSmoothed.map { it.latitude }
        val batchSmoothedLng = batchSmoothed.map { it.longitude }

        // Incremental smoothing
        val incremental = LiveTrackSmoother(windowMs = 10_000L, stddevMs = 10_000L)
        points.forEach { (lat, lng, ts) -> incremental.add(lat, lng, ts) }
        val incSnapshot = incremental.snapshot()
        val incLat = incSnapshot.map { it.first }
        val incLng = incSnapshot.map { it.second }

        // Compare stable prefix (indices 0..9) within 1e-4 tolerance
        for (i in 0 until 10) {
            assertEquals(0.0, incLat[i] - batchSmoothedLat[i], 1e-4)
            assertEquals(0.0, incLng[i] - batchSmoothedLng[i], 1e-4)
        }
    }
}