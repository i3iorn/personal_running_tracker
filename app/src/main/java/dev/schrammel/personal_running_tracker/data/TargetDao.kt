package dev.schrammel.personal_running_tracker.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query

@Dao
interface TargetDao {
    @Insert
    suspend fun insert(target: TargetEntity): Long

    @Insert
    suspend fun insertAll(targets: List<TargetEntity>)

    @Query("SELECT * FROM targets ORDER BY distanceMeters ASC")
    suspend fun getAll(): List<TargetEntity>

    @Query("SELECT * FROM targets WHERE id = :id")
    suspend fun getById(id: Long): TargetEntity?

    @androidx.room.Insert(onConflict = androidx.room.OnConflictStrategy.REPLACE)
    suspend fun upsert(target: TargetEntity)

    @Query("DELETE FROM targets WHERE id = :id")
    suspend fun delete(id: Long)

    @Query("DELETE FROM targets")
    suspend fun clear()
}