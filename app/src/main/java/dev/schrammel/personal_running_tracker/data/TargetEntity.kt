package dev.schrammel.personal_running_tracker.data

import androidx.room.Entity
import androidx.room.PrimaryKey

/** A target distance, pace, or duration goal, with a period window. */
@Entity(tableName = "targets")
data class TargetEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val kind: String,           // DISTANCE | PACE | DURATION | RACE
    val targetValue: Double,
    val periodStartMs: Long,
    val periodEndMs: Long,
    val activityType: String? = null,
    val completed: Boolean = false,
    val completedAtMs: Long = 0L
) {
    /** Target value in meters (for DISTANCE kind). */
    fun targetMeters(): Double = when (kind) {
        "DISTANCE" -> targetValue
        else -> 0.0
    }
}
