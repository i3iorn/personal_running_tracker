package dev.schrammel.personal_running_tracker.domain.workout

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class IntervalTimerTest {

    @Test
    fun `work then rest phases repeat correctly`() {
        val timer = IntervalTimer(workMs = 60_000L, restMs = 30_000L, repeats = 3)
        assertEquals(270_000L, timer.totalMs)

        val firstWork = timer.phaseAt(0L)
        assertTrue(firstWork.isWork)
        assertEquals(1, firstWork.repetition)
        assertEquals(60_000L, firstWork.endMs)

        val firstRest = timer.phaseAt(60_001L)
        assertFalse(firstRest.isWork)
        assertEquals(1, firstRest.repetition)
        assertEquals(90_000L, firstRest.endMs)
        assertEquals(29_999L, timer.remainingMs(60_001L))

        val secondWork = timer.phaseAt(90_000L)
        assertTrue(secondWork.isWork)
        assertEquals(2, secondWork.repetition)
    }

    @Test
    fun `zero rest runs continuous work phases`() {
        val timer = IntervalTimer(workMs = 30_000L, restMs = 0L, repeats = 2)
        val phase = timer.phaseAt(45_000L)
        assertTrue(phase.isWork)
        assertEquals(2, phase.repetition)
        assertEquals(60_000L, phase.endMs)
    }

    @Test
    fun `completion is reported at total duration`() {
        val timer = IntervalTimer(workMs = 10_000L, restMs = 5_000L, repeats = 2)
        assertFalse(timer.phaseAt(29_999L).finished)
        val done = timer.phaseAt(30_000L)
        assertTrue(done.finished)
        assertEquals(0L, timer.remainingMs(30_000L))
    }

    @Test
    fun `invalid plan is immediately finished`() {
        assertTrue(IntervalTimer(0L, 30_000L, 5).phaseAt(0L).finished)
        assertTrue(IntervalTimer(60_000L, 30_000L, 0).phaseAt(0L).finished)
    }
}
