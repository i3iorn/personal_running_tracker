package dev.schrammel.personal_running_tracker.view

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class BarChartViewTest {

    private val context: Context = ApplicationProvider.getApplicationContext<Application>()

    @Test
    fun `setValues with empty list does not crash`() {
        val view = BarChartView(context)
        view.setValues(emptyList())
    }

    @Test
    fun `setValues with data does not crash`() {
        val view = BarChartView(context)
        view.setValues(listOf(1.0f, 2.0f, 3.0f))
    }
}
