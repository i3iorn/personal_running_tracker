package dev.schrammel.personal_running_tracker.data

import android.app.Application
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class RunRepositoryFlowTest {

    private lateinit var db: AppDatabase
    private lateinit var repository: RunRepository

    @Before
    fun setUp() {
        val appContext = ApplicationProvider.getApplicationContext<Application>()
        db = Room.inMemoryDatabaseBuilder(appContext, AppDatabase::class.java).build()
        repository = RunRepository(db, CoroutineScope(Dispatchers.Default + SupervisorJob()))
    }

    private fun sampleRun(): RunEntity = RunEntity(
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
        notes = "",
        createdAt = 1L,
        modifiedAt = 2L,
    )

    @Test
    fun `allRuns emits a saved run`() = runBlocking {
        repository.saveRun(sampleRun())
        val runs = withTimeout(5_000) {
            var current = repository.allRuns.value
            while (current.isEmpty()) {
                delay(50)
                current = repository.allRuns.value
            }
            current
        }
        assertEquals(1, runs.size)
    }

    @Test
    fun `allRuns emits a directly inserted run`() = runBlocking {
        db.runDao().insertRun(sampleRun())
        val runs = withTimeout(5_000) {
            var current = repository.allRuns.value
            while (current.isEmpty()) {
                delay(50)
                current = repository.allRuns.value
            }
            current
        }
        assertEquals(1, runs.size)
    }
}
