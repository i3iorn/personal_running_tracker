package dev.schrammel.personal_running_tracker.domain.stats

import dev.schrammel.personal_running_tracker.model.RunRecord
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FitnessFreshnessCalculatorTest {

    private fun run(
        startMs: Long,
        elapsedSec: Long = 1800,
        distanceM: Double = 5000.0,
        paceSecPerKm: Double = 300.0
    ): RunRecord {
        return RunRecord(
            startTimestamp = startMs,
            endTimestamp = startMs + elapsedSec * 1000,
            elapsedDurationSeconds = elapsedSec,
            movingDurationSeconds = elapsedSec,
            pausedDurationSeconds = 0,
            distanceMeters = distanceM,
            originalDistanceMeters = distanceM,
            averagePaceSecondsPerMeter = paceSecPerKm / 1000.0,
            averageSpeedMetersPerSecond = 1000.0 / paceSecPerKm,
            elevationGainMeters = 0.0,
            elevationLossMeters = 0.0,
            stepCount = 0,
            trackingProfile = "Balanced",
            trackingAlgorithmVersion = "1.0",
            userAdjusted = false,
            notes = "",
            runningDurationSeconds = elapsedSec,
            walkingDurationSeconds = 0,
            activityType = "OUTDOOR_RUN",
            createdAt = startMs,
            modifiedAt = startMs
        )
    }

    @Test
    fun emptyRunsReturnsZero() {
        val now = System.currentTimeMillis()
        val (fitness, fatigue, freshness) = FitnessFreshnessCalculator.compute(
            emptyList(), now, 42, 7, 10.0
        )
        assertEquals(0L, fitness)
        assertEquals(0L, fatigue)
        assertEquals(0L, freshness)
    }

    @Test
    fun singleRunAtThresholdPaceProducesModerateFitness() {
        val now = System.currentTimeMillis()
        val runs = listOf(run(now - 86_400_000, 1800, 5000.0, 300.0)) // 1 day ago, 30 min at 5:00/km

        val (fitness, fatigue, freshness) = FitnessFreshnessCalculator.compute(
            runs, now, 42, 7, 10.0
        )

        assertTrue("Fitness should be positive", fitness > 0)
        assertTrue("Fatigue should be positive", fatigue > 0)
        assertTrue("Freshness should equal fitness - fatigue", freshness == fitness - fatigue)
    }

    @Test
    fun olderRunDecaysMore() {
        val now = System.currentTimeMillis()
        val recent = run(now - 86_400_000, 1800, 5000.0, 300.0) // 1 day ago
        val old = run(now - 7 * 86_400_000, 1800, 5000.0, 300.0) // 7 days ago

        val (fitRecent, fatRecent, _) = FitnessFreshnessCalculator.compute(
            listOf(recent), now, 42, 7, 10.0
        )
        val (fitOld, fatOld, _) = FitnessFreshnessCalculator.compute(
            listOf(old), now, 42, 7, 10.0
        )

        assertTrue("Recent run should contribute more to fitness", fitRecent > fitOld)
        assertTrue("Recent run should contribute more to fatigue", fatRecent > fatOld)
    }

    @Test
    fun fasterPaceProducesHigherTss() {
        val now = System.currentTimeMillis()
        val slow = run(now - 86_400_000, 1800, 5000.0, 400.0) // 6:40/km
        val fast = run(now - 86_400_000, 1800, 5000.0, 250.0) // 4:10/km

        val (fitSlow, fatSlow, _) = FitnessFreshnessCalculator.compute(
            listOf(slow), now, 42, 7, 10.0
        )
        val (fitFast, fatFast, _) = FitnessFreshnessCalculator.compute(
            listOf(fast), now, 42, 7, 10.0
        )

        assertTrue("Faster pace should yield higher fitness", fitFast > fitSlow)
        assertTrue("Faster pace should yield higher fatigue", fatFast > fatSlow)
    }

    @Test
    fun longerDurationProducesHigherTss() {
        val now = System.currentTimeMillis()
        val short = run(now - 86_400_000, 900, 3000.0, 300.0) // 15 min
        val long = run(now - 86_400_000, 3600, 10000.0, 300.0) // 60 min

        val (fitShort, fatShort, _) = FitnessFreshnessCalculator.compute(
            listOf(short), now, 42, 7, 10.0
        )
        val (fitLong, fatLong, _) = FitnessFreshnessCalculator.compute(
            listOf(long), now, 42, 7, 10.0
        )

        assertTrue("Longer run should yield higher fitness", fitLong > fitShort)
        assertTrue("Longer run should yield higher fatigue", fatLong > fatShort)
    }

    @Test
    fun freshnessTagFresh() {
        val tag = FitnessFreshnessCalculator.freshnessTag(25)
        assertEquals("Fresh — ready for hard training", tag)
    }

    @Test
    fun freshnessTagReady() {
        val tag = FitnessFreshnessCalculator.freshnessTag(15)
        assertEquals("Ready — moderate training OK", tag)
    }

    @Test
    fun freshnessTagFatigued() {
        val tag = FitnessFreshnessCalculator.freshnessTag(5)
        assertEquals("Fatigued — easy/active recovery", tag)
    }

    @Test
    fun freshnessTagOverreaching() {
        val tag = FitnessFreshnessCalculator.freshnessTag(-5)
        assertEquals("Overreaching — rest recommended", tag)
    }
}