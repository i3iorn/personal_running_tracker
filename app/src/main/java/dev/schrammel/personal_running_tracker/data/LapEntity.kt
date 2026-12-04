package dev.schrammel.personal_running_tracker.data

import androidx.room.Entity
import androidx.room.PrimaryKey

/** A lap: manual lap (button) or automatic lap (auto-lap distance crossing). */
@Entity(tableName = "laps")
data class LapEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val runId: Long,
    val lapNumber: Int,
    val startTimestamp: Long,
    val endTimestamp: Long,
    val distanceMeters: Double,
    val durationSeconds: Long,
    val avgPace: Double,
    val avgSpeed: Double,
    val isManual: Boolean
) {
    fun isAuto(): Boolean = !isManual
}
