package dev.schrammel.personal_running_tracker.domain.stats

import org.junit.Assert.assertEquals
import org.junit.Test

class MilestoneCheckerTest {
    @Test fun firstRunAndDistanceMilestonesAreReturned() {
        assertEquals(listOf(0.0, 5_000.0), MilestoneChecker.newlyReached(0.0, 5_100.0, true))
    }

    @Test fun onlyMilestonesCrossedByThisRunAreReturned() {
        assertEquals(listOf(10_000.0, 21_100.0), MilestoneChecker.newlyReached(9_000.0, 13_000.0, false))
    }

    @Test fun nonPositiveRunDistanceDoesNotCreateMilestones() {
        assertEquals(emptyList<Double>(), MilestoneChecker.newlyReached(0.0, 0.0, true))
    }
}
