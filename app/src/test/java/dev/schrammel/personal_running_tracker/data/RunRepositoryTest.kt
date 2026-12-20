package dev.schrammel.personal_running_tracker.data

import android.app.Application
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class RunRepositoryTest {

    private lateinit var db: AppDatabase
    private lateinit var repository: RunRepository

    @Before
    fun setUp() {
        val appContext = ApplicationProvider.getApplicationContext<Application>()
        db = Room.inMemoryDatabaseBuilder(appContext, AppDatabase::class.java).build()
        repository = RunRepository(db)
    }

    private fun sampleRun(notes: String? = null): RunEntity = RunEntity(
        id = 0L,
        startTimestamp = 1_700_000_000_000L,
        endTimestamp = 1_700_000_060_000L,
        elapsedDurationSeconds = 60,
        movingDurationSeconds = 55,
        pausedDurationSeconds = 5,
        distanceMeters = 250.0,
        originalDistanceMeters = 200.0,
        averagePaceSecondsPerMeter = 0.24,
        averageSpeedMetersPerSecond = 4.16,
        elevationGainMeters = 12.0,
        elevationLossMeters = 3.0,
        stepCount = 320,
        trackingProfile = "Balanced",
        trackingAlgorithmVersion = "1.0.0",
        notes = notes ?: "",
        createdAt = 1L,
        modifiedAt = 2L,
    )

    @Test
    fun `save and get run returns inserted run`() = runBlocking {
        val insertedId = db.runDao().insertRun(sampleRun(notes = "Morning run"))
        assertNotNull(insertedId)
        val record = db.runDao().getRunById(insertedId)!!
        assertEquals(insertedId, record.id)
        assertEquals("Morning run", record.notes)
        assertEquals(250.0, record.distanceMeters, 0.001)

        val repoRecord = repository.getRun(insertedId)
        assertNotNull(repoRecord)
        assertEquals(insertedId, repoRecord!!.id)
        assertEquals("Morning run", repoRecord.notes)
    }

    @Test
    fun `delete run removes it`() = runBlocking {
        val insertedId = db.runDao().insertRun(sampleRun())
        db.runDao().deleteRun(insertedId)
        assertNull(db.runDao().getRunById(insertedId))
    }

    @Test
    fun `deleteRunCascade removes child rows`() = runBlocking {
        val runId = db.runDao().insertRun(sampleRun())
        db.gpsDao().insertGps(GpsEntity(
            runId = runId, timestamp = 1_700_000_000_000L,
            latitude = 47.0, longitude = 11.0, altitudeMeters = 500.0,
            horizontalAccuracyMeters = 5f, verticalAccuracyMeters = 0f,
            speedMetersPerSecond = 3f, bearingDegrees = 0f, provider = "gps", measurementQuality = 1,
        ))
        db.splitDao().insertSplits(listOf(
            SplitEntity(runId = runId, splitNumber = 1, distanceMeters = 1000.0,
                durationSeconds = 360, averagePaceSecondsPerMeter = 144.0,
                averageSpeedMetersPerSecond = 2.78, elevationChangeMeters = 0.0),
        ))
        repository.deleteRunCascade(runId)
        assertNull(db.runDao().getRunById(runId))
        assertEquals(0, db.gpsDao().getGpsForRun(runId).size)
        assertEquals(0, db.splitDao().getSplitsForRun(runId).size)
    }

    @Test
    fun `insert and get gps observations for a run`() = runBlocking {
        val runId = db.runDao().insertRun(sampleRun())

        db.gpsDao().insertGps(GpsEntity(
            runId = runId, timestamp = 1_700_000_000_000L,
            latitude = 47.0, longitude = 11.0, altitudeMeters = 500.0,
            horizontalAccuracyMeters = 5f, verticalAccuracyMeters = 0f,
            speedMetersPerSecond = 3f, bearingDegrees = 0f, provider = "gps", measurementQuality = 1,
        ))
        db.gpsDao().insertGps(GpsEntity(
            runId = runId, timestamp = 1_700_000_030_000L,
            latitude = 47.001, longitude = 11.001, altitudeMeters = 500.0,
            horizontalAccuracyMeters = 5f, verticalAccuracyMeters = 0f,
            speedMetersPerSecond = 3f, bearingDegrees = 0f, provider = "gps", measurementQuality = 1,
        ))

        val obs = db.gpsDao().getGpsForRun(runId)
        assertEquals(2, obs.size)
        assertEquals(1_700_000_000_000L, obs[0].timestamp)
        assertEquals(1_700_000_030_000L, obs[1].timestamp)
    }

    @Test
    fun `insert and get split entities for a run`() = runBlocking {
        val runId = db.runDao().insertRun(sampleRun())

        db.splitDao().insertSplits(listOf(
            SplitEntity(runId = runId, splitNumber = 1, distanceMeters = 1000.0,
                durationSeconds = 360, averagePaceSecondsPerMeter = 144.0,
                averageSpeedMetersPerSecond = 2.78, elevationChangeMeters = 0.0),
            SplitEntity(runId = runId, splitNumber = 2, distanceMeters = 1000.0,
                durationSeconds = 400, averagePaceSecondsPerMeter = 160.0,
                averageSpeedMetersPerSecond = 2.5, elevationChangeMeters = 10.0),
        ))

        val splits = db.splitDao().getSplitsForRun(runId)
        assertEquals(2, splits.size)
        assertEquals(1, splits[0].splitNumber)
        assertEquals(2, splits[1].splitNumber)
    }

    @Test
    fun `insert and get sensor entities for a run`() = runBlocking {
        val runId = db.runDao().insertRun(sampleRun())

        db.sensorDao().insertSensor(SensorEntity(
            runId = runId, timestampMs = 1_700_000_000_000L,
            sensorType = "accelerometer", values = "1.0,2.0,3.0", accuracy = 3,
        ))

        val sensors = db.sensorDao().getSensorsForRun(runId)
        assertEquals(1, sensors.size)
        assertEquals("accelerometer", sensors[0].sensorType)
    }
}