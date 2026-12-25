package dev.schrammel.personal_running_tracker

import android.app.Application
import android.content.Intent
import android.os.Bundle
import android.widget.ArrayAdapter
import android.widget.ListView
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.lifecycle.lifecycleScope
import androidx.room.withTransaction
import dev.schrammel.personal_running_tracker.data.AppDatabase
import dev.schrammel.personal_running_tracker.data.GpsEntity
import dev.schrammel.personal_running_tracker.data.RouteEntity
import dev.schrammel.personal_running_tracker.data.RoutePointEntity
import dev.schrammel.personal_running_tracker.domain.route.RoutePoint
import dev.schrammel.personal_running_tracker.domain.route.RouteRun
import dev.schrammel.personal_running_tracker.domain.route.RouteSuggester
import dev.schrammel.personal_running_tracker.domain.route.RouteSuggestion
import dev.schrammel.personal_running_tracker.domain.units.Units
import dev.schrammel.personal_running_tracker.settings.TrackingPreferences
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Local-only route suggestions. Recent outdoor runs are grouped by where they
 * started; each group shows how often it occurs, the usual distance and the
 * overall heading. Tapping a suggestion can turn the most typical run into a
 * saved route.
 */
class SuggestedRoutesActivity : AppLockActivity() {

    private lateinit var listView: ListView
    private lateinit var statusText: TextView
    private lateinit var adapter: ArrayAdapter<String>

    private val suggestions = mutableListOf<RouteSuggestion>()
    private val prefs by lazy { TrackingPreferences(this) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_suggested_routes)
        findViewById<android.view.View>(R.id.backButton).setOnClickListener { finish() }

        listView = findViewById(R.id.suggestedRoutesList)
        statusText = findViewById(R.id.suggestionStatus)
        adapter = ArrayAdapter(this, android.R.layout.simple_list_item_1, mutableListOf())
        listView.adapter = adapter
        listView.setOnItemClickListener { _, _, position, _ ->
            suggestions.getOrNull(position)?.let { showSuggestion(it) }
        }
    }

    override fun onResume() {
        super.onResume()
        refreshSuggestions()
    }

    private fun refreshSuggestions() {
        statusText.text = "Finding places you run from most often…"
        lifecycleScope.launch {
            val db = AppDatabase.getInstance(applicationContext as Application)
            val now = System.currentTimeMillis()
            val cutoff = now - prefs.routeSuggestionRecentDays * DAY_MILLIS
            val recentRuns = withContext(Dispatchers.IO) {
                db.runDao().getAllRuns().filter {
                    it.startTimestamp >= cutoff &&
                        it.distanceMeters > 0.0 &&
                        it.activityType == "OUTDOOR_RUN"
                }
            }
            val gpsByRun = if (recentRuns.isEmpty()) {
                emptyMap()
            } else {
                withContext(Dispatchers.IO) { loadGps(db, recentRuns.map { it.id }) }
            }
            val routeRuns = recentRuns.mapNotNull { run ->
                val points = gpsByRun[run.id]?.map { RoutePoint(it.latitude, it.longitude) }
                    ?: return@mapNotNull null
                if (points.size < 2) null else RouteRun(
                    runId = run.id,
                    startTimestampMs = run.startTimestamp,
                    distanceMeters = run.distanceMeters,
                    points = points,
                )
            }
            val computed = withContext(Dispatchers.Default) {
                RouteSuggester.suggest(
                    runs = routeRuns,
                    clusterRadiusMeters = prefs.routeSuggestionClusterRadiusMeters.toDouble(),
                    maxSuggestions = 6,
                )
            }
            suggestions.clear()
            suggestions.addAll(computed)
            adapter.clear()
            adapter.addAll(computed.map { formatSuggestion(it) })
            adapter.notifyDataSetChanged()

            val window = prefs.routeSuggestionRecentDays
            if (computed.isEmpty()) {
                statusText.text = "No repeated start locations in the last $window days. " +
                    "Record a few outdoor runs with GPS and they will appear here."
            } else {
                statusText.text = Units.formatLocale(
                    "%d suggestion%s from the last %d days · starts grouped within %.0f m",
                    computed.size,
                    if (computed.size == 1) "" else "s",
                    window,
                    prefs.routeSuggestionClusterRadiusMeters,
                )
            }
        }
    }

    private suspend fun loadGps(db: AppDatabase, runIds: List<Long>): Map<Long, List<GpsEntity>> {
        val result = HashMap<Long, List<GpsEntity>>()
        for (chunk in runIds.chunked(SQL_VARIABLE_CHUNK)) {
            db.gpsDao().getGpsForRuns(chunk).groupBy { it.runId }.forEach { (id, points) ->
                result[id] = points
            }
        }
        return result
    }

    private fun formatSuggestion(suggestion: RouteSuggestion): String {
        val distanceUnit = prefs.distanceUnit.name
        val unitLabel = Units.distanceLabel(distanceUnit)
        val average = Units.distance(suggestion.averageDistanceMeters, distanceUnit)
        val common = Units.distance(suggestion.commonDistanceMeters, distanceUnit)
        val start = Units.formatLocale(
            "%.4f, %.4f",
            suggestion.start.latitude,
            suggestion.start.longitude,
        )
        val last = SimpleDateFormat("yyyy-MM-dd", Locale.US)
            .format(Date(suggestion.lastRunTimestampMs))
        return Units.formatLocale(
            "%d run%s from %s\nUsually %.1f %s (common %.1f %s) · heading %s\nLast run: %s",
            suggestion.runCount,
            if (suggestion.runCount == 1) "" else "s",
            start,
            average,
            unitLabel,
            common,
            unitLabel,
            suggestion.headingLabel,
            last,
        )
    }

    private fun showSuggestion(suggestion: RouteSuggestion) {
        AlertDialog.Builder(this)
            .setTitle("Suggested route")
            .setMessage(
                formatSuggestion(suggestion) +
                    "\n\nCreate a saved route from the most typical run in this group?"
            )
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Create & open") { _, _ -> createRoute(suggestion) }
            .show()
    }

    private fun createRoute(suggestion: RouteSuggestion) {
        lifecycleScope.launch {
            statusText.text = "Creating route…"
            val db = AppDatabase.getInstance(applicationContext as Application)
            val routeId = withContext(Dispatchers.IO) {
                val representative = db.runDao().getRunById(suggestion.representativeRunId)
                val gps = db.gpsDao().getGpsForRun(suggestion.representativeRunId)
                if (gps.size < 2) {
                    null
                } else {
                    db.withTransaction {
                        val name = "Route " + SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US)
                            .format(Date(representative?.startTimestamp ?: suggestion.lastRunTimestampMs))
                        val id = db.routeDao().insert(
                            RouteEntity(name = name, createdAt = System.currentTimeMillis())
                        )
                        db.routePointDao().insertAll(
                            gps.mapIndexed { index, point ->
                                RoutePointEntity(
                                    routeId = id,
                                    sequence = index,
                                    latitude = point.latitude,
                                    longitude = point.longitude,
                                )
                            }
                        )
                        id
                    }
                }
            }
            if (routeId == null) {
                statusText.text = "That run has no GPS track to build a route from."
                return@launch
            }
            startActivity(
                Intent(this@SuggestedRoutesActivity, RouteActivity::class.java)
                    .putExtra(RouteActivity.EXTRA_ROUTE_ID, routeId)
            )
        }
    }

    private companion object {
        const val DAY_MILLIS = 86_400_000L
        const val SQL_VARIABLE_CHUNK = 400
    }
}
