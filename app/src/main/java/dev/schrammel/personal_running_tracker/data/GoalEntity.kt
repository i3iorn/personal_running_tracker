package dev.schrammel.personal_running_tracker.data

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "goals")
data class GoalEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val kind: String,
    val period: String,
    val targetValue: Double,
    val startMs: Long,
    val endMs: Long,
    val completed: Boolean = false,
    val completedAtMs: Long = 0L
)