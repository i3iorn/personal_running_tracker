package dev.schrammel.personal_running_tracker.domain.route

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RouteMatcherTest {

    private fun route(latitude: Double = 0.0, length: Double = 0.01): List<RoutePoint> = listOf(
        RoutePoint(latitude, 0.0),
        RoutePoint(latitude, length / 2),
        RoutePoint(latitude, length),
    )

    private fun fingerprint(latitude: Double = 0.0, length: Double = 0.01): RouteFingerprint =
        RouteFingerprint.from(route(latitude, length))!!

    private fun candidate(
        runId: Long = 1L,
        latitude: Double = 0.0,
        length: Double = 0.01,
        pace: Double = 300.0,
        start: Long = 1_000L,
    ) = RouteMatchCandidate(
        runId = runId,
        fingerprint = fingerprint(latitude, length),
        distanceMeters = fingerprint(latitude, length).totalDistanceMeters,
        durationSeconds = 1_500L,
        averagePaceSecondsPerKm = pace,
        startTimestampMs = start,
    )

    @Test
    fun `identical routes match with zero similarity`() {
        val match = RouteMatcher.match(fingerprint(), 290.0, candidate())
        assertNotNull(match)
        assertEquals(0.0, match!!.similarityMeters, 0.5)
        assertFalse(match.reversed)
        assertEquals(-10.0, match.paceDeltaSecondsPerKm, 0.01)
    }

    @Test
    fun `reversed route matches and reports reversed`() {
        val reversed = RouteFingerprint.from(route().asReversed())!!
        val match = RouteMatcher.match(reversed, 300.0, candidate())
        assertNotNull(match)
        assertTrue(match!!.reversed)
        assertEquals(0.0, match.similarityMeters, 1.0)
    }

    @Test
    fun `shifted route does not match`() {
        // 0.001 degrees latitude is roughly 111 m, beyond the default 75 m tolerance.
        val match = RouteMatcher.match(fingerprint(latitude = 0.001), 300.0, candidate())
        assertNull(match)
    }

    @Test
    fun `length difference beyond tolerance does not match`() {
        assertNull(RouteMatcher.match(fingerprint(length = 0.02), 300.0, candidate(length = 0.01)))
    }

    @Test
    fun `custom tolerance allows a slightly shifted route`() {
        val match = RouteMatcher.match(
            fingerprint(latitude = 0.0004), // ~44 m
            300.0,
            candidate(),
            toleranceMeters = 60.0,
        )
        assertNotNull(match)
        assertTrue(match!!.similarityMeters < 60.0)
    }

    @Test
    fun `findMatches filters, sorts by similarity and limits results`() {
        val current = fingerprint()
        val candidates = listOf(
            candidate(runId = 1L, latitude = 0.0003, start = 100L), // ~33 m
            candidate(runId = 2L),                                 // 0 m
            candidate(runId = 3L, latitude = 0.01),                // far away
            candidate(runId = 4L, latitude = 0.0001, start = 400L), // ~11 m
        )
        val matches = RouteMatcher.findMatches(current, 300.0, candidates, maxResults = 2)
        assertEquals(2, matches.size)
        assertEquals(2L, matches[0].runId)
        assertEquals(4L, matches[1].runId)
    }

    @Test
    fun `findMatches with zero results returns empty`() {
        assertTrue(RouteMatcher.findMatches(fingerprint(), 300.0, listOf(candidate()), maxResults = 0).isEmpty())
    }

    @Test
    fun `non-positive tolerance or zero length rejects`() {
        assertNull(RouteMatcher.match(fingerprint(), 300.0, candidate(), toleranceMeters = 0.0))
        val repeated = RouteFingerprint(listOf(RoutePoint(0.0, 0.0)), 0.0)
        assertNull(RouteMatcher.match(repeated, 300.0, candidate()))
    }

    @Test
    fun `faster prior run gives positive pace delta`() {
        val match = RouteMatcher.match(fingerprint(), 320.0, candidate(pace = 300.0))!!
        assertEquals(20.0, match.paceDeltaSecondsPerKm, 0.01)
    }
}
