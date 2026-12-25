package dev.schrammel.personal_running_tracker
import dev.schrammel.personal_running_tracker.domain.units.Units
import dev.schrammel.personal_running_tracker.settings.TrackingPreferences

import android.os.Bundle
import android.widget.ArrayAdapter
import android.widget.ListView
import androidx.lifecycle.lifecycleScope
import android.app.Application
import dev.schrammel.personal_running_tracker.data.AppDatabase
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class LapActivity : AppLockActivity() {

    companion object {
        const val EXTRA_RUN_ID = "run_id"
    }

    private lateinit var listView: ListView
    private lateinit var lapAdapter: ArrayAdapter<String>

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_lap)

        listView = findViewById(R.id.lapListView)
        findViewById<android.view.View>(R.id.backButton).setOnClickListener { finish() }
        lapAdapter = ArrayAdapter(this, R.layout.item_lap_text, mutableListOf())
        listView.adapter = lapAdapter
        listView.emptyView = findViewById(R.id.lapEmptyView)

        val runId = intent.getLongExtra(EXTRA_RUN_ID, 0L)
        lapList(runId)
    }

    private fun lapList(runId: Long) {
        val ctx = applicationContext as Application
        val prefs = TrackingPreferences(this)
        lifecycleScope.launch {
            val laps = withContext(Dispatchers.IO) { AppDatabase.getInstance(ctx).lapDao().getLapsForRun(runId) }
            lapAdapter.clear()
            for (lap in laps) {
                val hasPace = lap.distanceMeters > 0.0 && lap.durationSeconds > 0
                val paceText = if (hasPace) {
                    val secondsPerMeter = lap.durationSeconds.toDouble() / lap.distanceMeters
                    Units.paceText(secondsPerMeter, prefs.paceUnit.name) + " " + Units.paceLabel(prefs.paceUnit.name)
                } else "Pace --"
                val distanceText = Units.formatLocale(
                    "%.2f %s",
                    Units.distance(lap.distanceMeters, prefs.distanceUnit.name),
                    Units.distanceLabel(prefs.distanceUnit.name),
                )
                val durationText = Units.elapsedText(lap.durationSeconds)
                val label = if (lap.isManual) "Manual" else "Auto"
                lapAdapter.add(
                    "Lap #${lap.lapNumber} · $label\n" +
                        "$distanceText · $durationText · $paceText"
                )
            }
            lapAdapter.notifyDataSetChanged()
        }
    }
}
