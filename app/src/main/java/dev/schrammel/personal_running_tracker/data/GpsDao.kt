package dev.schrammel.personal_running_tracker.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query

@Dao
interface GpsDao {
    @Insert
    suspend fun insertGps(obs: GpsEntity): Long

    @Query("SELECT * FROM gps_observations WHERE runId = :runId ORDER BY timestamp ASC")
    suspend fun getGpsForRun(runId: Long): List<GpsEntity>

    @Query("SELECT * FROM gps_observations WHERE runId IN (:runIds) ORDER BY runId ASC, timestamp ASC")
    suspend fun getGpsForRuns(runIds: List<Long>): List<GpsEntity>

    @Query("SELECT * FROM gps_observations ORDER BY timestamp ASC")
    suspend fun getAllGps(): List<GpsEntity>

    @Query("UPDATE gps_observations SET runId = :newRunId WHERE runId = :oldRunId")
    suspend fun updateRunId(oldRunId: Long, newRunId: Long): Int
}
