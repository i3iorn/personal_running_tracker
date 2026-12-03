package dev.schrammel.personal_running_tracker.data

import android.app.Application
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertNotNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class AppDatabaseTest {

    private lateinit var db: AppDatabase
    private lateinit var appContext: Application

    @Before
    fun setUp() {
        appContext = ApplicationProvider.getApplicationContext<Application>()
        // Use an in-memory DB builder so tests do not require the SQLCipher native library.
        db = Room.inMemoryDatabaseBuilder(appContext, AppDatabase::class.java).build()
    }

    @Test
    fun `database instance is not null`() {
        assertNotNull(db)
    }

    @Test
    fun `database has all required daos`() {
        assertNotNull(db.runDao())
        assertNotNull(db.gpsDao())
        assertNotNull(db.sensorDao())
        assertNotNull(db.estimatedPositionDao())
        assertNotNull(db.splitDao())
        assertNotNull(db.runDiagnosticDao())
        assertNotNull(db.runStateDao())
        assertNotNull(db.runEventDao())
        assertNotNull(db.personalRecordCacheDao())
    }
}
