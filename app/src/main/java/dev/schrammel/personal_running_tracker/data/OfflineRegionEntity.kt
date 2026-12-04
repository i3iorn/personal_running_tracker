package dev.schrammel.personal_running_tracker.data

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/** A MapLibre offline region, mirrored locally so the app can list and manage downloads. */
@Entity(
    tableName = "offline_regions",
    indices = [Index(value = ["regionId"], unique = true)],
)
data class OfflineRegionEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    /** MapLibre's offline region id, used as the handle for status/delete calls. */
    val regionId: Long,
    val name: String,
    val styleUrl: String,
    val minLatitude: Double,
    val minLongitude: Double,
    val maxLatitude: Double,
    val maxLongitude: Double,
    val minZoom: Double,
    val maxZoom: Double,
    val createdAt: Long,
    val completedResourceCount: Long = 0L,
    val requiredResourceCount: Long = 0L,
    val completedResourceSizeBytes: Long = 0L,
    val isComplete: Boolean = false,
    val lastError: String? = null,
)
