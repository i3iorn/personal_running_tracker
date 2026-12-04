package dev.schrammel.personal_running_tracker.domain.route

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RouteSuggesterTest {

    private fun run(
        id: Long,
        timestamp: Long,
        distance: Double,
        vararg points: RoutePoint,
    ) = RouteRun(id, timestamp, distance, points.toList())

    private fun eastPath(lat: Double, lon: Double, lengthDegrees: Double = 0.01) = listOf(
        RoutePoint(lat, lon),
        RoutePoint(lat, lon + lengthDegrees),
    )

    @Test
    fun `empty input yields no suggestions`() {
        assertTrue(RouteSuggester.suggest(emptyList()).isEmpty())
    }

    @Test
    fun `runs with too few points are ignored`() {
        val single = run(1L, 1_000L, 500.0, RoutePoint(52.0, 13.0))
        val noPoints = run(2L, 2_000L, 500.0)
        assertTrue(RouteSuggester.suggest(listOf(single, noPoints)).isEmpty())
    }

    @Test
    fun `nearby starts form one cluster and distant starts another`() {
        val a = run(1L, 1_000L, 700.0, *eastPath(52.0, 13.0).toTypedArray())
        val b = run(2L, 2_000L, 900.0, *eastPath(52.0001, 13.0001).toTypedArray())
        val c = run(3L, 3_000L, 5_000.0, *eastPath(52.1, 13.1).toTypedArray())

        val suggestions = RouteSuggester.suggest(
            listOf(a, b, c),
            clusterRadiusMeters = 300.0,
        )

        assertEquals(2, suggestions.size)
        assertEquals(2, suggestions[0].runCount)
        assertEquals(listOf(2L, 1L), suggestions[0].runIds)
        assertEquals(1, suggestions[1].runCount)
    }

    @Test
    fun `cluster radius decides whether starts merge`() {
        val a = run(1L, 1_000L, 700.0, *eastPath(52.0, 13.0).toTypedArray())
        val b = run(2L, 2_000L, 700.0, *eastPath(52.004, 13.0).toTypedArray())

        val tight = RouteSuggester.suggest(listOf(a, b), clusterRadiusMeters = 300.0)
        val loose = RouteSuggester.suggest(listOf(a, b), clusterRadiusMeters = 500.0)

        assertEquals(2, tight.size)
        assertEquals(1, loose.size)
        assertEquals(2, loose[0].runCount)
    }

    @Test
    fun `suggestion summarises average and common distance`() {
        val a = run(1L, 1_000L, 700.0, *eastPath(52.0, 13.0).toTypedArray())
        val b = run(2L, 2_000L, 900.0, *eastPath(52.0001, 13.0001).toTypedArray())

        val suggestion = RouteSuggester.suggest(
            listOf(a, b),
            distanceBucketMeters = 500.0,
        ).single()

        assertEquals(800.0, suggestion.averageDistanceMeters, 0.01)
        assertEquals(1_000.0, suggestion.commonDistanceMeters, 0.01)
    }

    @Test
    fun `representative run is the one closest to the average distance`() {
        val a = run(1L, 1_000L, 500.0, *eastPath(52.0, 13.0).toTypedArray())
        val b = run(2L, 2_000L, 2_000.0, *eastPath(52.0001, 13.0001).toTypedArray())
        val c = run(3L, 3_000L, 2_100.0, *eastPath(52.0002, 13.0002).toTypedArray())

        val suggestion = RouteSuggester.suggest(listOf(a, b, c)).single()
        assertEquals(2L, suggestion.representativeRunId)
    }

    @Test
    fun `eastbound run reports an east heading`() {
        val east = run(1L, 1_000L, 1_000.0, *eastPath(0.0, 0.0).toTypedArray())
        val suggestion = RouteSuggester.suggest(listOf(east)).single()
        assertEquals(90.0, suggestion.averageHeadingDegrees, 2.0)
        assertEquals("E", suggestion.headingLabel)
    }

    @Test
    fun `northbound run reports a north heading`() {
        val north = run(
            1L, 1_000L, 1_000.0,
            RoutePoint(0.0, 0.0),
            RoutePoint(0.01, 0.0),
        )
        val suggestion = RouteSuggester.suggest(listOf(north)).single()
        assertEquals(0.0, suggestion.averageHeadingDegrees, 2.0)
        assertEquals("N", suggestion.headingLabel)
    }

    @Test
    fun `circular mean handles headings around north`() {
        val mean = circularMeanDegrees(listOf(350.0, 10.0))
        assertEquals(0.0, mean, 1.0)
    }

    @Test
    fun `compass labels map to eight directions`() {
        assertEquals("N", compassLabel(0.0))
        assertEquals("NE", compassLabel(45.0))
        assertEquals("E", compassLabel(90.0))
        assertEquals("SE", compassLabel(135.0))
        assertEquals("S", compassLabel(180.0))
        assertEquals("SW", compassLabel(225.0))
        assertEquals("W", compassLabel(270.0))
        assertEquals("NW", compassLabel(315.0))
        assertEquals("N", compassLabel(360.0))
    }

    @Test
    fun `max suggestions keeps the most repeated cluster`() {
        val soloA = run(1L, 1_000L, 700.0, *eastPath(52.0, 13.0).toTypedArray())
        val soloB = run(2L, 2_000L, 700.0, *eastPath(52.2, 13.2).toTypedArray())
        val repeatedA = run(3L, 3_000L, 700.0, *eastPath(50.0, 10.0).toTypedArray())
        val repeatedB = run(4L, 4_000L, 700.0, *eastPath(50.0001, 10.0001).toTypedArray())

        val suggestions = RouteSuggester.suggest(
            listOf(soloA, soloB, repeatedA, repeatedB),
            maxSuggestions = 1,
        )

        assertEquals(1, suggestions.size)
        assertEquals(2, suggestions[0].runCount)
        assertEquals(50.0, suggestions[0].start.latitude, 0.01)
    }

    @Test
    fun `invalid points do not crash heading calculation`() {
        val mixed = run(
            1L,
            1_000L,
            1_000.0,
            RoutePoint(0.0, 0.0),
            RoutePoint(Double.NaN, 0.0),
            RoutePoint(0.0, 0.01),
        )
        val suggestion = RouteSuggester.suggest(listOf(mixed)).single()
        assertEquals(90.0, suggestion.averageHeadingDegrees, 2.0)
    }
}
