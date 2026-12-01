package dev.schrammel.personal_running_tracker.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import dev.schrammel.personal_running_tracker.domain.sensor.BatteryProfile
import dev.schrammel.personal_running_tracker.domain.sensor.GpsAcquisitionConfig
import dev.schrammel.personal_running_tracker.domain.sensor.GpsAnchor
import dev.schrammel.personal_running_tracker.domain.sensor.PositionSource
import dev.schrammel.personal_running_tracker.domain.sensor.SensorObservation
import dev.schrammel.personal_running_tracker.domain.sensor.SensorType
import dev.schrammel.personal_running_tracker.domain.sensor.EstimatedPosition
import dev.schrammel.personal_running_tracker.domain.sensor.SENSOR_STATUS_ACCURACY_HIGH
import dev.schrammel.personal_running_tracker.domain.sensor.TrackingMode
import dev.schrammel.personal_running_tracker.domain.sensor.TrackingState

class SensorModelsTest {

    @Test
    fun `sensor type enum lists all five sensors`() {
        val types = SensorType.values().map { it.name }
        assertEquals(
            listOf("ACCELEROMETER", "GYROSCOPE", "STEP_COUNTER", "ROTATION_VECTOR", "MAGNETOMETER"),
            types,
        )
    }

    @Test
    fun `sensor status accuracy high constant is 3`() {
        assertEquals(3, SENSOR_STATUS_ACCURACY_HIGH)
    }

    @Test
    fun `sensor observation defaults accuracy to high`() {
        val obs = SensorObservation(
            runId = 1L,
            timestampMs = 1_700_000_000_000L,
            sensorType = SensorType.ACCELEROMETER,
            values = floatArrayOf(0.1f, 0.2f, 0.3f),
        )
        assertEquals(3, obs.accuracy)
        assertEquals(SensorType.ACCELEROMETER, obs.sensorType)
    }

    @Test
    fun `estimated position default source is gps`() {
        val position = EstimatedPosition(
            runId = 1L,
            timestampMs = 1_700_000_000_000L,
            latitude = 47.0,
            longitude = 11.0,
            estimatedSpeedMps = 3.0,
            estimatedHeadingDegrees = 0.0,
            estimatedDistanceMeters = 100.0,
            positionConfidence = 1.0,
            source = PositionSource.GPS,
            uncertaintyMeters = 0.0,
        )
        assertEquals(PositionSource.GPS, position.source)
    }

    @Test
    fun `tracking state has sensible defaults`() {
        val state = TrackingState()
        assertEquals(0L, state.stepCount)
        assertEquals(0.0, state.estimatedDistanceMeters, 0.001)
        assertEquals(0.75, state.currentStrideLengthMeters, 0.001)
        assertEquals(1.0, state.positionConfidence, 0.001)
    }

    @Test
    fun `gps anchor preserves all fields`() {
        val anchor = GpsAnchor(
            latitude = 47.0,
            longitude = 11.0,
            altitudeMeters = 500.0,
            timestampMs = 1_700_000_000_000L,
            accuracyMeters = 5f,
            speedMps = 3f,
            bearingDegrees = 45f,
        )
        assertEquals(47.0, anchor.latitude, 0.001)
        assertEquals(11.0, anchor.longitude, 0.001)
        assertEquals(500.0, anchor.altitudeMeters, 0.001)
        assertEquals(1_700_000_000_000L, anchor.timestampMs)
        assertEquals(5f, anchor.accuracyMeters, 0.001f)
        assertEquals(3f, anchor.speedMps, 0.001f)
        assertEquals(45f, anchor.bearingDegrees, 0.001f)
    }

    @Test
    fun `tracking mode enum lists all modes`() {
        val modes = TrackingMode.values().map { it.name }
        assertEquals(
            listOf(
                "INITIAL_ACQUISITION",
                "STABLE_MOVEMENT",
                "UNSTABLE_MOVEMENT",
                "POOR_GPS_RECEPTION",
                "STATIONARY",
                "RECOVERY",
            ),
            modes,
        )
    }

    @Test
    fun `battery profile enum lists all profiles`() {
        val profiles = BatteryProfile.values().map { it.name }
        assertEquals(listOf("SAVER", "BALANCED", "HIGH_ACCURACY"), profiles)
    }

    @Test
    fun `gps acquisition config saver profile`() {
        val config = GpsAcquisitionConfig.forProfile(BatteryProfile.SAVER)
        assertEquals(60_000L, config.minIntervalMs)
        assertEquals(300_000L, config.maxIntervalMs)
        assertEquals(100f, config.minDistanceMeters, 0.001f)
        assertEquals(50f, config.accuracyThresholdMeters, 0.001f)
    }

    @Test
    fun `gps acquisition config balanced profile`() {
        val config = GpsAcquisitionConfig.forProfile(BatteryProfile.BALANCED)
        assertEquals(30_000L, config.minIntervalMs)
        assertEquals(120_000L, config.maxIntervalMs)
        assertEquals(30f, config.minDistanceMeters, 0.001f)
        assertEquals(30f, config.accuracyThresholdMeters, 0.001f)
    }

    @Test
    fun `gps acquisition config high accuracy profile`() {
        val config = GpsAcquisitionConfig.forProfile(BatteryProfile.HIGH_ACCURACY)
        assertEquals(5_000L, config.minIntervalMs)
        assertEquals(30_000L, config.maxIntervalMs)
        assertEquals(10f, config.minDistanceMeters, 0.001f)
        assertEquals(15f, config.accuracyThresholdMeters, 0.001f)
    }
}