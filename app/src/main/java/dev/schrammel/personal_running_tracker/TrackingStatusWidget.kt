package dev.schrammel.personal_running_tracker

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.view.View
import android.widget.RemoteViews
import dev.schrammel.personal_running_tracker.domain.units.Units
import dev.schrammel.personal_running_tracker.settings.TrackingPreferences
import dev.schrammel.personal_running_tracker.tracking.TrackingService

/** Local home-screen summary of the active tracker state, with pause/resume and lap controls. */
class TrackingStatusWidget : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        updateAll(context, manager, ids)
    }

    companion object {
        const val PREFS = "tracking_widget_status"

        fun publish(context: Context, state: String, elapsedMs: Long, distanceMeters: Double) {
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                .putString("state", state)
                .putLong("elapsed", elapsedMs)
                .putFloat("distance", distanceMeters.toFloat())
                .apply()
            val manager = AppWidgetManager.getInstance(context)
            val ids = manager.getAppWidgetIds(ComponentName(context, TrackingStatusWidget::class.java))
            updateAll(context, manager, ids)
            runCatching {
                android.service.quicksettings.TileService.requestListeningState(
                    context,
                    ComponentName(context, TrackingTileService::class.java),
                )
            }
        }

        private fun updateAll(context: Context, manager: AppWidgetManager, ids: IntArray) {
            val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            val state = prefs.getString("state", "Ready") ?: "Ready"
            val elapsed = prefs.getLong("elapsed", 0L)
            val distance = prefs.getFloat("distance", 0f).toDouble()
            val units = TrackingPreferences(context).distanceUnit.name
            val openIntent = PendingIntent.getActivity(
                context,
                0,
                Intent(context, MainActivity::class.java),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            val toggleAction = if (state == "Paused") {
                TrackingService.ACTION_RESUME_RUN
            } else {
                TrackingService.ACTION_PAUSE_RUN
            }
            val toggleIntent = PendingIntent.getService(
                context,
                1,
                Intent(context, TrackingService::class.java).setAction(toggleAction),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            val lapIntent = PendingIntent.getService(
                context,
                2,
                Intent(context, TrackingService::class.java).setAction(TrackingService.ACTION_LAP),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            val views = RemoteViews(context.packageName, R.layout.widget_tracking_status).apply {
                setTextViewText(R.id.widgetState, state)
                setTextViewText(R.id.widgetElapsed, formatElapsed(elapsed))
                setTextViewText(
                    R.id.widgetDistance,
                    Units.formatLocale(
                        "%.2f %s",
                        Units.distance(distance, units),
                        Units.distanceLabel(units),
                    ),
                )
                setOnClickPendingIntent(R.id.widgetOpenButton, openIntent)
                setOnClickPendingIntent(R.id.widgetRoot, openIntent)
                if (state == "Tracking" || state == "Paused") {
                    setViewVisibility(R.id.widgetActionRow, View.VISIBLE)
                    setTextViewText(R.id.widgetToggleButton, if (state == "Paused") "Resume" else "Pause")
                    setOnClickPendingIntent(R.id.widgetToggleButton, toggleIntent)
                    if (state == "Tracking") {
                        setViewVisibility(R.id.widgetLapButton, View.VISIBLE)
                        setOnClickPendingIntent(R.id.widgetLapButton, lapIntent)
                    } else {
                        setViewVisibility(R.id.widgetLapButton, View.GONE)
                    }
                } else {
                    setViewVisibility(R.id.widgetActionRow, View.GONE)
                }
            }
            ids.forEach { id -> manager.updateAppWidget(id, views) }
        }

        private fun formatElapsed(ms: Long): String {
            val totalSeconds = (ms / 1000L).coerceAtLeast(0L)
            return Units.formatLocale(
                "%02d:%02d",
                totalSeconds / 60L,
                totalSeconds % 60L,
            )
        }
    }
}
