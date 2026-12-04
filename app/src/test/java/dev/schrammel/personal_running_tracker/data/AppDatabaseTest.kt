package dev.schrammel.personal_running_tracker.data

import android.app.Application
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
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
        assertNotNull(db.offlineRegionDao())
    }

    @Test
    fun `offline region dao upserts and deletes by region id`() = runBlocking {
        val dao = db.offlineRegionDao()
        val region = OfflineRegionEntity(
            regionId = 42L,
            name = "Home",
            styleUrl = "https://example.com/style.json",
            minLatitude = 52.4,
            minLongitude = 13.3,
            maxLatitude = 52.6,
            maxLongitude = 13.5,
            minZoom = 10.0,
            maxZoom = 15.0,
            createdAt = 1L,
        )

        dao.upsert(region)
        assertEquals("Home", dao.getByRegionId(42L)?.name)

        dao.upsert(region.copy(name = "Home updated"))
        assertEquals("Home updated", dao.getByRegionId(42L)?.name)
        assertEquals(1, dao.getAll().size)

        dao.deleteByRegionId(42L)
        assertNull(dao.getByRegionId(42L))
    }
}
