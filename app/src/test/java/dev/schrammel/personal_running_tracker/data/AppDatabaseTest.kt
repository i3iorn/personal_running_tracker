package dev.schrammel.personal_running_tracker.data

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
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
        db = AppDatabase.getInstance(appContext)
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