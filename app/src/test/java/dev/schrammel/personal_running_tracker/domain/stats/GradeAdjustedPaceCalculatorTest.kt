package dev.schrammel.personal_running_tracker.domain.stats

import org.junit.Assert.assertEquals
import org.junit.Test

class GradeAdjustedPaceCalculatorTest {

    @Test
    fun flatRunGapEqualsObservedPace() {
        val gap = GradeAdjustedPaceCalculator.gapPace(
            observedPaceSecondsPerKm = 300.0,
            elevationGainMeters = 0.0,
            elevationLossMeters = 0.0,
            totalDistanceMeters = 10_000.0,
            coefficient = 10.0
        )
        assertEquals(300.0, gap, 0.01)
    }

    @Test
    fun uphillRunGapSlower() {
        val gap = GradeAdjustedPaceCalculator.gapPace(
            observedPaceSecondsPerKm = 300.0,
            elevationGainMeters = 100.0,
            elevationLossMeters = 0.0,
            totalDistanceMeters = 10_000.0,
            coefficient = 10.0
        )
        assertEquals(272.7, gap, 0.5)
    }

    @Test
    fun downhillRunGapFaster() {
        val gap = GradeAdjustedPaceCalculator.gapPace(
            observedPaceSecondsPerKm = 300.0,
            elevationGainMeters = 0.0,
            elevationLossMeters = 100.0,
            totalDistanceMeters = 10_000.0,
            coefficient = 10.0
        )
        assertEquals(333.3, gap, 0.5)
    }

    @Test
    fun gradeClampingExtremeUphill() {
        val gap = GradeAdjustedPaceCalculator.gapPace(
            observedPaceSecondsPerKm = 300.0,
            elevationGainMeters = 500.0,
            elevationLossMeters = 0.0,
            totalDistanceMeters = 1000.0,
            coefficient = 10.0
        )
        assertEquals(120.0, gap, 0.01)
    }

    @Test
    fun gradeClampingExtremeDownhill() {
        val gap = GradeAdjustedPaceCalculator.gapPace(
            observedPaceSecondsPerKm = 300.0,
            elevationGainMeters = 0.0,
            elevationLossMeters = 500.0,
            totalDistanceMeters = 1000.0,
            coefficient = 10.0
        )
        assertEquals(-600.0, gap, 0.01)
    }

    @Test
    fun zeroPaceReturnsZero() {
        val gap = GradeAdjustedPaceCalculator.gapPace(
            observedPaceSecondsPerKm = 0.0,
            elevationGainMeters = 100.0,
            elevationLossMeters = 0.0,
            totalDistanceMeters = 10_000.0,
            coefficient = 10.0
        )
        assertEquals(0.0, gap, 0.01)
    }

    @Test
    fun zeroDistanceReturnsObservedPace() {
        val gap = GradeAdjustedPaceCalculator.gapPace(
            observedPaceSecondsPerKm = 300.0,
            elevationGainMeters = 100.0,
            elevationLossMeters = 0.0,
            totalDistanceMeters = 0.0,
            coefficient = 10.0
        )
        assertEquals(300.0, gap, 0.01)
    }

    @Test
    fun coefficientZeroReturnsObservedPace() {
        val gap = GradeAdjustedPaceCalculator.gapPace(
            observedPaceSecondsPerKm = 300.0,
            elevationGainMeters = 100.0,
            elevationLossMeters = 0.0,
            totalDistanceMeters = 10_000.0,
            coefficient = 0.0
        )
        assertEquals(300.0, gap, 0.01)
    }
}