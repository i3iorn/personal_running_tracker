package dev.schrammel.personal_running_tracker.domain.route

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RouteFingerprintTest {

    private fun line(latitude: Double = 0.0): List<RoutePoint> = listOf(
        RoutePoint(latitude, 0.0),
        RoutePoint(latitude, 0.005),
        RoutePoint(latitude, 0.010),
    )

    @Test
    fun `resamples to the requested number of points`() {
        val fingerprint = RouteFingerprint.from(line(), sampleCount = 12)
        assertNotNull(fingerprint)
        assertEquals(12, fingerprint!!.points.size)
        assertEquals(fingerprint.points.first(), fingerprint.start)
        assertEquals(fingerprint.points.last(), fingerprint.end)
        assertTrue(fingerprint.totalDistanceMeters > 1_000.0)
    }

    @Test
    fun `default sampling uses twenty points`() {
        val fingerprint = RouteFingerprint.from(line())
        assertEquals(RouteFingerprint.DEFAULT_SAMPLE_COUNT, fingerprint!!.points.size)
    }

    @Test
    fun `rejects fewer than two points`() {
        assertNull(RouteFingerprint.from(emptyList()))
        assertNull(RouteFingerprint.from(listOf(RoutePoint(0.0, 0.0))))
    }

    @Test
    fun `rejects zero length routes`() {
        val repeated = List(5) { RoutePoint(52.0, 13.0) }
        assertNull(RouteFingerprint.from(repeated))
    }

    @Test
    fun `filters invalid coordinates`() {
        val points = listOf(
            RoutePoint(0.0, 0.0),
            RoutePoint(999.0, 0.0),
            RoutePoint(0.0, 0.01),
        )
        val fingerprint = RouteFingerprint.from(points)
        assertNotNull(fingerprint)
        assertEquals(RoutePoint(0.0, 0.0), fingerprint!!.start)
        assertEquals(RoutePoint(0.0, 0.01), fingerprint.end)
    }
}
