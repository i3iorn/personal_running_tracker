package dev.schrammel.personal_running_tracker
import dev.schrammel.personal_running_tracker.domain.units.fmtUs

import android.app.Application
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import dev.schrammel.personal_running_tracker.data.AppDatabase
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.maplibre.android.MapLibre
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.geometry.LatLngBounds
import org.maplibre.android.maps.MapView
import org.maplibre.android.maps.Style
import org.maplibre.android.style.layers.LineLayer
import org.maplibre.android.style.layers.CircleLayer
import org.maplibre.android.style.layers.PropertyFactory.circleColor
import org.maplibre.android.style.layers.PropertyFactory.circleRadius
import org.maplibre.android.style.layers.PropertyFactory.lineColor
import org.maplibre.android.style.layers.PropertyFactory.lineWidth
import org.maplibre.android.style.sources.GeoJsonSource
import org.maplibre.geojson.Feature
import org.maplibre.geojson.FeatureCollection
import org.maplibre.geojson.LineString
import org.maplibre.geojson.Point
import dev.schrammel.personal_running_tracker.data.GpxExporter
import dev.schrammel.personal_running_tracker.data.GpsEntity
import dev.schrammel.personal_running_tracker.data.RunRepository
import dev.schrammel.personal_running_tracker.data.toObservation
import dev.schrammel.personal_running_tracker.domain.route.RouteFingerprint
import dev.schrammel.personal_running_tracker.domain.route.RouteMatchCandidate
import dev.schrammel.personal_running_tracker.domain.route.RouteMatcher
import dev.schrammel.personal_running_tracker.domain.route.RoutePoint
import dev.schrammel.personal_running_tracker.domain.units.Units
import dev.schrammel.personal_running_tracker.settings.TrackingPreferences
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs

/**
 * Shows a finished run: route map coloured by GPS reliability plus per-km splits.
 */
class RunDetailActivity : AppLockActivity() {

    companion object {
        const val EXTRA_RUN_ID = "run_id"
        // Reliability colouring per spec §6.2
        private const val COLOR_RELIABLE = "#2E7D32"    // green: accuracy <= 10 m
        private const val COLOR_ASSISTED = "#F9A825"    // amber: accuracy <= 25 m
        private const val COLOR_POOR = "#C62828"        // red: worse than 25 m
        private const val REPLAY_SOURCE_ID = "route-playback"
        private const val REPLAY_LAYER_ID = "route-playback-marker"
        private const val REPLAY_TICK_MS = 80L
    }

    private lateinit var mapView: MapView
    private lateinit var statsText: TextView
    private lateinit var splitsText: TextView
    private var replayFixes: List<GpsEntity> = emptyList()
    private var replaySource: GeoJsonSource? = null
    private var replayIndex = 0
    private var replayRunning = false
    private val replayHandler = Handler(Looper.getMainLooper())
    private val replayTick = object : Runnable {
        override fun run() {
            if (!replayRunning || replayFixes.isEmpty()) return
            if (replayIndex >= replayFixes.size) {
                replayRunning = false
                replayIndex = 0
                findViewById<com.google.android.material.button.MaterialButton>(R.id.replayButton).text = "Replay route"
                return
            }
            val fix = replayFixes[replayIndex++]
            replaySource?.setGeoJson(Feature.fromGeometry(Point.fromLngLat(fix.longitude, fix.latitude)))
            replayHandler.postDelayed(this, REPLAY_TICK_MS)
        }
    }
    @Volatile private var routeBuckets: Map<String, List<Feature>>? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        MapLibre.getInstance(this)
        setContentView(R.layout.activity_run_detail)
        mapView = findViewById(R.id.mapView)
        statsText = findViewById(R.id.detailStats)
        splitsText = findViewById(R.id.splitsText)
        mapView.onCreate(savedInstanceState)
        findViewById<com.google.android.material.button.MaterialButton>(R.id.backButton)
            .setOnClickListener { finish() }
        findViewById<com.google.android.material.button.MaterialButton>(R.id.replayButton)
            .setOnClickListener { toggleReplay() }

        val db = AppDatabase.getInstance(applicationContext as Application)
        val runId = intent.getLongExtra(EXTRA_RUN_ID, 0L)
        if (runId <= 0L) {
            finish()
            return
        }
        findViewById<com.google.android.material.button.MaterialButton>(R.id.moreButton)
            .setOnClickListener { showMoreDialog(db, runId) }
        findViewById<com.google.android.material.button.MaterialButton>(R.id.editRunButton)
            .setOnClickListener { showEditDialog(db, runId) }

        findViewById<com.google.android.material.button.MaterialButton>(R.id.lapsButton)
            .setOnClickListener { showLapActivity(db, runId) }

