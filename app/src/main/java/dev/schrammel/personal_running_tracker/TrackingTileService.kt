package dev.schrammel.personal_running_tracker

import android.app.PendingIntent
import android.content.Intent
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import dev.schrammel.personal_running_tracker.tracking.TrackingService

/**
 * Quick Settings tile: toggles pause/resume during a run and opens the app to
 * start one. It reads the local widget state mirror, so no new permissions are
 * required beyond the system-bound BIND_QUICK_SETTINGS_TILE declaration.
 */
class TrackingTileService : TileService() {

    override fun onStartListening() {
        super.onStartListening()
        updateTile()
    }

    override fun onClick() {
        super.onClick()
        val state = currentState()
        when (state) {
            "Tracking" -> startService(
                Intent(this, TrackingService::class.java).setAction(TrackingService.ACTION_PAUSE_RUN)
            )
            "Paused" -> startService(
                Intent(this, TrackingService::class.java).setAction(TrackingService.ACTION_RESUME_RUN)
            )
            else -> openApp()
        }
        updateTile()
    }

    private fun currentState(): String =
        getSharedPreferences(TrackingStatusWidget.PREFS, MODE_PRIVATE)
            .getString("state", "Ready") ?: "Ready"

    private fun updateTile() {
        val state = currentState()
        val tile = qsTile ?: return
        tile.label = "Run"
        tile.state = if (state == "Tracking") Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            tile.subtitle = state
        }
        tile.updateTile()
    }

    private fun openApp() {
        val intent = Intent(this, MainActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        if (Build.VERSION.SDK_INT >= 34) {
            val pending = PendingIntent.getActivity(
                this,
                0,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            startActivityAndCollapse(pending)
        } else {
            @Suppress("DEPRECATION")
            startActivityAndCollapse(intent)
        }
    }
}
