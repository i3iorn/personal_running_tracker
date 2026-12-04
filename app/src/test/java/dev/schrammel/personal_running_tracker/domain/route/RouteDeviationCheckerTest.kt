package dev.schrammel.personal_running_tracker.domain.route

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RouteDeviationCheckerTest {

    private val route = listOf(
        RoutePoint(0.0, 0.0),
        RoutePoint(0.0, 0.005),
        RoutePoint(0.0, 0.010),
    )

    @Test
    fun `point on the route is not off route`() {
        val checker = RouteDeviationChecker(route)
        val distance = checker.distanceToRouteMeters(RoutePoint(0.0, 0.005))
        assertEquals(0.0, distance, 0.5)
        assertFalse(checker.isOffRoute(RoutePoint(0.0, 0.005), thresholdMeters = 50.0))
    }

    @Test
    fun `point north of the route is off route`() {
        val checker = RouteDeviationChecker(route)
        val distance = checker.distanceToRouteMeters(RoutePoint(0.001, 0.005))
        assertEquals(111.0, distance, 5.0)
        assertTrue(checker.isOffRoute(RoutePoint(0.001, 0.005), thresholdMeters = 50.0))
    }

    @Test
    fun `distance uses the nearest segment, not just vertices`() {
        val checker = RouteDeviationChecker(route)
        val distance = checker.distanceToRouteMeters(RoutePoint(0.0001, 0.0024))
        assertEquals(11.1, distance, 2.0)
    }

    @Test
    fun `point beyond the end measures to the final vertex`() {
        val checker = RouteDeviationChecker(route)
        val distance = checker.distanceToRouteMeters(RoutePoint(0.0, 0.020))
        assertEquals(1_112.0, distance, 20.0)
    }

    @Test
    fun `empty route never reports off route`() {
        val checker = RouteDeviationChecker(emptyList())
        assertTrue(checker.isEmpty)
        assertEquals(Double.POSITIVE_INFINITY, checker.distanceToRouteMeters(RoutePoint(0.0, 0.0)), 0.0)
        assertFalse(checker.isOffRoute(RoutePoint(50.0, 50.0), thresholdMeters = 10.0))
    }

    @Test
    fun `single point route measures to that point`() {
        val checker = RouteDeviationChecker(listOf(RoutePoint(0.0, 0.0)))
        val distance = checker.distanceToRouteMeters(RoutePoint(0.001, 0.0))
        assertEquals(111.0, distance, 5.0)
        assertEquals(0.0, checker.routeLengthMeters, 0.01)
    }

    @Test
    fun `route length accumulates all segments`() {
        val checker = RouteDeviationChecker(route)
        assertEquals(1_112.0, checker.routeLengthMeters, 20.0)
    }
}
