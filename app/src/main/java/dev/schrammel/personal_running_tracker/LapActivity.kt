package dev.schrammel.personal_running_tracker
import dev.schrammel.personal_running_tracker.domain.units.fmtUs

import android.os.Bundle
import android.widget.ArrayAdapter
import android.widget.ListView
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import android.app.Application
import dev.schrammel.personal_running_tracker.data.AppDatabase
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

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
        findViewById<android.view.View>(R.id.backButton).setOnClickListener { finish() }
        lapAdapter = ArrayAdapter(this, R.layout.item_lap_text, mutableListOf())
        listView.adapter = lapAdapter
        listView.emptyView = findViewById(R.id.lapEmptyView)

        val runId = intent.getLongExtra(EXTRA_RUN_ID, 0L)
        lapList(runId)
    }

    private fun lapList(runId: Long) {
        val ctx = applicationContext as Application
        lifecycleScope.launch {
            val laps = withContext(Dispatchers.IO) { AppDatabase.getInstance(ctx).lapDao().getLapsForRun(runId) }
            lapAdapter.clear()
            for (lap in laps) {
                val paceStr = if (lap.durationSeconds > 0) {
                    val secPerKm = lap.durationSeconds * 1000.0 / lap.distanceMeters.coerceAtLeast(1.0)
                    fmtUs("%d:%02d", (secPerKm / 60).toInt(), secPerKm.toInt() % 60)
                } else "--"
                val durMin = if (lap.durationSeconds > 0) {
                    "${lap.durationSeconds / 60}m ${lap.durationSeconds % 60}s"
                } else "0s"
                val distanceKm = lap.distanceMeters / 1000.0
                val label = if (lap.isManual) "Manual" else "Auto"
                lapAdapter.add(
                    "Lap #${lap.lapNumber} · $label\n" +
                        "${fmtUs("%.2f", distanceKm)} km · $durMin · $paceStr /km"
                )
            }
            lapAdapter.notifyDataSetChanged()
        }
    }
}
