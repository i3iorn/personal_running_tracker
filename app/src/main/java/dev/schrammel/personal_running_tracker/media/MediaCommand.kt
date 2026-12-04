package dev.schrammel.personal_running_tracker.media

/**
 * A transport action the run screen can send to the active media session.
 * Pure Kotlin so the play/pause decision is unit-testable without Android.
 */
enum class MediaCommand(
    val buttonLabel: String,
    val accessibilityLabel: String,
) {
    PREVIOUS(buttonLabel = "Prev", accessibilityLabel = "Previous track"),
    PLAY(buttonLabel = "Play", accessibilityLabel = "Play"),
    PAUSE(buttonLabel = "Pause", accessibilityLabel = "Pause"),
    NEXT(buttonLabel = "Next", accessibilityLabel = "Next track"),
    ;

    companion object {
        /** Play when paused/idle, pause when a track is already playing. */
        fun forPlaybackState(isPlaying: Boolean): MediaCommand =
            if (isPlaying) PAUSE else PLAY
    }
}

/** Visibility policy kept pure so the three gates are independently tested. */
object MediaControlsVisibility {
    fun shouldShow(isRunActive: Boolean, enabled: Boolean, hasMediaSession: Boolean): Boolean =
        isRunActive && enabled && hasMediaSession
}
