package dev.schrammel.personal_running_tracker.media

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MediaCommandTest {

    @Test
    fun `play pause follows the current playback state`() {
        assertEquals(MediaCommand.PAUSE, MediaCommand.forPlaybackState(isPlaying = true))
        assertEquals(MediaCommand.PLAY, MediaCommand.forPlaybackState(isPlaying = false))
    }

    @Test
    fun `every command has visible and accessibility labels`() {
        MediaCommand.entries.forEach { command ->
            assertNotEquals("", command.buttonLabel)
            assertNotEquals("", command.accessibilityLabel)
        }
    }

    @Test
    fun `transport commands have distinct labels`() {
        assertEquals(4, MediaCommand.entries.map { it.buttonLabel }.toSet().size)
    }

    @Test
    fun `controls show only when run setting and session are all active`() {
        assertTrue(MediaControlsVisibility.shouldShow(true, true, true))
        assertFalse(MediaControlsVisibility.shouldShow(false, true, true))
        assertFalse(MediaControlsVisibility.shouldShow(true, false, true))
        assertFalse(MediaControlsVisibility.shouldShow(true, true, false))
    }
}
