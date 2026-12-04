package dev.schrammel.personal_running_tracker.data

import androidx.room.Entity
import androidx.room.PrimaryKey

/** A user-saved emergency contact (location shared with these contacts only). */
@Entity(tableName = "safety_contacts")
data class SafetyContactEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val phone: String,
    val email: String
)