        lifecycleScope.launch {
            val run = withContext(Dispatchers.IO) { db.runDao().getRunById(runId) }
            val gps = withContext(Dispatchers.IO) { db.gpsDao().getGpsForRun(runId) }
            val photos = withContext(Dispatchers.IO) { db.runPhotoDao().getPhotosForRun(runId) }
            renderRunPhotos(photos)
            replayFixes = gps
            val hasRoute = gps.size >= 2
            val routeVisibility = if (hasRoute) android.view.View.VISIBLE else android.view.View.GONE
            listOf(
                R.id.distanceProfileLabel,
                R.id.distanceProfileChart,
                R.id.speedProfileLabel,
                R.id.speedProfileChart,
                R.id.replayButton,
                R.id.mapView,
                R.id.routeReliabilityLegend,
            ).forEach { viewId -> findViewById<android.view.View>(viewId).visibility = routeVisibility }
            findViewById<android.view.View>(R.id.noRouteText).visibility =
                if (hasRoute) android.view.View.GONE else android.view.View.VISIBLE
            val chartValues = withContext(Dispatchers.Default) { makeChartValues(gps) }
            val chartPrefs = TrackingPreferences(this@RunDetailActivity)
            val distanceChart = findViewById<dev.schrammel.personal_running_tracker.view.BarChartView>(R.id.distanceProfileChart)
            distanceChart.setValues(chartValues.first)
            distanceChart.contentDescription = "Cumulative distance profile. " + chartValues.first.mapIndexed { index, value ->
                val distance = Units.formatLocale(
                    "%.1f %s",
                    Units.distance(value.toDouble(), chartPrefs.distanceUnit.name),
                    Units.distanceLabel(chartPrefs.distanceUnit.name),
                )
                "Point ${index + 1}: $distance"
            }.joinToString("; ").ifBlank { "No data" }
            val speedChart = findViewById<dev.schrammel.personal_running_tracker.view.BarChartView>(R.id.speedProfileChart)
            speedChart.setValues(chartValues.second)
            speedChart.contentDescription = "GPS speed profile. " + chartValues.second.mapIndexed { index, value ->
                val speed = Units.formatLocale(
                    "%.1f %s",
                    Units.speed(value.toDouble(), chartPrefs.distanceUnit.name),
                    Units.speedLabel(chartPrefs.distanceUnit.name),
                )
                "Point ${index + 1}: $speed"
            }.joinToString("; ").ifBlank { "No data" }
            findViewById<com.google.android.material.button.MaterialButton>(R.id.replayButton)
                .isEnabled = gps.size > 1
            val splits = withContext(Dispatchers.IO) { db.splitDao().getSplitsForRun(runId) }

            // Build reliability buckets off the main thread (O(n) over all fixes)
            val prefs = dev.schrammel.personal_running_tracker.settings.TrackingPreferences(this@RunDetailActivity)
            withContext(Dispatchers.IO) {
                if (gps.size >= 2) {
                    val reliable = mutableListOf<Feature>()
                    val assisted = mutableListOf<Feature>()
                    val poor = mutableListOf<Feature>()
                    for (i in 1 until gps.size) {
                        val pts = listOf(
                            Point.fromLngLat(gps[i - 1].longitude, gps[i - 1].latitude),
                            Point.fromLngLat(gps[i].longitude, gps[i].latitude),
                        )
                        val feature = Feature.fromGeometry(LineString.fromLngLats(pts))
                        when {
                            gps[i - 1].horizontalAccuracyMeters <= prefs.mapReliableMeters -> reliable.add(feature)
                            gps[i - 1].horizontalAccuracyMeters <= prefs.mapAssistedMeters -> assisted.add(feature)
                            else -> poor.add(feature)
                        }
                    }
                    routeBuckets = mapOf("reliable" to reliable, "assisted" to assisted, "poor" to poor)
                }
            }

            run?.let {
                val prefs = dev.schrammel.personal_running_tracker.settings.TrackingPreferences(this@RunDetailActivity)
                val units = dev.schrammel.personal_running_tracker.domain.units.Units
                val name = run.notes.lineSequence().firstOrNull { it.isNotBlank() }?.take(30) ?: "Run ${run.id}"
                // Primary speed/pace metric respects the user's PACE/SPEED display setting.
                val primaryLabel = units.primaryMetricLabel(prefs.speedDisplayMode.name)
                val avgPrimary = units.speedOrPaceText(
                    it.averageSpeedMetersPerSecond,
                    it.averagePaceSecondsPerMeter,
                    prefs.speedDisplayMode.name, prefs.paceUnit.name, prefs.distanceUnit.name)
                findViewById<TextView>(R.id.detailTitle).text = name
                val cadenceText = if (it.stepCount > 0L && it.movingDurationSeconds > 0L) {
                    val spm = (it.stepCount * 60.0 / it.movingDurationSeconds.toDouble()).toInt()
                    fmtUs("  •  %d steps (avg %d spm)", it.stepCount, spm)
                } else if (it.stepCount > 0L) {
                    fmtUs("  •  %d steps", it.stepCount)
                } else ""
                val elevationText = if (it.elevationGainMeters > 0.0 || it.elevationLossMeters > 0.0) {
                    fmtUs("  •  Elevation +%.0f / −%.0f m", it.elevationGainMeters, it.elevationLossMeters)
                } else ""
                statsText.text = buildString {
                    append(fmtUs(
                        "%.2f %s  •  %s  •  %s",
                        units.distance(run.distanceMeters, prefs.distanceUnit.name),
                        units.distanceLabel(prefs.distanceUnit.name),
                        units.durationText(it.elapsedDurationSeconds),
                        avgPrimary,
                    ))
                    append("\n")
                    append(fmtUs("Moving %s", units.durationText(it.movingDurationSeconds)))
                    append(elevationText)
                    append(cadenceText)
                }
                findViewById<TextView>(R.id.runFeelText).apply {
                    text = it.feelRating?.let { rating -> "Run feel: $rating/5" }.orEmpty()
                    visibility = if (it.feelRating == null) android.view.View.GONE else android.view.View.VISIBLE
                }
                val gearName = withContext(Dispatchers.IO) {
                    it.gearId?.let { gearId -> db.gearDao().getById(gearId)?.name }
                }
                findViewById<TextView>(R.id.runGearText).apply {
                    text = gearName?.let { gearLabel -> "Gear: $gearLabel" }.orEmpty()
                    visibility = if (gearName == null) android.view.View.GONE else android.view.View.VISIBLE
                }
                val weather = listOfNotNull(
                    it.startWeatherSummary?.let { summary -> "Start: $summary" },
                    it.endWeatherSummary?.let { summary -> "Finish: $summary" },
                )
                findViewById<TextView>(R.id.runWeatherText).apply {
                    text = weather.joinToString("\n")
                    visibility = if (weather.isEmpty()) android.view.View.GONE else android.view.View.VISIBLE
                }
                val matchedText = withContext(Dispatchers.IO) { buildMatchedActivities(db, it, gps) }
                findViewById<TextView>(R.id.matchedActivitiesText).text = matchedText
            }
            val markers = withContext(Dispatchers.IO) { db.runEventDao().getEventsForRun(runId) }
            val markerLines = markers.joinToString("\n") { m ->
                val fmt = java.text.SimpleDateFormat("HH:mm", java.util.Locale.US)
                fmtUs("• %s at %s", m.label, fmt.format(java.util.Date(m.timestamp)))
            }
            splitsText.text = buildString {
                if (splits.isEmpty()) {
                    append("No splits recorded")
                } else {
                    val prefs = dev.schrammel.personal_running_tracker.settings.TrackingPreferences(this@RunDetailActivity)
                    // Compact mode for very long runs (ultra #8): show every 5th split + the last
                    val shown = if (splits.size > 20)
                        splits.filterIndexed { i, _ -> (i + 1) % 5 == 0 || i == splits.size - 1 }
                    else splits
                    append(shown.joinToString("\n") { s ->
                        fmtUs("Split %d: %.2f %s in %s (%.1f %s, %+d m)",
                            s.splitNumber,
                            Units.distance(s.distanceMeters, prefs.distanceUnit.name),
                            Units.distanceLabel(prefs.distanceUnit.name),
                            Units.durationText(s.durationSeconds),
                            Units.speed(s.averageSpeedMetersPerSecond, prefs.distanceUnit.name),
                            Units.speedLabel(prefs.distanceUnit.name),
                            s.elevationChangeMeters.toInt(),
                        )
                    })
                }
                if (markerLines.isNotEmpty()) {
                    if (length > 0) append("\n")
                    append(markerLines)
                }
            }

                mapView.getMapAsync { map ->
                    // Buckets are built off the main thread beforehand; only layer registration here.
                    map.setStyle("https://demotiles.maplibre.org/style.json") { style ->
                        val bucketMap = routeBuckets
                        if (bucketMap.isNullOrEmpty() || gps.size < 2) return@setStyle
                        val colors = mapOf(
                            "reliable" to COLOR_RELIABLE,
                            "assisted" to COLOR_ASSISTED,
                            "poor" to COLOR_POOR,
                        )
                        for ((key, features) in bucketMap) {
                            if (features.isEmpty()) continue
                            val sourceId = "route-$key"
                            style.addSource(GeoJsonSource(sourceId, FeatureCollection.fromFeatures(features)))
                            style.addLayer(
                                LineLayer("route-layer-$key", sourceId).withProperties(
                                    lineColor(Color.parseColor(colors.getValue(key))),
                                    lineWidth(4f)
                                )
                            )
                        }
                        if (gps.size > 1) {
                            val source = GeoJsonSource(
                                REPLAY_SOURCE_ID,
                                Feature.fromGeometry(Point.fromLngLat(gps.first().longitude, gps.first().latitude)),
                            )
                            replaySource = source
                            style.addSource(source)
                            style.addLayer(CircleLayer(REPLAY_LAYER_ID, REPLAY_SOURCE_ID).withProperties(
                                circleColor("#1565C0"),
                                circleRadius(7f),
                            ))
                        }
                        val lats = gps.map { it.latitude }
                        val lngs = gps.map { it.longitude }
                        val bounds = LatLngBounds.from(
                            lats.max(), lngs.max(),
                            lats.min(), lngs.min()
                        )
                        map.moveCamera(org.maplibre.android.camera.CameraUpdateFactory.newLatLngBounds(bounds, 100))
                    }
                }
        }
    }

    private fun renderRunPhotos(photos: List<dev.schrammel.personal_running_tracker.data.RunPhotoEntity>) {
        val gallery = findViewById<android.widget.LinearLayout>(R.id.runPhotosContainer)
        gallery.removeAllViews()
        var shown = 0
        photos.forEach { photo ->
            val file = java.io.File(photo.filePath)
            if (!file.isFile) return@forEach
            val thumbnail = decodePhotoThumbnail(file.absolutePath) ?: return@forEach
            val image = android.widget.ImageView(this).apply {
                setImageBitmap(thumbnail)
                scaleType = android.widget.ImageView.ScaleType.CENTER_CROP
                contentDescription = "Run photo ${java.text.SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault()).format(Date(photo.timestampMs))}"
                setOnClickListener {
                    val fullImage = android.widget.ImageView(this@RunDetailActivity).apply {
                        setImageBitmap(decodePhoto(file.absolutePath,
                            resources.displayMetrics.widthPixels,
                            (resources.displayMetrics.heightPixels * 0.7f).toInt()))
                        adjustViewBounds = true
                        scaleType = android.widget.ImageView.ScaleType.FIT_CENTER
                        maxHeight = (resources.displayMetrics.heightPixels * 0.7f).toInt()
                    }
                    androidx.appcompat.app.AlertDialog.Builder(this@RunDetailActivity)
                        .setView(fullImage).setPositiveButton("Close", null).show()
                }
            }
            val size = (96 * resources.displayMetrics.density).toInt()
            val layoutParams = android.widget.LinearLayout.LayoutParams(size, size).apply {
                marginEnd = (8 * resources.displayMetrics.density).toInt()
            }
            gallery.addView(image, layoutParams)
            shown++
        }
        findViewById<android.view.View>(R.id.runPhotosLabel).visibility =
            if (shown > 0) android.view.View.VISIBLE else android.view.View.GONE
        findViewById<android.view.View>(R.id.runPhotosScroll).visibility =
            if (shown > 0) android.view.View.VISIBLE else android.view.View.GONE
    }

    private fun decodePhotoThumbnail(path: String): android.graphics.Bitmap? = runCatching {
        decodePhoto(path, (192 * resources.displayMetrics.density).toInt(), (192 * resources.displayMetrics.density).toInt())
    }.getOrNull()

    private fun decodePhoto(path: String, targetWidth: Int, targetHeight: Int): android.graphics.Bitmap? {
        val bounds = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
        android.graphics.BitmapFactory.decodeFile(path, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        var sample = 1
        while (bounds.outWidth / sample > targetWidth * 2 || bounds.outHeight / sample > targetHeight * 2) sample *= 2
        return android.graphics.BitmapFactory.decodeFile(path, android.graphics.BitmapFactory.Options().apply {
            inSampleSize = sample
        })
    }

    private suspend fun buildMatchedActivities(
        db: AppDatabase,
        run: dev.schrammel.personal_running_tracker.data.RunEntity,
        gps: List<GpsEntity>,
    ): String {
        val currentFingerprint = RouteFingerprint.from(
            gps.map { RoutePoint(it.latitude, it.longitude) }
        ) ?: return "Not enough GPS data for matched activities."
        val prefs = dev.schrammel.personal_running_tracker.settings.TrackingPreferences(this)
        val currentPace = if (run.averagePaceSecondsPerMeter > 0.0) {
            run.averagePaceSecondsPerMeter * 1000.0
        } else if (run.distanceMeters > 0.0) {
            run.elapsedDurationSeconds / run.distanceMeters * 1000.0
        } else {
            0.0
        }
        val priorRuns = db.runDao().getAllRuns()
            .filter {
                it.id != run.id &&
                    it.startTimestamp < run.startTimestamp &&
                    it.activityType == run.activityType &&
                    it.distanceMeters > 0.0
            }
            .take(100)
        val candidates = priorRuns.mapNotNull { prior ->
            val priorGps = db.gpsDao().getGpsForRun(prior.id)
            val fingerprint = RouteFingerprint.from(
                priorGps.map { RoutePoint(it.latitude, it.longitude) }
            ) ?: return@mapNotNull null
            RouteMatchCandidate(
                runId = prior.id,
                fingerprint = fingerprint,
                distanceMeters = prior.distanceMeters,
                durationSeconds = prior.elapsedDurationSeconds,
                averagePaceSecondsPerKm = prior.averagePaceSecondsPerMeter * 1000.0,
                startTimestampMs = prior.startTimestamp,
            )
        }
        val matches = RouteMatcher.findMatches(
            current = currentFingerprint,
            currentPaceSecondsPerKm = currentPace,
            candidates = candidates,
            toleranceMeters = prefs.routeMatchToleranceMeters.toDouble(),
            maxResults = 5,
            currentDistanceMeters = run.distanceMeters,
        )
        if (matches.isEmpty()) return "No matched activities on this route yet."
        val dateFormat = SimpleDateFormat("yyyy-MM-dd", Locale.US)
        val units = dev.schrammel.personal_running_tracker.domain.units.Units
        val lines = matches.map { match ->
            val paceDelta = match.paceDeltaSecondsPerKm
            val paceDeltaDisplay = units.paceSecondsPerUnit(paceDelta / 1000.0, prefs.paceUnit.name)
            val paceUnitLabel = units.paceLabel(prefs.paceUnit.name)
            val paceNote = when {
                abs(paceDelta) < 1.0 -> "even pace"
                paceDelta > 0.0 -> fmtUs("prior %.0f s%s faster", paceDeltaDisplay, paceUnitLabel)
                else -> fmtUs("prior %.0f s%s slower", -paceDeltaDisplay, paceUnitLabel)
            }
            val distanceDelta = units.distance(match.distanceDeltaMeters, prefs.distanceUnit.name)
            val distanceUnitLabel = units.distanceLabel(prefs.distanceUnit.name)
            val distanceNote = when {
                abs(match.distanceDeltaMeters) < 50.0 -> ""
                match.distanceDeltaMeters > 0.0 ->
                    fmtUs(" · today %+.1f %s longer", distanceDelta, distanceUnitLabel)
                else -> fmtUs(" · today %+.1f %s shorter", distanceDelta, distanceUnitLabel)
            }
            fmtUs(
                "• %s · %.2f %s · %s · %s%s",
                dateFormat.format(Date(match.startTimestampMs)),
                units.distance(match.distanceMeters, prefs.distanceUnit.name),
                units.distanceLabel(prefs.distanceUnit.name),
                units.durationText(match.durationSeconds),
                paceNote,
                distanceNote,
            )
        }
        return "Matched activities (${matches.size}):\n" + lines.joinToString("\n")
    }

    private fun toggleReplay() {
        if (replaySource == null || replayFixes.size < 2) return
        val button = findViewById<com.google.android.material.button.MaterialButton>(R.id.replayButton)
        if (replayRunning) {
            replayRunning = false
            replayHandler.removeCallbacks(replayTick)
            button.text = "Resume replay"
        } else {
            if (replayIndex >= replayFixes.size) replayIndex = 0
            replayRunning = true
            button.text = "Pause replay"
            replayHandler.post(replayTick)
        }
    }

    private fun makeChartValues(gps: List<GpsEntity>): Pair<List<Float>, List<Float>> {
        if (gps.isEmpty()) return emptyList<Float>() to emptyList()
        val cumulative = ArrayList<Float>(gps.size)
        var distance = 0.0
        for (index in gps.indices) {
            if (index > 0) distance += distanceMeters(gps[index - 1], gps[index])
            cumulative += distance.toFloat()
        }
        return downsample(cumulative) to downsample(gps.map { it.speedMetersPerSecond.coerceAtLeast(0f) })
    }

    private fun distanceMeters(a: GpsEntity, b: GpsEntity): Double {
        val earthRadius = 6_371_000.0
        val lat1 = Math.toRadians(a.latitude)
        val lat2 = Math.toRadians(b.latitude)
        val dLat = lat2 - lat1
        val dLon = Math.toRadians(b.longitude - a.longitude)
        val h = kotlin.math.sin(dLat / 2).let { it * it } +
            kotlin.math.cos(lat1) * kotlin.math.cos(lat2) * kotlin.math.sin(dLon / 2).let { it * it }
        return 2 * earthRadius * kotlin.math.asin(kotlin.math.sqrt(h.coerceIn(0.0, 1.0)))
    }

    private fun downsample(values: List<Float>, maxPoints: Int = 120): List<Float> {
        if (values.size <= maxPoints) return values
        val lastIndex = values.lastIndex.toDouble()
        return (0 until maxPoints).map { index -> values[(index * lastIndex / (maxPoints - 1)).toInt()] }
    }

    private fun showEditDialog(db: AppDatabase, runId: Long) {
        lifecycleScope.launch {
            val run = withContext(Dispatchers.IO) { db.runDao().getRunById(runId) } ?: return@launch
            val prefs = TrackingPreferences(this@RunDetailActivity)
            val container = android.widget.LinearLayout(this@RunDetailActivity).apply {
                orientation = android.widget.LinearLayout.VERTICAL
                val padding = (24 * resources.displayMetrics.density).toInt()
                setPadding(padding * 2, padding, padding * 2, 0)
            }
            val distanceInput = android.widget.EditText(this@RunDetailActivity).apply {
                hint = "Distance (${Units.distanceLabel(prefs.distanceUnit.name)})"
                contentDescription = hint
                inputType = android.text.InputType.TYPE_CLASS_NUMBER or
                    android.text.InputType.TYPE_NUMBER_FLAG_DECIMAL
                setText(Units.formatLocale("%.2f", Units.distance(run.distanceMeters, prefs.distanceUnit.name)))
            }
            val notesInput = android.widget.EditText(this@RunDetailActivity).apply {
                hint = "Notes"
                contentDescription = "Notes"
                setText(run.notes)
            }
            container.addView(distanceInput)
            container.addView(notesInput)
            val dialog = androidx.appcompat.app.AlertDialog.Builder(this@RunDetailActivity)
                .setTitle("Edit run")
                .setView(container)
                .setPositiveButton("Save", null)
                .setNegativeButton("Cancel", null)
                .create()
            dialog.setOnShowListener {
                dialog.getButton(androidx.appcompat.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                    val displayDistance = distanceInput.text.toString().toDoubleOrNull()
                    if (displayDistance == null || displayDistance <= 0.0) {
                        distanceInput.error = "Enter a positive distance"
                        return@setOnClickListener
                    }
                    distanceInput.error = null
                    val newDistance = Units.metersFromDistance(displayDistance, prefs.distanceUnit.name)
                    lifecycleScope.launch(Dispatchers.IO) {
                        // Snapshot before editing (ultra #11): original values stay recoverable
                        run {
                            val dir = java.io.File(getExternalFilesDir(null), "export/edits").apply { mkdirs() }
                            val json = org.json.JSONObject().apply {
                                put("runId", run.id)
                                put("distanceMeters", run.distanceMeters)
                                put("notes", run.notes)
                                put("originalDistanceMeters", run.originalDistanceMeters)
                                put("snapshotAt", System.currentTimeMillis())
                            }
                            java.io.File(dir, "run-${run.id}-${System.currentTimeMillis()}.json")
                                .writeText(json.toString(2))
                        }
                        // Manual corrections must not overwrite original measurements (spec §7.2)
                        val updated = run.copy(
                            distanceMeters = newDistance,
                            averagePaceSecondsPerMeter = if (newDistance > 0) run.elapsedDurationSeconds.toDouble() / newDistance else 0.0,
                            averageSpeedMetersPerSecond = if (run.elapsedDurationSeconds > 0) newDistance / run.elapsedDurationSeconds else 0.0,
                            userAdjusted = true,
                            notes = notesInput.text.toString(),
                            modifiedAt = System.currentTimeMillis(),
                        )
                        db.runDao().updateRun(updated)
                    }
                    dialog.dismiss()
                }
            }
            dialog.show()
        }
    }

    private fun showMoreDialog(db: AppDatabase, runId: Long) {
        val actions = arrayOf("Rename run", "Change activity type", "Set feel rating", "Assign gear", "Share GPX", "Delete run")
        androidx.appcompat.app.AlertDialog.Builder(this)
            .setTitle("Run actions")
            .setItems(actions) { _, which ->
                when (which) {
                    0 -> renameRun(db, runId)
                    1 -> changeRunActivityType(db, runId)
                    2 -> editRunFeel(db, runId)
                    3 -> assignGear(db, runId)
                    4 -> shareGpx(db, runId)
                    5 -> confirmDeleteRun(db, runId)
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun assignGear(db: AppDatabase, runId: Long) {
        lifecycleScope.launch {
            val run = withContext(Dispatchers.IO) { db.runDao().getRunById(runId) } ?: return@launch
            val gear = withContext(Dispatchers.IO) { db.gearDao().getAll() }
            if (gear.isEmpty()) {
                android.widget.Toast.makeText(
                    this@RunDetailActivity,
                    "Add a shoe or gear item in Settings first",
                    android.widget.Toast.LENGTH_SHORT,
                ).show()
                return@launch
            }
            val labels = arrayOf("No gear") + gear.map { if (it.retired) "${it.name} (retired)" else it.name }
            val ids = listOf<Long?>(null) + gear.map { it.id }
            val checked = ids.indexOf(run.gearId).coerceAtLeast(0)
            androidx.appcompat.app.AlertDialog.Builder(this@RunDetailActivity)
                .setTitle("Assign gear")
                .setSingleChoiceItems(labels, checked) { dialog, which ->
                    val gearId = ids[which]
                    lifecycleScope.launch {
                        withContext(Dispatchers.IO) {
                            db.runDao().updateRun(
                                run.copy(gearId = gearId, modifiedAt = System.currentTimeMillis())
                            )
                        }
                        val name = gearId?.let { id -> gear.firstOrNull { it.id == id }?.name }
                        findViewById<TextView>(R.id.runGearText).apply {
                            text = name?.let { gearLabel -> "Gear: $gearLabel" }.orEmpty()
                            visibility = if (name == null) android.view.View.GONE else android.view.View.VISIBLE
                        }
                    }
                    dialog.dismiss()
                }
                .setNegativeButton("Cancel", null)
                .show()
        }
    }

    private fun renameRun(db: AppDatabase, runId: Long) {
        lifecycleScope.launch {
            val run = withContext(Dispatchers.IO) { db.runDao().getRunById(runId) } ?: return@launch
            val currentTitle = run.notes.lineSequence().firstOrNull { it.isNotBlank() } ?: ""
            val input = android.widget.EditText(this@RunDetailActivity).apply {
                hint = "Run name"
                setText(currentTitle)
                setSelection(text.length)
            }
            androidx.appcompat.app.AlertDialog.Builder(this@RunDetailActivity)
                .setTitle("Rename run")
                .setView(input)
                .setPositiveButton("Save") { _, _ ->
                    val newTitle = input.text.toString().trim()
                    val updatedNotes = replaceRunTitle(run.notes, newTitle)
                    lifecycleScope.launch {
                        withContext(Dispatchers.IO) {
                            db.runDao().updateRun(
                                run.copy(notes = updatedNotes, modifiedAt = System.currentTimeMillis())
                            )
                        }
                        findViewById<TextView>(R.id.detailTitle).text =
                            newTitle.ifBlank { "Run ${run.id}" }
                    }
                }
                .setNegativeButton("Cancel", null)
                .show()
        }
    }

    /** Replaces the first (title) line of a run's notes while preserving the rest. */
    internal fun replaceRunTitle(notes: String, newTitle: String): String {
        val lines = notes.lines().toMutableList()
        if (newTitle.isBlank()) {
            return lines.drop(1).joinToString("\n").trimStart('\n')
        }
        if (lines.isEmpty()) return newTitle
        lines[0] = newTitle
        return lines.joinToString("\n")
    }

    private fun changeRunActivityType(db: AppDatabase, runId: Long) {
        lifecycleScope.launch {
            val run = withContext(Dispatchers.IO) { db.runDao().getRunById(runId) } ?: return@launch
            val labels = arrayOf("Outdoor", "Treadmill", "Elliptical", "Weight room", "Stopwatch")
            val values = arrayOf("OUTDOOR_RUN", "TREADMILL", "ELLIPTICAL", "WEIGHT_ROOM", "STOPWATCH")
            val checked = values.indexOf(run.activityType).coerceAtLeast(0)
            androidx.appcompat.app.AlertDialog.Builder(this@RunDetailActivity)
                .setTitle("Activity type")
                .setSingleChoiceItems(labels, checked) { dialog, which ->
                    lifecycleScope.launch {
                        withContext(Dispatchers.IO) {
                            db.runDao().updateRun(
                                run.copy(activityType = values[which], modifiedAt = System.currentTimeMillis())
                            )
                        }
                    }
                    dialog.dismiss()
                }
                .setNegativeButton("Cancel", null)
                .show()
        }
    }

    private fun editRunFeel(db: AppDatabase, runId: Long) {
        lifecycleScope.launch {
            val run = withContext(Dispatchers.IO) { db.runDao().getRunById(runId) } ?: return@launch
            val labels = arrayOf("No rating", "5 — Great", "4", "3", "2", "1 — Rough")
            val values = arrayOf<Int?>(null, 5, 4, 3, 2, 1)
            val checked = values.indexOf(run.feelRating).coerceAtLeast(0)
            androidx.appcompat.app.AlertDialog.Builder(this@RunDetailActivity)
                .setTitle("Run feel")
                .setSingleChoiceItems(labels, checked) { dialog, which ->
                    lifecycleScope.launch {
                        withContext(Dispatchers.IO) {
                            db.runDao().updateRun(
                                run.copy(feelRating = values[which], modifiedAt = System.currentTimeMillis())
                            )
                        }
                        findViewById<TextView>(R.id.runFeelText).apply {
                            text = values[which]?.let { rating -> "Run feel: $rating/5" }.orEmpty()
                            visibility = if (values[which] == null) android.view.View.GONE else android.view.View.VISIBLE
                        }
                    }
                    dialog.dismiss()
                }
                .setNegativeButton("Cancel", null)
                .show()
        }
    }

    private fun confirmDeleteRun(db: AppDatabase, runId: Long) {
        androidx.appcompat.app.AlertDialog.Builder(this@RunDetailActivity)
            .setTitle("Delete run?")
            .setMessage("This removes the run, route points, splits and photos from this device. It cannot be undone.")
            .setPositiveButton("Delete") { _, _ -> deleteRun(db, runId) }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun deleteRun(db: AppDatabase, runId: Long) {
        lifecycleScope.launch {
            val error = withContext(Dispatchers.IO) {
                runCatching {
                    val photos = db.runPhotoDao().getPhotosForRun(runId)
                    RunRepository(db).deleteRunCascade(runId)
                    photos.forEach { photo -> runCatching { File(photo.filePath).delete() } }
                }.exceptionOrNull()
            }
            if (error == null) {
                finish()
            } else {
                android.widget.Toast.makeText(
                    this@RunDetailActivity,
                    "Could not delete run: ${error.message}",
                    android.widget.Toast.LENGTH_LONG,
                ).show()
            }
        }
    }

    private fun shareGpx(db: AppDatabase, runId: Long) {
        lifecycleScope.launch {
            val share = withContext(Dispatchers.IO) {
                runCatching {
                    val run = db.runDao().getRunById(runId) ?: return@runCatching null
                    val gps = db.gpsDao().getGpsForRun(runId).map { it.toObservation() }
                    val gpx = GpxExporter().toGpx(runId, gps)
                    val dir = File(cacheDir, "shared").apply { mkdirs() }
                    val file = File(dir, "run-$runId.gpx")
                    file.writeText(gpx)
                    val uri = androidx.core.content.FileProvider.getUriForFile(
                        this@RunDetailActivity,
                        "$packageName.fileprovider",
                        file,
                    )
                    val title = run.notes.lineSequence().firstOrNull { it.isNotBlank() } ?: "Run $runId"
                    uri to title
                }.getOrNull()
            }
            if (share == null) {
                android.widget.Toast.makeText(
                    this@RunDetailActivity,
                    "Could not create GPX file",
                    android.widget.Toast.LENGTH_SHORT,
                ).show()
                return@launch
            }
            val (uri, title) = share
            val send = Intent(Intent.ACTION_SEND).apply {
                type = "application/gpx+xml"
                putExtra(Intent.EXTRA_STREAM, uri)
                putExtra(Intent.EXTRA_SUBJECT, title)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            startActivity(Intent.createChooser(send, "Share GPX"))
        }
    }

    private fun showLapActivity(db: AppDatabase, runId: Long) {
        val intent = Intent(this, LapActivity::class.java)
        intent.putExtra(LapActivity.EXTRA_RUN_ID, runId)
        startActivity(intent)
    }

    override fun onStart() { super.onStart(); mapView.onStart() }
    override fun onResume() { super.onResume(); mapView.onResume() }
    override fun onPause() { mapView.onPause(); super.onPause() }
    override fun onStop() {
        replayRunning = false
        replayHandler.removeCallbacks(replayTick)
        findViewById<com.google.android.material.button.MaterialButton>(R.id.replayButton).text = "Replay route"
        mapView.onStop()
        super.onStop()
    }
    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState); mapView.onSaveInstanceState(outState)
    }
    override fun onLowMemory() { super.onLowMemory(); mapView.onLowMemory() }
    override fun onDestroy() { mapView.onDestroy(); super.onDestroy() }

}
