package dev.schrammel.personal_running_tracker.domain.gps

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FixPlausibilityTest {

    @Test
    fun `walking pace is plausible`() {
        // 5 m over 1 s = 5 m/s, accuracy 8 m (< trust threshold) → kept
        assertFalse(FixPlausibility.isImplausible(5.0, 1_000, 8f))
        // 5 m over 1 s, accuracy 20 m: 5 m/s < 15 m/s cap → plausible
        assertFalse(FixPlausibility.isImplausible(5.0, 1_000, 20f))
    }

    @Test
    fun `wild inaccurate jump is rejected`() {
        // 1 km in 1 s at accuracy 30 m → 1000 m/s, clearly a glitch
        assertTrue(FixPlausibility.isImplausible(1000.0, 1_000, 30f))
    }

    @Test
    fun `high speed with accurate fix is kept`() {
        // riding home: 20 m/s but accuracy 5 m (trusted) → plausible
        assertFalse(FixPlausibility.isImplausible(20.0, 1_000, 5f))
    }

    @Test
    fun `zero duration is never implausible`() {
        assertFalse(FixPlausibility.isImplausible(1000.0, 0, 50f))
    }

    @Test
    fun `outdoor gate rejects fixes with accuracy above max`() {
        assertEquals(
            FixPlausibility.OutdoorRejection.POOR_ACCURACY,
            FixPlausibility.rejectForOutdoorRun(100.0, 30_000L, true, 300f, 60f, 7.0, 200.0),
        )
        assertEquals(
            FixPlausibility.OutdoorRejection.POOR_ACCURACY,
            FixPlausibility.rejectForOutdoorRun(0.0, 0L, false, 0f, 60f, 7.0, 200.0),
        )
    }

    @Test
    fun `outdoor gate rejects teleports across long gaps`() {
        // Accuracy first: run #8's 1.8 km jump with accuracy 116 m is rejected as poor accuracy.
        assertEquals(
            FixPlausibility.OutdoorRejection.POOR_ACCURACY,
            FixPlausibility.rejectForOutdoorRun(1839.0, 157_000L, true, 116.1f, 60f, 7.0, 200.0),
        )
        // If accuracy is acceptable (e.g. 45 m < 60 m), the implied-speed check over a
        // 157 s gap (> 10 s window) still rejects the 1.8 km teleport.
        assertEquals(
            FixPlausibility.OutdoorRejection.IMPLAUSIBLE_SPEED,
            FixPlausibility.rejectForOutdoorRun(1839.0, 157_000L, true, 45f, 60f, 7.0, 200.0),
        )
    }

    @Test
    fun `outdoor gate rejects poor accuracy before evaluating speed`() {
        // Accuracy check comes first, so even slow moves with 200 m accuracy are dropped.
        assertEquals(
            FixPlausibility.OutdoorRejection.POOR_ACCURACY,
            FixPlausibility.rejectForOutdoorRun(20.0, 30_000L, true, 200f, 60f, 7.0, 200.0),
        )
    }

    @Test
    fun `outdoor gate accepts normal running fixes`() {
        // 60 m in 10 s = 6 m/s (21.6 km/h), accuracy 20 m.
        assertEquals(
            null,
            FixPlausibility.rejectForOutdoorRun(60.0, 10_000L, true, 20f, 60f, 7.0, 200.0),
        )
        // First fix with acceptable accuracy and no anchor.
        assertEquals(null, FixPlausibility.rejectForOutdoorRun(0.0, 0L, false, 12f, 60f, 7.0, 200.0))
    }

    @Test
    fun `outdoor gate keeps high speed only when fix is precise`() {
        // 20 m in 1 s (20 m/s) at accuracy 5 m (< 10 m trust) is kept; 12 m accuracy rejected.
        assertEquals(null, FixPlausibility.rejectForOutdoorRun(20.0, 1_000L, true, 5f, 60f, 7.0, 200.0))
        assertEquals(
            FixPlausibility.OutdoorRejection.IMPLAUSIBLE_SPEED,
            FixPlausibility.rejectForOutdoorRun(20.0, 1_000L, true, 12f, 60f, 7.0, 200.0),
        )
    }
}
