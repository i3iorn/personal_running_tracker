package dev.schrammel.personal_running_tracker

import android.view.LayoutInflater
import android.view.View
import androidx.appcompat.view.ContextThemeWrapper
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class TargetGoalRowLayoutTest {
    private val context = ContextThemeWrapper(
        ApplicationProvider.getApplicationContext<android.content.Context>(),
        R.style.BaseApplicationTheme,
    )

    @Test
    fun `target row exposes an accessible delete action`() {
        val row = LayoutInflater.from(context).inflate(R.layout.item_target, null)
        val delete = row.findViewById<View>(R.id.targetDeleteButton)
        assertEquals("Delete target", delete.contentDescription)
        assertTrue(delete.minimumHeight >= (48 * context.resources.displayMetrics.density).toInt())
    }

    @Test
    fun `goal row exposes an accessible delete action`() {
        val row = LayoutInflater.from(context).inflate(R.layout.item_goal, null)
        val delete = row.findViewById<View>(R.id.goalDeleteButton)
        assertEquals("Delete goal", delete.contentDescription)
        assertTrue(delete.minimumHeight >= (48 * context.resources.displayMetrics.density).toInt())
    }
}
