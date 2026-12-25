package dev.schrammel.personal_running_tracker.domain

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.os.Build
import dev.schrammel.personal_running_tracker.data.RunEntity
import dev.schrammel.personal_running_tracker.domain.units.Units
import dev.schrammel.personal_running_tracker.settings.TrackingPreferences

object PersonalBestTracker {

    fun bucketForDistanceMeters(distanceMeters: Double): String {
        return when {
            distanceMeters >= 5_000.0 && distanceMeters < 10_000.0 -> "5k"
            distanceMeters >= 10_000.0 && distanceMeters < 21_000.0 -> "10k"
            distanceMeters >= 21_000.0 && distanceMeters < 42_000.0 -> "half-marathon"
            else -> "marathon"
        }
    }

    /** True when the given run is a new personal best for its distance bucket. */
    fun isNewPersonalBest(run: RunEntity, allRuns: List<RunEntity>): Boolean {
        val candidates = allRuns.filter { it.distanceMeters >= run.distanceMeters }
        if (candidates.isEmpty()) return true
        val best = candidates.minOf { it.elapsedDurationSeconds }
        return run.elapsedDurationSeconds < best
    }

    /** Show a notification when a new personal best is achieved. */
    fun notifyNewPersonalBest(run: RunEntity, context: Context) {
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val channelId = "pb_notification"
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                channelId,
                "Personal Best Notifications",
                android.app.NotificationManager.IMPORTANCE_DEFAULT
            )
            manager.createNotificationChannel(channel)
        }
        val prefs = TrackingPreferences(context)
        val notification = Notification.Builder(context, channelId)
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle("New Personal Best!")
            .setContentText(
                "New ${bucketForDistanceMeters(run.distanceMeters)} personal best: " +
                    Units.formatLocale(
                        "%.2f %s",
                        Units.distance(run.distanceMeters, prefs.distanceUnit.name),
                        Units.distanceLabel(prefs.distanceUnit.name),
                    ) + ", " +
                    Units.elapsedText(run.elapsedDurationSeconds)
            )
            .setPriority(Notification.PRIORITY_DEFAULT)
            .setAutoCancel(true)
            .build()
        manager.notify(run.id.toInt(), notification)
    }
}
