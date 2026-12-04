package dev.schrammel.personal_running_tracker.tracking

import android.content.Context
import android.content.pm.PackageManager
import android.Manifest
import android.os.Build
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Handler
import android.os.Looper
import dev.schrammel.personal_running_tracker.domain.sensor.SensorObservation
import dev.schrammel.personal_running_tracker.domain.sensor.StepDetector
import dev.schrammel.personal_running_tracker.domain.sensor.StrideEstimator

/**
 * Android SensorManager adapter that converts hardware SensorEvents into
 * domain SensorObservations and feeds the step detector and stride estimator.
 */
class SensorAdapter(
    private val context: Context,
    private val callback: Callback
) {

    private val sensorManager = context.getSystemService(Context.SENSOR_SERVICE) as SensorManager
    private val handler = Handler(Looper.getMainLooper())
    private val stepDetector = StepDetector()

    private var stepSensor: Sensor? = null
    private var accelSensor: Sensor? = null
    private var gyroSensor: Sensor? = null
    private var rotationSensor: Sensor? = null

    private val stepListener = object : SensorEventListener {
        override fun onSensorChanged(event: SensorEvent) {
            if (event.sensor.type == Sensor.TYPE_STEP_COUNTER) {
                val stepCount = event.values[0].toLong()
                callback.onStepCount(stepCount)
            }
        }
        override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}
    }

    private val accelListener = object : SensorEventListener {
        override fun onSensorChanged(event: SensorEvent) {
            val magnitude = Math.sqrt(
                event.values[0].toDouble() * event.values[0].toDouble() +
                event.values[1].toDouble() * event.values[1].toDouble() +
                event.values[2].toDouble() * event.values[2].toDouble()
            )
            callback.onAccelerometerMagnitude(magnitude)
        }
        override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}
    }

    private val gyroListener = object : SensorEventListener {
        override fun onSensorChanged(event: SensorEvent) {
            callback.onGyroscope(event.values[0], event.values[1], event.values[2])
        }
        override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}
    }

    private val rotationListener = object : SensorEventListener {
        override fun onSensorChanged(event: SensorEvent) {
            val azimuth = Math.toDegrees(Math.atan2(event.values[1].toDouble(), event.values[0].toDouble())).toFloat()
            callback.onHeading(azimuth)
        }
        override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}
    }

    interface Callback {
        fun onStepCount(totalSteps: Long)
        fun onAccelerometerMagnitude(magnitude: Double)
        fun onGyroscope(x: Float, y: Float, z: Float)
        fun onHeading(azimuthDegrees: Float)
    }

    fun start() {
        stepSensor = sensorManager.getDefaultSensor(Sensor.TYPE_STEP_COUNTER)
        accelSensor = sensorManager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
        gyroSensor = sensorManager.getDefaultSensor(Sensor.TYPE_GYROSCOPE)
        rotationSensor = sensorManager.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR)
        // Let the sensor hub collect events and deliver short batches. The 200 ms
        // motion batch keeps fusion responsive; the absolute step counter can
        // safely arrive less often because missed intervals are represented in
        // its cumulative counter value.
        val canReadSteps = Build.VERSION.SDK_INT < 29 ||
            context.checkSelfPermission(Manifest.permission.ACTIVITY_RECOGNITION) == PackageManager.PERMISSION_GRANTED
        if (canReadSteps) stepSensor?.let { registerBatched(stepListener, it, 1_000_000) }
        accelSensor?.let { registerBatched(accelListener, it, 200_000) }
        gyroSensor?.let { registerBatched(gyroListener, it, 200_000) }
        rotationSensor?.let { registerBatched(rotationListener, it, 500_000) }
    }

    private fun registerBatched(listener: SensorEventListener, sensor: Sensor, maxLatencyUs: Int) {
        sensorManager.registerListener(
            listener,
            sensor,
            SensorManager.SENSOR_DELAY_NORMAL,
            maxLatencyUs,
            handler,
        )
    }

    fun stop() {
        sensorManager.unregisterListener(stepListener)
        sensorManager.unregisterListener(accelListener)
        sensorManager.unregisterListener(gyroListener)
        sensorManager.unregisterListener(rotationListener)
    }
}
