package dev.schrammel.personal_running_tracker.media

import android.service.notification.NotificationListenerService

/**
 * Exists only so Android will let this app query the active media session when
 * the user grants notification access. Notification content is never read,
 * stored, or forwarded; the app only asks MediaSessionManager for sessions.
 */
class MediaNotificationListenerService : NotificationListenerService()
