package dev.schrammel.personal_running_tracker.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query

@Dao
interface OfflineRegionDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(region: OfflineRegionEntity): Long

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(regions: List<OfflineRegionEntity>)

    @Query("SELECT * FROM offline_regions ORDER BY createdAt DESC")
    suspend fun getAll(): List<OfflineRegionEntity>

    @Query("SELECT * FROM offline_regions WHERE regionId = :regionId")
    suspend fun getByRegionId(regionId: Long): OfflineRegionEntity?

    @Query("DELETE FROM offline_regions WHERE regionId = :regionId")
    suspend fun deleteByRegionId(regionId: Long)

    @Query("DELETE FROM offline_regions")
    suspend fun clear()
}
