package dev.schrammel.personal_running_tracker.data

import org.junit.Assert.assertEquals
import org.junit.Test

class SensorEntityTest {

    @Test
    fun `entity preserves all fields`() {
        val entity = SensorEntity(
            id = 0,
            runId = 1L,
            timestampMs = 1_700_000_000_000L,
            sensorType = "accelerometer",
            values = "1.0,2.0,3.0",
            accuracy = 3,
        )
        assertEquals(1L, entity.runId)
        assertEquals(1_700_000_000_000L, entity.timestampMs)
        assertEquals("accelerometer", entity.sensorType)
        assertEquals("1.0,2.0,3.0", entity.values)
        assertEquals(3, entity.accuracy)
    }

    @Test
    fun `default accuracy is 3`() {
        val entity = SensorEntity(
            runId = 1L,
            timestampMs = 1_700_000_000_000L,
            sensorType = "accelerometer",
            values = "1.0,2.0,3.0",
        )
        assertEquals(3, entity.accuracy)
    }

    @Test
    fun `empty values string is allowed`() {
        val entity = SensorEntity(
            runId = 1L,
            timestampMs = 1_700_000_000_000L,
            sensorType = "accelerometer",
            values = "",
        )
        assertEquals("", entity.values)
    }

    @Test
    fun `copy constructor preserves unchanged fields`() {
        val entity = SensorEntity(
            runId = 1L,
            timestampMs = 1_700_000_000_000L,
            sensorType = "accelerometer",
            values = "1.0,2.0,3.0",
            accuracy = 3,
        )
        val copied = entity.copy(sensorType = "gyroscope", values = "0.1,0.2,0.3")
        assertEquals("gyroscope", copied.sensorType)
        assertEquals("0.1,0.2,0.3", copied.values)
        assertEquals(entity.runId, copied.runId)
        assertEquals(entity.timestampMs, copied.timestampMs)
    }
}