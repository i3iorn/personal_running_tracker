package dev.schrammel.personal_running_tracker.data

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.PrimaryKey
import androidx.room.Query

/** A local shoe/gear record. Mileage is derived from linked runs. */
@Entity(tableName = "gear")
data class GearEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val name: String,
    val retireAtMeters: Double = 800_000.0,
    val retired: Boolean = false,
    val createdAt: Long = System.currentTimeMillis(),
)

@Dao
interface GearDao {
    @Insert
    suspend fun insert(gear: GearEntity): Long

    @Query("SELECT * FROM gear ORDER BY name ASC")
    suspend fun getAll(): List<GearEntity>

    @Query("SELECT * FROM gear WHERE id = :id")
    suspend fun getById(id: Long): GearEntity?

    @Query("UPDATE gear SET retired = :retired WHERE id = :id")
    suspend fun setRetired(id: Long, retired: Boolean)

    @Query("DELETE FROM gear WHERE id = :id")
    suspend fun delete(id: Long)
}
