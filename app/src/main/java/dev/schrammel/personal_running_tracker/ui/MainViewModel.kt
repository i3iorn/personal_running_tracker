package dev.schrammel.personal_running_tracker.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.LiveData
import androidx.lifecycle.MutableLiveData
import androidx.lifecycle.asLiveData
import androidx.lifecycle.switchMap
import androidx.lifecycle.map
import androidx.lifecycle.viewModelScope
import dev.schrammel.personal_running_tracker.HistoryAdapter
import dev.schrammel.personal_running_tracker.data.AppDatabase
import dev.schrammel.personal_running_tracker.data.RunRepository
import dev.schrammel.personal_running_tracker.domain.units.Units
import dev.schrammel.personal_running_tracker.model.RunRecord
import dev.schrammel.personal_running_tracker.settings.TrackingPreferences
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainViewModel(application: Application) : AndroidViewModel(application) {

    private val database = AppDatabase.getInstance(application)
    private val repository = RunRepository(database)
    private val prefs = TrackingPreferences(application)

    /** Filter for history list: null = all time, otherwise days back */
    private val _filterDays = MutableLiveData<Int?>()
    val filterDays: LiveData<Int?> = _filterDays

    /** All runs from database as LiveData */
    val allRunsLive: LiveData<List<RunRecord>> = repository.allRuns
        .distinctUntilChanged()
        .asLiveData(viewModelScope.coroutineContext)

    /** Filtered runs for display */
    val displayedRuns: LiveData<List<RunRecord>> = _filterDays.switchMap { days ->
        allRunsLive.map { runs ->
            runs.filter { run ->
                days == null ||
                    run.startTimestamp >= System.currentTimeMillis() - days * 86_400_000L
            }
        }
    }

    /** Empty state text for history list */
    val emptyStateText: LiveData<String> = allRunsLive.map { runs ->
        if (runs.isEmpty())
            "No runs yet — hit Start Run to record your first one."
        else "No runs in this period."
    }

    /** Whether empty state should be visible */
    val isEmptyStateVisible: LiveData<Boolean> = displayedRuns.map { it.isEmpty() }

    /** Formatted rows for history adapter */
    val historyRows: LiveData<List<HistoryAdapter.Row>> = displayedRuns.map { runs ->
        val fmt = java.text.SimpleDateFormat("MMM d HH:mm", java.util.Locale.US)
        runs.map { run ->
            val name = run.notes.lineSequence().firstOrNull { it.isNotBlank() }?.take(30)
                ?: "Run ${run.id}"
            HistoryAdapter.Row(
                runId = run.id,
                title = name,
                subtitle = Units.formatLocale("%s  •  %.2f %s  •  %s",
                    fmt.format(java.util.Date(run.startTimestamp)),
                    Units.distance(run.distanceMeters, prefs.distanceUnit.name),
                    Units.distanceLabel(prefs.distanceUnit.name),
                    Units.durationText(run.elapsedDurationSeconds),
                ),
            )
        }
    }

    fun setFilterDays(days: Int?) {
        _filterDays.value = days
    }

    fun deleteRun(runId: Long) {
        viewModelScope.launch(Dispatchers.IO) {
            repository.deleteRun(runId)
        }
    }
}