package dev.schrammel.personal_running_tracker.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

@Dao
interface RunDao {
    /** REPLACE keeps finish idempotent if a recovered run is finished twice. */
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertRun(run: RunEntity): Long

    @Update
    suspend fun updateRun(run: RunEntity)

    @Query("SELECT * FROM runs ORDER BY startTimestamp DESC")
    fun observeAllRuns(): Flow<List<RunEntity>>

    @Query("SELECT * FROM runs ORDER BY startTimestamp DESC")
    suspend fun getAllRuns(): List<RunEntity>

    @Query("SELECT * FROM runs WHERE id = :id")
    suspend fun getRunById(id: Long): RunEntity?

    @Query("DELETE FROM runs WHERE id = :id")
    suspend fun deleteRun(id: Long)

    @Query("DELETE FROM gps_observations WHERE runId = :runId")
    suspend fun deleteGpsForRun(runId: Long)

    @Query("DELETE FROM laps WHERE runId = :runId")
    suspend fun deleteLapsForRun(runId: Long)

    @Query("DELETE FROM run_splits WHERE runId = :runId")
    suspend fun deleteSplitsForRun(runId: Long)

    @Query("DELETE FROM sensor_observations WHERE runId = :runId")
    suspend fun deleteSensorsForRun(runId: Long)

    @Query("DELETE FROM estimated_positions WHERE runId = :runId")
    suspend fun deleteEstimatedPositionsForRun(runId: Long)

    @Query("DELETE FROM run_diagnostics WHERE runId = :runId")
    suspend fun deleteDiagnosticsForRun(runId: Long)

    @Query("DELETE FROM run_events WHERE runId = :runId")
    suspend fun deleteEventsForRun(runId: Long)

    @Query("DELETE FROM run_photos WHERE runId = :runId")
    suspend fun deletePhotosForRun(runId: Long)

    @Query("DELETE FROM pr_cache")
    suspend fun clearPersonalRecordCache()
}
