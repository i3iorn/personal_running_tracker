package dev.schrammel.personal_running_tracker.data

import androidx.room.Entity
import androidx.room.PrimaryKey

/** A target distance goal (e.g., 5 km, 10 km) for the user to track progress toward. */
@Entity(tableName = "targets")
data class TargetEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val distanceMeters: Double,  // Distance in meters
    val description: String = "",  // Optional description
    val createdAt: Long = 0L,
    val updatedAt: Long = 0L
) {
    // Helper to convert to meters for display
    fun distanceKm(): Double = distanceMeters / 1000.0
}