package dev.schrammel.personal_running_tracker.media

import android.app.Application
import android.content.ComponentName
import android.provider.Settings
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class MusicControllerTest {

    private val context = ApplicationProvider.getApplicationContext<Application>()
    private val component = ComponentName(context, MediaNotificationListenerService::class.java)

    @Test
    fun `notification access is false until this listener is enabled`() {
        Settings.Secure.putString(
            context.contentResolver,
            "enabled_notification_listeners",
            null,
        )
        assertFalse(MusicController.hasNotificationAccess(context))

        Settings.Secure.putString(
            context.contentResolver,
            "enabled_notification_listeners",
            "com.example.other/com.example.other.Listener",
        )
        assertFalse(MusicController.hasNotificationAccess(context))

        Settings.Secure.putString(
            context.contentResolver,
            "enabled_notification_listeners",
            "com.example.other/com.example.other.Listener:${component.flattenToString()}",
        )
        assertTrue(MusicController.hasNotificationAccess(context))
    }

    @Test
    fun `start without a session degrades to inactive`() {
        Settings.Secure.putString(
            context.contentResolver,
            "enabled_notification_listeners",
            null,
        )
        val states = mutableListOf<MediaPlaybackState>()
        val controller = MusicController(context) { states += it }

        controller.start()
        controller.dispatch(MediaCommand.PLAY)
        controller.refresh()
        controller.stop()

        assertTrue(states.isNotEmpty())
        assertFalse(states.last().hasSession)
    }
}
