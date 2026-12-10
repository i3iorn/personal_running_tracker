package dev.schrammel.personal_running_tracker.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query

@Dao
interface LapDao {
    @Insert
    suspend fun insert(lap: LapEntity)

    @Query("SELECT * FROM laps WHERE runId = :runId ORDER BY lapNumber ASC")
    suspend fun getLapsForRun(runId: Long): List<LapEntity>

    @Query("SELECT * FROM laps WHERE runId = :runId AND isManual = 1 ORDER BY lapNumber ASC")
    suspend fun getManualLapsForRun(runId: Long): List<LapEntity>

    @Query("DELETE FROM laps")
    suspend fun clear()

    @Query("UPDATE laps SET runId = :newRunId WHERE runId = :oldRunId")
    suspend fun updateRunId(oldRunId: Long, newRunId: Long): Int
}
