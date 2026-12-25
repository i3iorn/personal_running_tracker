package dev.schrammel.personal_running_tracker.domain.stats

import org.junit.Assert.assertEquals
import org.junit.Test

class TargetGoalPresentationTest {
    @Test
    fun `labels expose the stored units`() {
        assertEquals("Distance (m)", TargetGoalPresentation.valueLabel("DISTANCE"))
        assertEquals("Pace (s/km)", TargetGoalPresentation.valueLabel("PACE"))
        assertEquals("Duration (s)", TargetGoalPresentation.valueLabel("DURATION"))
        assertEquals("Duration (s)", TargetGoalPresentation.valueLabel("TIME"))
    }

    @Test
    fun `rows include kind and value context`() {
        assertEquals("Distance", TargetGoalPresentation.kindLabel("DISTANCE"))
        assertEquals("5000.0 m", TargetGoalPresentation.formatValue("DISTANCE", 5000.0))
        assertEquals("360.0 s/km", TargetGoalPresentation.formatValue("PACE", 360.0))
        assertEquals("1800.0 s", TargetGoalPresentation.formatValue("TIME", 1800.0))
    }
}
