package dev.schrammel.personal_running_tracker.domain.stats

import dev.schrammel.personal_running_tracker.model.RunRecord
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneOffset

class StreakAndRacePredictorTest {

    private fun run(startMs: Long, distanceMeters: Double, elapsedSeconds: Long) = RunRecord(
        id = 1L,
        startTimestamp = startMs,
        endTimestamp = startMs + elapsedSeconds * 1000L,
        elapsedDurationSeconds = elapsedSeconds,
        movingDurationSeconds = elapsedSeconds,
        pausedDurationSeconds = 0L,
        distanceMeters = distanceMeters,
        originalDistanceMeters = distanceMeters,
        averagePaceSecondsPerMeter = if (distanceMeters > 0) elapsedSeconds / distanceMeters else 0.0,
        averageSpeedMetersPerSecond = if (elapsedSeconds > 0) distanceMeters / elapsedSeconds else 0.0,
        elevationGainMeters = 0.0,
        elevationLossMeters = 0.0,
        stepCount = 0L,
        trackingProfile = "Balanced",
        trackingAlgorithmVersion = "1.0.0",
        createdAt = startMs,
        modifiedAt = startMs,
    )

    private fun noonUtc(year: Int, month: Int, day: Int): Long =
        LocalDate.of(year, month, day).atTime(LocalTime.NOON)
            .toInstant(ZoneOffset.UTC).toEpochMilli()

    @Test
    fun `streak counts current and longest consecutive days`() {
        val now = noonUtc(2026, 1, 10)
        val dates = listOf(4, 5, 6, 8, 9, 10).map { noonUtc(2026, 1, it) }
        val summary = StreakCalculator.compute(dates, now, ZoneOffset.UTC)
        assertEquals(3, summary.currentDays)
        assertEquals(3, summary.longestDays)
        assertEquals(6, summary.activeDaysLast30)
    }

    @Test
    fun `streak keeps yesterday streak alive until today is run`() {
        val now = noonUtc(2026, 1, 10)
        val dates = listOf(8, 9).map { noonUtc(2026, 1, it) }
        assertEquals(2, StreakCalculator.compute(dates, now, ZoneOffset.UTC).currentDays)
    }

    @Test
    fun `streak and active count are zero for empty history`() {
        val summary = StreakCalculator.compute(emptyList(), noonUtc(2026, 1, 10), ZoneOffset.UTC)
        assertEquals(StreakSummary(0, 0, 0), summary)
    }

    @Test
    fun `race predictor derives 5k from a 5k effort`() {
        val now = noonUtc(2026, 1, 10)
        val predictions = RacePredictor.predict(listOf(run(now - 86_400_000L, 5000.0, 1500L)), now)
        assertEquals(4, predictions.size)
        assertEquals("5 km", predictions[0].label)
        assertEquals(1500L, predictions[0].seconds)
        assertTrue(predictions[1].seconds in 3000L..3300L)
        assertTrue(predictions[3].seconds > predictions[1].seconds)
    }

    @Test
    fun `race predictor ignores old and very short runs`() {
        val now = noonUtc(2026, 1, 10)
        val old = run(now - 120L * 86_400_000L, 5000.0, 1500L)
        val short = run(now - 10_000L, 500.0, 100L)
        assertTrue(RacePredictor.predict(listOf(old, short), now).isEmpty())
    }
}
