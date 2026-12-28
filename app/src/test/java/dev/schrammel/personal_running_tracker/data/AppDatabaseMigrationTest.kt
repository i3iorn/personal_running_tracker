package dev.schrammel.personal_running_tracker.data

import android.app.Application
import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class AppDatabaseMigrationTest {
    private companion object {
        const val DATABASE_NAME = "personal_running_tracker.db"
    }

    private lateinit var context: Application

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        AppDatabase.closeInstance()
        context.deleteDatabase(DATABASE_NAME)
    }

    @After
    fun tearDown() {
        AppDatabase.closeInstance()
        context.deleteDatabase(DATABASE_NAME)
    }

    @Test
    fun `migration from version 10 preserves feel rating`() = runBlocking {
        val initial = Room.databaseBuilder(context, AppDatabase::class.java, DATABASE_NAME).build()
        val runId = initial.runDao().insertRun(
            RunEntity(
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
                createdAt = 1L,
                modifiedAt = 2L,
                feelRating = 5,
            ),
        )
        initial.close()

        val raw = SQLiteDatabase.openDatabase(
            context.getDatabasePath(DATABASE_NAME).absolutePath,
            null,
            SQLiteDatabase.OPEN_READWRITE,
        )
        raw.execSQL("PRAGMA user_version = 10")
        raw.close()

        val migrated = AppDatabase.getInstance(context)
        val restored = migrated.runDao().getRunById(runId)

        assertEquals(5, restored?.feelRating)
    }
}
