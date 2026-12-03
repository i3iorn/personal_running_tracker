package dev.schrammel.personal_running_tracker

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.widget.RemoteViews
import dev.schrammel.personal_running_tracker.domain.units.Units
import dev.schrammel.personal_running_tracker.settings.TrackingPreferences

/** Local home-screen summary of the active tracker state. */
class TrackingStatusWidget : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        updateAll(context, manager, ids)
    }

    companion object {
        private const val PREFS = "tracking_widget_status"

        fun publish(context: Context, state: String, elapsedMs: Long, distanceMeters: Double) {
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                .putString("state", state)
                .putLong("elapsed", elapsedMs)
                .putFloat("distance", distanceMeters.toFloat())
                .apply()
            val manager = AppWidgetManager.getInstance(context)
            val ids = manager.getAppWidgetIds(ComponentName(context, TrackingStatusWidget::class.java))
            updateAll(context, manager, ids)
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
            val views = RemoteViews(context.packageName, R.layout.widget_tracking_status).apply {
                setTextViewText(R.id.widgetState, state)
                setTextViewText(R.id.widgetElapsed, formatElapsed(elapsed))
                setTextViewText(R.id.widgetDistance, "%.2f %s".format(
                    Units.distance(distance, units), Units.distanceLabel(units),
                ))
                setOnClickPendingIntent(R.id.widgetOpenButton, openIntent)
                setOnClickPendingIntent(R.id.widgetRoot, openIntent)
            }
            ids.forEach { id -> manager.updateAppWidget(id, views) }
        }

        private fun formatElapsed(ms: Long): String = Units.formatLocale("%02d:%02d", ms / 60_000L, ms / 1000L % 60L)
    }
}
