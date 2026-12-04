package dev.schrammel.personal_running_tracker.media

import android.content.ComponentName
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.media.session.MediaSession
import android.media.session.MediaSessionManager
import android.provider.Settings
import android.support.v4.media.MediaMetadataCompat
import android.support.v4.media.session.MediaControllerCompat
import android.support.v4.media.session.MediaSessionCompat
import android.support.v4.media.session.PlaybackStateCompat

/** Snapshot of the media app the run screen is controlling. */
data class MediaPlaybackState(
    val hasSession: Boolean = false,
    val isPlaying: Boolean = false,
    val canSkipPrevious: Boolean = false,
    val canSkipNext: Boolean = false,
    val title: String? = null,
    val artist: String? = null,
)

/**
 * Thin wrapper around [MediaControllerCompat] that tracks the single most
 * recent active media session. Everything degrades to "no session" instead of
 * throwing when notification access is missing or a music app disappears.
 */
class MusicController(
    private val context: Context,
    private val onStateChanged: (MediaPlaybackState) -> Unit,
) {
    private val sessionManager =
        context.getSystemService(Context.MEDIA_SESSION_SERVICE) as? MediaSessionManager
    private val listenerComponent =
        ComponentName(context, MediaNotificationListenerService::class.java)
    private val callbackHandler = Handler(Looper.getMainLooper())

    private var controller: MediaControllerCompat? = null
    private var started = false
    private var listenerRegistered = false

    private val controllerCallback = object : MediaControllerCompat.Callback() {
        override fun onPlaybackStateChanged(state: PlaybackStateCompat?) = publish()

        override fun onMetadataChanged(metadata: MediaMetadataCompat?) = publish()

        override fun onSessionDestroyed() {
            controller = null
            publish()
        }
    }

    private val sessionsChanged = MediaSessionManager.OnActiveSessionsChangedListener { sessions ->
        if (started) bindSession(sessions?.firstOrNull()?.sessionToken)
    }

    /** Begins watching for active sessions. Safe to call repeatedly. */
    fun start() {
        if (started) return
        started = true
        val manager = sessionManager
        if (manager == null) {
            publishInactive()
            return
        }
        try {
            manager.addOnActiveSessionsChangedListener(sessionsChanged, listenerComponent, callbackHandler)
            listenerRegistered = true
            bindSession(manager.getActiveSessions(listenerComponent).firstOrNull()?.sessionToken)
        } catch (error: SecurityException) {
            // Notification access not granted: stay silently hidden and retry next time.
            removeSessionListener()
            started = false
            publishInactive()
        } catch (error: RuntimeException) {
            removeSessionListener()
            started = false
            publishInactive()
        }
    }

    /** Stops listening; the current session is released without emitting state. */
    fun stop() {
        if (!started && !listenerRegistered) return
        started = false
        removeSessionListener()
        controller?.let { active -> runCatching { active.unregisterCallback(controllerCallback) } }
        controller = null
    }

    /** Sends a transport command to the active session, ignoring stale sessions. */
    fun dispatch(command: MediaCommand) {
        val controls = controller?.transportControls ?: return
        runCatching {
            when (command) {
                MediaCommand.PREVIOUS -> controls.skipToPrevious()
                MediaCommand.PLAY -> controls.play()
                MediaCommand.PAUSE -> controls.pause()
                MediaCommand.NEXT -> controls.skipToNext()
            }
        }
    }

    /** Emits the current state again, e.g. after returning from Settings. */
    fun refresh() {
        if (!started) return
        val manager = sessionManager ?: return
        try {
            bindSession(manager.getActiveSessions(listenerComponent).firstOrNull()?.sessionToken)
        } catch (error: SecurityException) {
            stopAfterAccessRevoked()
        } catch (error: RuntimeException) {
            stopAfterAccessRevoked()
        }
    }

    private fun bindSession(token: MediaSession.Token?) {
        if (!started) return
        controller?.let { active -> runCatching { active.unregisterCallback(controllerCallback) } }
        controller = null
        if (token == null) {
            publish()
            return
        }
        try {
            val compatToken = MediaSessionCompat.Token.fromToken(token)
            val newController = MediaControllerCompat(context, compatToken)
            newController.registerCallback(controllerCallback, callbackHandler)
            controller = newController
        } catch (error: RuntimeException) {
            controller = null
        }
        publish()
    }

    private fun publishInactive() {
        deliverState(MediaPlaybackState())
    }

    private fun publish() {
        if (!started) return
        val active = controller
        if (active == null) {
            publishInactive()
            return
        }
        val playback = active.playbackState
        val metadata = active.metadata
        val state = MediaPlaybackState(
            hasSession = true,
            isPlaying = playback?.state == PlaybackStateCompat.STATE_PLAYING,
            canSkipPrevious = playback != null &&
                (playback.actions and PlaybackStateCompat.ACTION_SKIP_TO_PREVIOUS) != 0L,
            canSkipNext = playback != null &&
                (playback.actions and PlaybackStateCompat.ACTION_SKIP_TO_NEXT) != 0L,
            title = metadata?.getString(MediaMetadataCompat.METADATA_KEY_TITLE),
            artist = metadata?.getString(MediaMetadataCompat.METADATA_KEY_ARTIST),
        )
        deliverState(state)
    }

    private fun deliverState(state: MediaPlaybackState) {
        if (Looper.myLooper() == Looper.getMainLooper()) onStateChanged(state)
        else callbackHandler.post { onStateChanged(state) }
    }

    private fun removeSessionListener() {
        if (!listenerRegistered) return
        runCatching { sessionManager?.removeOnActiveSessionsChangedListener(sessionsChanged) }
        listenerRegistered = false
    }

    private fun stopAfterAccessRevoked() {
        controller?.let { active -> runCatching { active.unregisterCallback(controllerCallback) } }
        controller = null
        removeSessionListener()
        started = false
        publishInactive()
    }

    companion object {
        /**
         * True when this app is an enabled notification listener, which is what
         * Android requires before it will expose other apps' media sessions.
         */
        fun hasNotificationAccess(context: Context): Boolean {
            val enabled = Settings.Secure.getString(
                context.contentResolver,
                "enabled_notification_listeners",
            ) ?: return false
            val expected = ComponentName(context, MediaNotificationListenerService::class.java)
            return enabled.split(':')
                .mapNotNull { ComponentName.unflattenFromString(it) }
                .any { it == expected }
        }
    }
}
