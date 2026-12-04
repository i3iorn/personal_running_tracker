package dev.schrammel.personal_running_tracker.domain.stats

import dev.schrammel.personal_running_tracker.model.GpsObservation
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PaceZoneCalculatorTest {

    private fun obs(
        timestampMs: Long,
        speedMps: Float,
        lat: Double = 0.0,
        lng: Double = 0.0
    ): GpsObservation {
        return GpsObservation(
            runId = 1,
            timestamp = timestampMs,
            latitude = lat,
            longitude = lng,
            altitudeMeters = 0.0,
            horizontalAccuracyMeters = 10.0f,
            verticalAccuracyMeters = 10.0f,
            speedMetersPerSecond = speedMps,
            bearingDegrees = 0.0f,
            provider = "gps",
            measurementQuality = 1
        )
    }

    @Test
    fun emptyObservationsReturnsEmptyMap() {
        val zones = PaceZoneCalculator.computeZones(emptyList(), 10.0)
        assertTrue(zones.isEmpty())
    }

    @Test
    fun singleObservationReturnsEmptyMap() {
        val obs = listOf(obs(0, 3.33f)) // exactly threshold speed
        val zones = PaceZoneCalculator.computeZones(obs, 10.0)
        assertTrue(zones.isEmpty())
    }

    @Test
    fun thresholdPaceYieldsCorrectZones() {
        // gapCoefficient = 10 → threshold pace = 300 sec/km → threshold speed = 3.33 m/s
        // Zone 1: < 70% → < 2.33 m/s
        // Zone 2: 70-85% → 2.33 - 2.83 m/s
        // Zone 3: 85-95% → 2.83 - 3.17 m/s
        // Zone 4: 95-105% → 3.17 - 3.50 m/s
        // Zone 5: > 105% → > 3.50 m/s

        val observations = listOf(
            obs(0, 2.0f),    // Zone 1 → interval to next
            obs(1000, 2.5f), // Zone 2
            obs(2000, 3.0f), // Zone 3
            obs(3000, 3.4f), // Zone 4
            obs(4000, 4.0f), // Zone 5
            obs(5000, 4.0f), // trailing sample closes the Zone 5 interval
        )

        val zones = PaceZoneCalculator.computeZones(observations, 10.0)

        // Each interval is 1 second
        assertEquals(1L, zones[1] ?: 0L) // Zone 1
        assertEquals(1L, zones[2] ?: 0L) // Zone 2
        assertEquals(1L, zones[3] ?: 0L) // Zone 3
        assertEquals(1L, zones[4] ?: 0L) // Zone 4
        assertEquals(1L, zones[5] ?: 0L) // Zone 5
    }

    @Test
    fun multipleIntervalsSameZoneAccumulates() {
        val observations = listOf(
            obs(0, 2.0f),
            obs(1000, 2.0f),
            obs(2000, 2.0f),
            obs(3000, 2.0f),
        )

        val zones = PaceZoneCalculator.computeZones(observations, 10.0)

        // Three 1-second intervals in Zone 1
        assertEquals(3L, zones[1] ?: 0L)
        assertEquals(0L, zones[2] ?: 0L)
    }

    @Test
    fun gapCoefficientScalesThreshold() {
        // gapCoefficient = 5 → threshold pace = 150 sec/km → threshold speed = 6.67 m/s
        // At same speed of 3.33 m/s, it's now Zone 1 (since 3.33/6.67 = 0.5 < 0.7)
        val observations = listOf(
            obs(0, 3.33f),
            obs(1000, 3.33f),
            obs(2000, 3.33f), // trailing sample to close interval
        )

        val zonesDefault = PaceZoneCalculator.computeZones(observations, 10.0)
        val zonesHalf = PaceZoneCalculator.computeZones(observations, 5.0)

        // At default (threshold 3.33 m/s), 3.33 m/s is Zone 4 (95-105%)
        // At half (threshold 6.67 m/s), 3.33 m/s is Zone 1 (< 70%)
        assertEquals(0L, zonesDefault[1] ?: 0L)
        assertEquals(2L, zonesHalf[1] ?: 0L)
    }

    @Test
    fun zoneSummaryFormatsCorrectly() {
        val zones = mapOf(
            1 to 100L,
            2 to 200L,
            3 to 300L,
            4 to 400L,
            5 to 500L,
        )

        val summary = PaceZoneCalculator.zoneSummary(zones)
        assertEquals("Z1: 100s | Z2: 200s | Z3: 300s | Z4: 400s | Z5: 500s", summary)
    }
}