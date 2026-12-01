package dev.schrammel.personal_running_tracker.data

import org.junit.Assert.assertEquals
import org.junit.Test

class RunEventTest {

    @Test
    fun `event preserves all fields`() {
        val event = RunEvent(
            runId = 1L,
            timestamp = 1_700_000_000_000L,
            label = "Marker 1",
            type = "MARKER",
        )
        assertEquals(1L, event.runId)
        assertEquals(1_700_000_000_000L, event.timestamp)
        assertEquals("Marker 1", event.label)
        assertEquals("MARKER", event.type)
    }

    @Test
    fun `event autoGenerate id defaults to zero`() {
        val event = RunEvent(runId = 1L, timestamp = 1L, label = "Marker 1", type = "MARKER")
        assertEquals(0L, event.id)
    }

    @Test
    fun `event equality is structural`() {
        val a = RunEvent(runId = 1L, timestamp = 1L, label = "Marker 1", type = "MARKER")
        val b = RunEvent(runId = 1L, timestamp = 1L, label = "Marker 1", type = "MARKER")
        assertEquals(a, b)
    }
}