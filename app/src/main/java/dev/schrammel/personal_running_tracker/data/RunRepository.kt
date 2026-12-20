package dev.schrammel.personal_running_tracker.data

import android.util.Log
import androidx.room.withTransaction
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.retryWhen
import dev.schrammel.personal_running_tracker.model.RunRecord

class RunRepository(private val db: AppDatabase) {

    /** Live flow of all runs, mapped to domain records. Room handles lifecycle. */
    val allRuns: Flow<List<RunRecord>> = db.runDao().observeAllRuns()
        .map { list -> list.map { it.toRecord() } }
        .catch { error: Throwable ->
            if (error !is CancellationException) {
                Log.e("RunRepository", "Run history stream failed", error)
            }
        }
        .retryWhen { cause: Throwable, _ ->
            if (cause !is CancellationException) {
                delay(1_000L)
                true
            } else {
                false
            }
        }

    suspend fun saveRun(entity: RunEntity) = db.runDao().insertRun(entity)

    suspend fun updateRun(entity: RunEntity) = db.runDao().updateRun(entity)

    suspend fun getRun(id: Long): RunRecord? = db.runDao().getRunById(id)?.toRecord()

    suspend fun deleteRun(id: Long) = db.runDao().deleteRun(id)

    /** Removes a run and all child rows in one transaction. Photo files are deleted by the caller. */
    suspend fun deleteRunCascade(id: Long) = db.withTransaction {
        db.runDao().deleteGpsForRun(id)
        db.runDao().deleteLapsForRun(id)
        db.runDao().deleteSplitsForRun(id)
        db.runDao().deleteSensorsForRun(id)
        db.runDao().deleteEstimatedPositionsForRun(id)
        db.runDao().deleteDiagnosticsForRun(id)
        db.runDao().deleteEventsForRun(id)
        db.runDao().deletePhotosForRun(id)
        db.runDao().deleteRun(id)
        db.runDao().clearPersonalRecordCache()
    }

    suspend fun getGpsForRun(runId: Long) = db.gpsDao().getGpsForRun(runId).map { it.toObservation() }

    suspend fun getSensorsForRun(runId: Long) = db.sensorDao().getSensorsForRun(runId)

    suspend fun getEstimatedPositionsForRun(runId: Long) = db.estimatedPositionDao().getEstimatedPositionsForRun(runId)
}