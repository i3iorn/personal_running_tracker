package dev.schrammel.personal_running_tracker.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query

@Dao
interface RunPhotoDao {
    @Insert
    suspend fun insert(photo: RunPhotoEntity)

    @Query("SELECT * FROM run_photos WHERE runId = :runId ORDER BY timestampMs ASC")
    suspend fun getPhotosForRun(runId: Long): List<RunPhotoEntity>

    @Query("DELETE FROM run_photos WHERE runId = :runId")
    suspend fun deleteForRun(runId: Long)

    @Query("DELETE FROM run_photos")
    suspend fun clear()

    @Query("UPDATE run_photos SET runId = :newRunId WHERE runId = :oldRunId")
    suspend fun updateRunId(oldRunId: Long, newRunId: Long): Int
}
