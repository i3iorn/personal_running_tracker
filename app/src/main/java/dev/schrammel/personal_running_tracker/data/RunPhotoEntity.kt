package dev.schrammel.personal_running_tracker.data

import androidx.room.Entity
import androidx.room.PrimaryKey

/** A photo captured during a run, stored in app-private storage. */
@Entity(tableName = "run_photos")
data class RunPhotoEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val runId: Long,
    val filePath: String,
    val timestampMs: Long,
    val caption: String? = null
)
