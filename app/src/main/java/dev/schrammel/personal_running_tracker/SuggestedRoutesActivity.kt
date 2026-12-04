package dev.schrammel.personal_running_tracker

import android.os.Bundle
import android.widget.Button
import android.widget.ListView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import dev.schrammel.personal_running_tracker.data.AppDatabase
import dev.schrammel.personal_running_tracker.data.RouteEntity
import dev.schrammel.personal_running_tracker.data.RoutePointEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

class SuggestedRoutesActivity : AppCompatActivity() {

    private lateinit var listView: ListView
    private val runs = mutableListOf<dev.schrammel.personal_running_tracker.data.RunEntity>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_suggested_routes)

        listView = findViewById(R.id.suggestedRoutesList)
        val createButton = findViewById<Button>(R.id.createRouteButton)
        createButton.setOnClickListener {
            val position = listView.getSelectedItemPosition()
            if (position < 0 || position >= runs.size) {
                Toast.makeText(this, "Select a run first", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            val run = runs[position]
            createRouteFromRun(run)
        }

        refreshRuns()
    }

    private fun createRouteFromRun(run: dev.schrammel.personal_running_tracker.data.RunEntity) {
        lifecycleScope.launch(Dispatchers.IO) {
            val db = AppDatabase.getInstance(applicationContext as android.app.Application)
            val routeName = "Route from run ${run.id}"
            val route = RouteEntity(name = routeName, createdAt = System.currentTimeMillis())
            val routeId = db.routeDao().insert(route)
            val gpsPoints = db.gpsDao().getGpsForRun(run.id)
            val pointEntities = gpsPoints.mapIndexed { index, gps ->
                RoutePointEntity(
                    routeId = routeId,
                    sequence = index,
                    latitude = gps.latitude,
                    longitude = gps.longitude
                )
            }
            pointEntities.forEach { db.routePointDao().insert(it) }
            runOnUiThread {
                Toast.makeText(this@SuggestedRoutesActivity, "Route created: $routeName", Toast.LENGTH_LONG).show()
                finish()
            }
        }
    }

    private fun refreshRuns() {
        lifecycleScope.launch(Dispatchers.IO) {
            val db = AppDatabase.getInstance(applicationContext as android.app.Application)
            val allRuns = db.runDao().getAllRuns()
            runs.clear()
            runs.addAll(allRuns)
            runOnUiThread {
                val adapter = android.widget.ArrayAdapter(this@SuggestedRoutesActivity, android.R.layout.simple_list_item_1, runs)
                listView.adapter = adapter
            }
        }
    }
}