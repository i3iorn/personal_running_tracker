package dev.schrammel.personal_running_tracker

import android.os.Bundle
import android.widget.ArrayAdapter
import android.widget.ListView
import androidx.appcompat.app.AppCompatActivity
import android.app.Application
import dev.schrammel.personal_running_tracker.data.AppDatabase
import dev.schrammel.personal_running_tracker.data.LapEntity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

class LapActivity : AppCompatActivity() {

    companion object {
        const val EXTRA_RUN_ID = "run_id"
    }

    private lateinit var listView: ListView
    private lateinit var lapAdapter: ArrayAdapter<String>

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_lap)

        listView = findViewById(R.id.lapListView)
        lapAdapter = ArrayAdapter(this, android.R.layout.simple_list_item_1, emptyList())
        listView.adapter = lapAdapter

        val runId = intent.getLongExtra(EXTRA_RUN_ID, 0L)
        lapList(runId)
    }

    private fun lapList(runId: Long) {
        val ctx = applicationContext as Application
        CoroutineScope(Dispatchers.IO).launch {
            val laps = AppDatabase.getInstance(ctx).lapDao().getLapsForRun(runId)
            if (laps.isEmpty()) {
                lapAdapter.add("No laps recorded for this run")
            } else {
                for (lap in laps) {
                    val paceStr = if (lap.durationSeconds > 0) {
                        String.format("%.1f", (lap.distanceMeters / lap.durationSeconds) * 3600.0)
                    } else "—"
                    val durMin = if (lap.durationSeconds > 0) {
                        "${lap.durationSeconds / 60}m ${lap.durationSeconds % 60}s"
                    } else "0s"
                    lapAdapter.add("Lap #${lap.lapNumber}: ${String.format("%.2f", lap.distanceMeters)} km | $durMin | Pace ${paceStr} s/km")
                }
            }
        }
    }
}