package dev.schrammel.personal_running_tracker.tracking

import android.app.Application
import android.content.Intent
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import dev.schrammel.personal_running_tracker.data.AppDatabase
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class TrackingServiceFinishTest {

    private lateinit var app: Application
    private lateinit var db: AppDatabase

    @Before
    fun setUp() {
        app = ApplicationProvider.getApplicationContext()
        AppDatabase.closeInstance()
        db = AppDatabase.getInstance(app)
    }

    @After
    fun tearDown() {
        AppDatabase.closeInstance()
    }

    @Test
    fun `finishing a run persists it to the database`() = runBlocking {
        val controller = Robolectric.buildService(TrackingService::class.java)
        val service = controller.create().get()

        service.onStartCommand(
            Intent(service, TrackingService::class.java).apply { action = TrackingService.ACTION_START_RUN },
            0, 1,
        )
        service.onStartCommand(
            Intent(service, TrackingService::class.java).apply { action = TrackingService.ACTION_FINISH_RUN },
            0, 2,
        )

        val deadline = System.currentTimeMillis() + 15_000
        var runs = emptyList<dev.schrammel.personal_running_tracker.data.RunEntity>()
        while (System.currentTimeMillis() < deadline) {
            runs = withContext(Dispatchers.IO) { db.runDao().getAllRuns() }
            if (runs.isNotEmpty()) break
            delay(100)
        }
        assertTrue("Expected the finished run to be persisted, found $runs", runs.isNotEmpty())
    }

    @Test
    fun `finishing a run persists even if the service is destroyed immediately`() = runBlocking {
        val controller = Robolectric.buildService(TrackingService::class.java)
        val service = controller.create().get()

        service.onStartCommand(
            Intent(service, TrackingService::class.java).apply { action = TrackingService.ACTION_START_RUN },
            0, 1,
        )
        service.onStartCommand(
            Intent(service, TrackingService::class.java).apply { action = TrackingService.ACTION_FINISH_RUN },
            0, 2,
        )
        // Simulate the service being torn down as soon as stopSelf() takes effect
        // (for example when the activity is not bound while finishing from a notification).
        controller.destroy()

        val deadline = System.currentTimeMillis() + 15_000
        var runs = emptyList<dev.schrammel.personal_running_tracker.data.RunEntity>()
        while (System.currentTimeMillis() < deadline) {
            runs = withContext(Dispatchers.IO) { db.runDao().getAllRuns() }
            if (runs.isNotEmpty()) break
            delay(100)
        }
        assertTrue("Expected the finished run to be persisted, found $runs", runs.isNotEmpty())
    }
}
