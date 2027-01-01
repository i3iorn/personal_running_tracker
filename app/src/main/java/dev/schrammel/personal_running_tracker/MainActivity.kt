package dev.schrammel.personal_running_tracker
import dev.schrammel.personal_running_tracker.domain.stats.GoalEngine
import dev.schrammel.personal_running_tracker.domain.stats.TargetTracker
import dev.schrammel.personal_running_tracker.domain.units.fmtUs
import dev.schrammel.personal_running_tracker.model.RunRecord

import android.Manifest
import android.app.ActivityManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.view.View
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.app.AlertDialog
import androidx.core.content.ContextCompat
import androidx.documentfile.provider.DocumentFile
import android.app.Application
import androidx.lifecycle.lifecycleScope
import androidx.room.withTransaction
import dev.schrammel.personal_running_tracker.data.AppDatabase
import dev.schrammel.personal_running_tracker.data.BackupManager
import dev.schrammel.personal_running_tracker.data.CsvExporter
import dev.schrammel.personal_running_tracker.data.GpxExporter
import dev.schrammel.personal_running_tracker.data.GpxImporter
import dev.schrammel.personal_running_tracker.data.RunRepository
import dev.schrammel.personal_running_tracker.data.toEntity
import dev.schrammel.personal_running_tracker.data.toObservation
import dev.schrammel.personal_running_tracker.data.toRecord
import kotlinx.coroutines.flow.first
import dev.schrammel.personal_running_tracker.databinding.ActivityMainBinding
import dev.schrammel.personal_running_tracker.media.MediaCommand
import dev.schrammel.personal_running_tracker.media.MediaPlaybackState
import dev.schrammel.personal_running_tracker.media.MediaControlsVisibility
import dev.schrammel.personal_running_tracker.media.MusicController
import dev.schrammel.personal_running_tracker.settings.TrackingPreferences
import dev.schrammel.personal_running_tracker.tracking.TrackingService
import org.maplibre.android.MapLibre
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapView
import org.maplibre.android.style.layers.LineLayer
import org.maplibre.android.style.layers.PropertyFactory
import org.maplibre.android.style.sources.GeoJsonSource
import org.maplibre.geojson.Feature
import org.maplibre.geojson.FeatureCollection
import org.maplibre.geojson.LineString
import org.maplibre.geojson.Point
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

class MainActivity : AppLockActivity() {
    companion object {
        private const val LIVE_MAP_STYLE = "https://demotiles.maplibre.org/style.json"
    }

    private lateinit var binding: ActivityMainBinding
    private lateinit var repository: RunRepository

    private var trackingService: TrackingService? = null
    private var bound = false
    private var pendingBackupFile: File? = null
    private var pendingPhotoPath: String? = null
    private var pendingPhotoRunId: Long = 0L
    private var liveTargetSummary: String = ""
    private var liveProgressJob: kotlinx.coroutines.Job? = null
    private var liveProgressTick: Int = 0
    private lateinit var liveMapView: MapView
    private var liveMap: MapLibreMap? = null
    private var liveTrackSource: GeoJsonSource? = null
    private var liveMapCentered: Boolean = false
    private var liveMapLastPointCount: Int = -1
    private var pendingIntervalStart: Boolean = false
    private lateinit var musicController: MusicController
    private var mediaState = MediaPlaybackState()

    private val exportFolderPicker = registerForActivityResult(
        ActivityResultContracts.OpenDocumentTree(),
    ) { uri -> if (uri != null) exportDataTo(uri) }

    private val backupDestinationPicker = registerForActivityResult(
        ActivityResultContracts.CreateDocument("application/octet-stream"),
    ) { uri ->
        val source = pendingBackupFile
        pendingBackupFile = null
        if (uri == null || source == null) {
            source?.delete()
            return@registerForActivityResult
        }
        lifecycleScope.launch(Dispatchers.IO) {
            try {
                contentResolver.openOutputStream(uri, "w")?.use { output ->
                    source.inputStream().use { input -> input.copyTo(output) }
                } ?: throw IllegalStateException("The selected destination could not be opened.")
                source.delete()
                runOnUiThread { binding.statusText.text = "Encrypted backup saved." }
            } catch (error: Exception) {
                source.delete()
                runOnUiThread { binding.statusText.text = "Backup save failed: ${error.message}" }
            }
        }
    }

    private val backupSourcePicker = registerForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri != null) prepareBackupRestore(uri)
    }
    private val photoCaptureLauncher = registerForActivityResult(
        ActivityResultContracts.TakePicture(),
    ) { captured ->
        val path = pendingPhotoPath
        val runId = pendingPhotoRunId
        pendingPhotoPath = null
        pendingPhotoRunId = 0L
        binding.capturePhotoButton.isEnabled = true
        if (!captured || path == null || runId <= 0L || !File(path).isFile) {
            path?.let { File(it).delete() }
            if (!captured) android.widget.Toast.makeText(this, "Photo was not saved", android.widget.Toast.LENGTH_SHORT).show()
            return@registerForActivityResult
        }
        if (trackingService?.canAttachPhoto(runId) != true) {
            File(path).delete()
            android.widget.Toast.makeText(this, "The run was discarded; photo removed", android.widget.Toast.LENGTH_SHORT).show()
            return@registerForActivityResult
        }
        lifecycleScope.launch(Dispatchers.IO) {
            AppDatabase.getInstance(applicationContext as Application).runPhotoDao().insert(
                dev.schrammel.personal_running_tracker.data.RunPhotoEntity(
                    runId = runId, filePath = path, timestampMs = System.currentTimeMillis(),
                )
            )
        }
    }
    private val uiHandler = Handler(Looper.getMainLooper())
    private val uiTicker = object : Runnable {
        override fun run() {
            val svc = trackingService
            updateControlBar(svc)
            if (svc != null && svc.isRunningFlag()) {
                updateRunMetrics(svc)
            } else {
                restoreIdleMetrics()
            }
            uiHandler.postDelayed(this, 1000L)
        }
    }

    /** Contextual bottom bar (Strava/NRC style): idle shows only the big Start;
     *  running shows Pause/Mark/Discard/Finish; paused swaps Pause→Resume and
     *  hides the config grid. */
    private fun updateControlBar(svc: TrackingService?) {
        val running = svc?.isRunningFlag() == true
        val paused = svc?.isPausedFlag() == true
        val prefs = TrackingPreferences(this@MainActivity)
        binding.root.keepScreenOn = running && prefs.screenOnEnabled
        binding.startButton.visibility = if (running) View.GONE else View.VISIBLE
        binding.runPrimaryRow.visibility = if (running) View.VISIBLE else View.GONE
        binding.runSecondaryRow.visibility = if (running) View.VISIBLE else View.GONE
        binding.pauseButton.text = if (paused) "Resume" else "Pause"
        binding.markButton.visibility = if (running && !paused) View.VISIBLE else View.GONE
        binding.lapButton.visibility = if (running && !paused) View.VISIBLE else View.GONE
        // Config surfaces are idle-only (declutter while running)
        binding.configPanel.visibility = if (running) View.GONE else View.VISIBLE
        binding.safetyContactsButton.visibility = if (running) View.GONE else View.VISIBLE
        binding.shareLocationButton.visibility = if (running) View.VISIBLE else View.GONE
        binding.capturePhotoButton.visibility =
            if (running && prefs.photosDuringRunEnabled) View.VISIBLE else View.GONE
        binding.liveRunPanel.visibility = if (running) View.VISIBLE else View.GONE
        binding.liveMapView.visibility = if (running) View.VISIBLE else View.GONE
        binding.historyHeaderRow.visibility = if (running) View.GONE else View.VISIBLE
        binding.runHistoryList.visibility = if (running) View.GONE else View.VISIBLE
        if (running) {
            binding.emptyHistoryText.visibility = View.GONE
        } else if (::repository.isInitialized) {
            binding.emptyHistoryText.visibility =
                if (displayedRuns.isEmpty()) View.VISIBLE else View.GONE
        }
        updateMediaVisibility()
    }

    /** Collapsible idle tools section; collapsed by default to keep the run list visible. */
    private fun setConfigExpanded(expanded: Boolean) {
        binding.configContent.visibility = if (expanded) View.VISIBLE else View.GONE
        binding.configChevron.text = if (expanded) "▼" else "▶"
        binding.configHeader.contentDescription =
            "Setup and tools, ${if (expanded) "expanded" else "collapsed"}"
    }

    /** Mirrors the active media session into the optional run-screen transport row. */
    private fun renderMediaState(state: MediaPlaybackState) {
        mediaState = state
        val label = listOfNotNull(
            state.title?.takeIf { it.isNotBlank() },
            state.artist?.takeIf { it.isNotBlank() },
        ).joinToString(" — ")
        binding.mediaTrackText.text = label.ifBlank { "Music controls" }
        binding.mediaPlayPauseButton.text = if (state.isPlaying) "Pause" else "Play"
        binding.mediaPlayPauseButton.contentDescription =
            if (state.isPlaying) "Pause music" else "Play music"
        binding.mediaPreviousButton.isEnabled = state.canSkipPrevious
        binding.mediaNextButton.isEnabled = state.canSkipNext
        updateMediaVisibility()
    }

    /** Only while recording, only when enabled, and only with a live media session. */
    private fun updateMediaVisibility() {
        val running = trackingService?.isRunningFlag() == true
        val enabled = TrackingPreferences(this).mediaControlsEnabled
        binding.mediaRow.visibility =
            if (MediaControlsVisibility.shouldShow(running, enabled, mediaState.hasSession)) View.VISIBLE else View.GONE
    }

    private fun updateRunMetrics(svc: TrackingService) {
        val prefs = TrackingPreferences(this@MainActivity)
        val units = dev.schrammel.personal_running_tracker.domain.units.Units
        val elapsed = svc.currentElapsedMs()
        binding.elapsedText.text = formatElapsed(elapsed)
        binding.distanceText.text = dev.schrammel.personal_running_tracker.domain.units.Units.formatLocale(
            "%.2f %s",
            units.distance(svc.currentDistanceMeters(), prefs.distanceUnit.name),
            units.distanceLabel(prefs.distanceUnit.name))
        val accuracy = svc.currentAccuracyMeters()
        val (speed, fromGps) = svc.currentSpeedInfo()
        // Confidence gate: hide instantaneous pace when GPS quality is poor — but a
        // step-derived speed is independent of GPS, so it is always shown (walking
        // indoors with weak GPS still gets live pace/speed).
        val paceReliable = speed != null && (!fromGps || accuracy == null || accuracy <= prefs.paceMaxAccuracyMeters)
        if (paceReliable && speed != null) {
            val secPerMeter = 1.0 / speed
            binding.paceText.text = units.speedOrPaceText(
                speed, secPerMeter, prefs.speedDisplayMode.name, prefs.paceUnit.name, prefs.distanceUnit.name
            )
            binding.speedText.text = dev.schrammel.personal_running_tracker.domain.units.Units.formatLocale(
                "%.1f %s",
                units.speed(speed, prefs.distanceUnit.name),
                units.speedLabel(prefs.distanceUnit.name))
        } else {
            binding.paceText.text = "--:--"
            binding.speedText.text = dev.schrammel.personal_running_tracker.domain.units.Units.formatLocale(
                "%.1f %s",
                units.speed(speed ?: 0.0, prefs.distanceUnit.name),
                units.speedLabel(prefs.distanceUnit.name))
        }
        binding.accuracyText.text = if (accuracy != null) dev.schrammel.personal_running_tracker.domain.units.Units.formatLocale("± %.0f m", accuracy) else "± -- m"
        binding.accuracyText.setTextColor(
            when {
                accuracy == null -> ContextCompat.getColor(this@MainActivity, R.color.rt_on_surface_variant)
                accuracy <= prefs.ratingGoodMeters -> ContextCompat.getColor(this@MainActivity, R.color.rt_accent_green)
                accuracy <= prefs.ratingFairMeters -> ContextCompat.getColor(this@MainActivity, R.color.rt_accent_amber)
                else -> ContextCompat.getColor(this@MainActivity, R.color.rt_accent_red)
            }
        )
        // Live run strip: current lap split-style summary + cadence + target/goal hint.
        binding.liveLapText.text = fmtUs(
            "Lap %d · %.2f %s · %s",
            svc.currentLapNumber(),
            units.distance(svc.currentLapDistanceMeters(), prefs.distanceUnit.name),
            units.distanceLabel(prefs.distanceUnit.name),
            formatElapsed(svc.currentLapElapsedMs()),
        )
        binding.liveCadenceText.text = svc.currentCadenceSpm()?.let { "$it spm" } ?: "— spm"
        binding.liveTargetText.text = liveTargetSummary
        liveProgressTick++
        if (liveProgressTick % 4 == 0) refreshLiveTargets(svc)
        // Ultra mode (ultra #1): hide secondary metrics while running
        val ultra = prefs.ultraModeEnabled
        binding.labelPace.visibility = if (ultra) View.GONE else View.VISIBLE
        binding.labelSpeed.visibility = if (ultra) View.GONE else View.VISIBLE
        binding.labelDistance.visibility = if (ultra) View.GONE else View.VISIBLE
        binding.paceText.visibility = if (ultra) View.GONE else View.VISIBLE
        binding.speedText.visibility = if (ultra) View.GONE else View.VISIBLE
        binding.accuracyText.visibility = if (ultra) View.GONE else View.VISIBLE
        binding.liveRunPanel.visibility = if (ultra) View.GONE else View.VISIBLE
        binding.liveMapView.visibility = if (ultra) View.GONE else View.VISIBLE
        if (!ultra) updateLiveMap()
        // Movement state + live battery drain rate (ultra #2, #5)
        val state = svc.currentMovementState()
        val rate = svc.batteryRatePerHour()
        binding.statusText.text = buildString {
            append("Tracking")
            state?.let { append(" • $it") }
            rate?.let { append(" • −$it%/h") }
            svc.currentIntervalStatus()?.let { append(" • $it") }
        }
    }

    private fun resetMetricPlaceholders() {
        val prefs = TrackingPreferences(this)
        val units = dev.schrammel.personal_running_tracker.domain.units.Units
        binding.elapsedText.text = "--:--"
        binding.distanceText.text = units.formatLocale("0.0 %s", units.distanceLabel(prefs.distanceUnit.name))
        binding.paceText.text = "--:-- ${units.paceLabel(prefs.paceUnit.name)}"
        binding.speedText.text = units.formatLocale("0.0 %s", units.speedLabel(prefs.distanceUnit.name))
        binding.accuracyText.text = "-- m"
    }

    private fun restoreIdleMetrics() {
        binding.labelPace.visibility = View.VISIBLE
        binding.labelSpeed.visibility = View.VISIBLE
        binding.labelDistance.visibility = View.VISIBLE
        binding.paceText.visibility = View.VISIBLE
        binding.speedText.visibility = View.VISIBLE
        binding.accuracyText.visibility = View.VISIBLE
        binding.accuracyText.setTextColor(ContextCompat.getColor(this@MainActivity, R.color.rt_on_surface_variant))
        binding.liveMapView.visibility = View.GONE
        liveTargetSummary = ""
        liveProgressTick = 0
    }

    /** Updates the live map polyline from the service's in-memory GPS track. */
    private fun updateLiveMap() {
        val source = liveTrackSource ?: return
        val points = trackingService?.currentDisplayTrackSnapshot().orEmpty()
        if (points.size < 2) return
        if (points.size == liveMapLastPointCount) return
        liveMapLastPointCount = points.size
        val step = (points.size / 600).coerceAtLeast(1)
        val sampled = if (step > 1) {
            points.filterIndexed { index, _ -> index % step == 0 || index == points.lastIndex }
        } else points
        val lngLats = sampled.map { Point.fromLngLat(it.second, it.first) }
        source.setGeoJson(
            FeatureCollection.fromFeatures(listOf(Feature.fromGeometry(LineString.fromLngLats(lngLats))))
        )
        if (!liveMapCentered) {
            liveMapCentered = true
            val last = points.last()
            liveMap?.animateCamera(
                CameraUpdateFactory.newLatLngZoom(LatLng(last.first, last.second), 15.0),
                400,
            )
        }
    }

    /** Loads the nearest active target/goal and shows a compact live progress hint. */
    private fun refreshLiveTargets(svc: TrackingService) {
        if (liveProgressJob?.isActive == true) return
        val db = AppDatabase.getInstance(applicationContext as Application)
        liveProgressJob = lifecycleScope.launch {
            val summary = withContext(Dispatchers.IO) {
                runCatching {
                    val now = System.currentTimeMillis()
                    val elapsed = svc.currentElapsedMs()
                    val distance = svc.currentDistanceMeters()
                    val elapsedSec = elapsed / 1000L
                    val synthetic = RunRecord(
                        id = -1L,
                        startTimestamp = now - elapsed,
                        endTimestamp = now,
                        elapsedDurationSeconds = elapsedSec,
                        movingDurationSeconds = elapsedSec,
                        pausedDurationSeconds = 0L,
                        distanceMeters = distance,
                        originalDistanceMeters = distance,
                        averagePaceSecondsPerMeter = if (distance > 0.0) elapsed / 1000.0 / distance else 0.0,
                        averageSpeedMetersPerSecond = if (elapsed > 0L) distance / (elapsed / 1000.0) else 0.0,
                        elevationGainMeters = 0.0,
                        elevationLossMeters = 0.0,
                        stepCount = 0L,
                        trackingProfile = "",
                        trackingAlgorithmVersion = "",
                        activityType = svc.currentActivityType(),
                        createdAt = now,
                        modifiedAt = now,
                    )
                    val runs = db.runDao().getAllRuns().map { it.toRecord() } + synthetic
                    val parts = mutableListOf<String>()
                    db.targetDao().getAll()
                        .filter { !it.completed && it.periodEndMs > now }
                        .minByOrNull { it.periodEndMs }
                        ?.let { target ->
                            val pct = (TargetTracker(target).progress(runs, now) * 100).toInt().coerceIn(0, 100)
                            parts += "${target.kind.lowercase().replaceFirstChar { it.uppercase() }} $pct%"
                        }
                    db.goalDao().getAll()
                        .filter { !it.completed }
                        .minByOrNull { it.endMs }
                        ?.let { goal ->
                            val pct = (GoalEngine(goal).progress(runs, now) * 100).toInt().coerceIn(0, 100)
                            parts += "${goal.period.lowercase().replaceFirstChar { it.uppercase() }} $pct%"
                        }
                    parts.joinToString(" · ")
                }.getOrDefault("")
            }
            liveTargetSummary = summary
            binding.liveTargetText.text = summary
        }
    }

    private val serviceConnection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
            val binder = service as? TrackingService.LocalBinder ?: return
            trackingService = binder.getService()
            bound = true
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            trackingService = null
            bound = false
        }
    }

    private fun formatElapsed(ms: Long): String =
        dev.schrammel.personal_running_tracker.domain.units.Units.elapsedText(ms / 1000L)

    private val locationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { isGranted ->
        if (isGranted) {
            actuallyStartRun()
        } else {
            pendingIntervalStart = false
            binding.statusText.text = "Location permission required"
            showLocationPermissionRationale()
        }
    }

    private val activityRecognitionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) actuallyStartRun() else {
            pendingIntervalStart = false
            binding.statusText.text = "Activity recognition permission required for indoor tracking"
            showActivityRecognitionRationale()
        }
    }

    private fun showLocationPermissionRationale() {
        val canAskAgain = shouldShowRequestPermissionRationale(Manifest.permission.ACCESS_FINE_LOCATION)
        val builder = AlertDialog.Builder(this)
            .setTitle("Location is needed for outdoor runs")
            .setMessage(
                "Tracking uses GPS only while a run is active. Routes and history stay on this device, " +
                    "and recording works offline. If permission is permanently denied, enable Location " +
                    "for Personal Running Tracker in Android app settings."
            )
        if (canAskAgain) {
            builder.setPositiveButton("Grant") { _, _ ->
                locationPermissionLauncher.launch(Manifest.permission.ACCESS_FINE_LOCATION)
            }
        } else {
            builder.setPositiveButton("Open settings") { _, _ ->
                startActivity(
                    Intent(
                        android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                        android.net.Uri.parse("package:$packageName"),
                    )
                )
            }
        }
        builder.setNegativeButton("Not now", null).show()
    }

    private fun showActivityRecognitionRationale() {
        val canAskAgain = shouldShowRequestPermissionRationale(Manifest.permission.ACTIVITY_RECOGNITION)
        val builder = AlertDialog.Builder(this)
            .setTitle("Step tracking permission needed")
            .setMessage(
                "Indoor and stopwatch activities count steps with the phone's motion sensor. " +
                    "Step counts are stored only with the local run history."
            )
        if (canAskAgain) {
            builder.setPositiveButton("Grant") { _, _ ->
                activityRecognitionLauncher.launch(Manifest.permission.ACTIVITY_RECOGNITION)
            }
        } else {
            builder.setPositiveButton("Open settings") { _, _ ->
                startActivity(
                    Intent(
                        android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                        android.net.Uri.parse("package:$packageName"),
                    )
                )
            }
        }
        builder.setNegativeButton("Not now", null).show()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        MapLibre.getInstance(this)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)
        liveMapView = binding.liveMapView
        liveMapView.onCreate(savedInstanceState)
        liveMapView.getMapAsync { map ->
            liveMap = map
            map.setStyle(LIVE_MAP_STYLE) { style ->
                val source = GeoJsonSource("live-run-track-source", FeatureCollection.fromFeatures(emptyList()))
                style.addSource(source)
                liveTrackSource = source
                style.addLayer(
                    LineLayer("live-run-track-layer", "live-run-track-source").withProperties(
                        PropertyFactory.lineColor("#1B7F5C"),
                        PropertyFactory.lineWidth(4f),
                        PropertyFactory.lineJoin("round"),
                        PropertyFactory.lineCap("round"),
                    )
                )
            }
        }
        binding.configHeader.setOnClickListener {
            setConfigExpanded(binding.configContent.visibility != View.VISIBLE)
        }
        setConfigExpanded(savedInstanceState?.getBoolean("config_expanded") ?: false)
        pendingPhotoPath = savedInstanceState?.getString("pending_photo_path")
        pendingPhotoRunId = savedInstanceState?.getLong("pending_photo_run_id") ?: 0L

        val db = AppDatabase.getInstance(applicationContext as Application)
        repository = RunRepository(db)

        binding.titleText.text = "Personal Running Tracker"
        binding.statusText.text = "Ready"
        resetMetricPlaceholders()
        binding.profileText.text = "Tracking Profile: ${TrackingPreferences(this).trackingProfile}"

        binding.startButton.setOnClickListener { startRun() }
        binding.pauseButton.setOnClickListener { pauseRun() }
        binding.finishButton.setOnClickListener { finishRun() }
        binding.discardButton.setOnClickListener { discardRun() }
        binding.markButton.setOnClickListener {
            startService(Intent(this, TrackingService::class.java).apply {
                action = TrackingService.ACTION_MARK_RUN
            })
            binding.statusText.text = "Marker recorded"
        }
        binding.profileButton.setOnClickListener { showTrackingProfileDialog() }
        binding.intervalButton.setOnClickListener { showIntervalDialog() }
        binding.settingsButton.setOnClickListener {
            startActivity(android.content.Intent(this, SettingsActivity::class.java))
        }
        binding.activityTypeButton.setOnClickListener { showActivityTypeDialog() }
        binding.statsButton.setOnClickListener {
            startActivity(android.content.Intent(this, StatisticsActivity::class.java))
        }
        binding.targetsButton.setOnClickListener {
            startActivity(android.content.Intent(this, TargetsActivity::class.java))
        }
        binding.goalsButton.setOnClickListener {
            startActivity(android.content.Intent(this, GoalsActivity::class.java))
        }
        binding.routeButton.setOnClickListener {
            startActivity(android.content.Intent(this, RouteActivity::class.java))
        }
        binding.suggestedRoutesButton.setOnClickListener {
            startActivity(android.content.Intent(this, SuggestedRoutesActivity::class.java))
        }
        binding.offlineMapsButton.setOnClickListener {
            startActivity(android.content.Intent(this, OfflineMapsActivity::class.java))
        }
        binding.exportButton.setOnClickListener { exportData() }
        binding.importButton.setOnClickListener { importGpx() }
        binding.backupButton.setOnClickListener { backupData() }
        binding.restoreButton.setOnClickListener { restoreData() }
        binding.safetyContactsButton.setOnClickListener {
            startActivity(Intent(this, SafetyContactsActivity::class.java))
        }
        binding.shareLocationButton.setOnClickListener { shareLiveLocation() }
        binding.capturePhotoButton.setOnClickListener { captureRunPhoto() }
        musicController = MusicController(this) { state ->
            if (!isDestroyed) renderMediaState(state)
        }
        binding.mediaPreviousButton.setOnClickListener { musicController.dispatch(MediaCommand.PREVIOUS) }
        binding.lapButton.setOnClickListener {
            startService(Intent(this, TrackingService::class.java).apply {
                action = TrackingService.ACTION_LAP
            })
        }
        binding.mediaPlayPauseButton.setOnClickListener {
            musicController.dispatch(MediaCommand.forPlaybackState(mediaState.isPlaying))
        }
        binding.mediaNextButton.setOnClickListener {
            musicController.dispatch(MediaCommand.NEXT)
        }
        renderMediaState(MediaPlaybackState())
        setupHistoryList()
        refreshActiveRouteLabel()
        // Initialize activity type button text
        val prefs = TrackingPreferences(this)
        val currentLabels = mapOf(
            "OUTDOOR_RUN" to "Outdoor",
            "TREADMILL" to "Treadmill",
            "ELLIPTICAL" to "Elliptical",
            "WEIGHT_ROOM" to "Weight room",
            "STOPWATCH" to "Stopwatch",
        )
        val current = currentLabels[prefs.defaultActivityType] ?: "Outdoor"
        updateActivityTypeButton(current)
        binding.runHistoryList.setOnItemClickListener { _, _, position, _ ->
            val run = displayedRuns.getOrNull(position) ?: return@setOnItemClickListener
            startActivity(
                android.content.Intent(this, RunDetailActivity::class.java)
                    .putExtra(RunDetailActivity.EXTRA_RUN_ID, run.id)
            )
        }

        bindService(
            Intent(this, TrackingService::class.java),
            serviceConnection,
            Context.BIND_AUTO_CREATE
        )
        uiHandler.post(uiTicker)
        showFirstRunGuidance()
    }

    private fun showFirstRunGuidance() {
        val prefs = TrackingPreferences(this)
        if (prefs.onboardingShown) return
        AlertDialog.Builder(this)
            .setTitle("Your first run")
            .setMessage(
                "Tap Start to begin tracking. Android will ask for location permission; " +
                    "location is recorded only while a run is active and works offline. " +
                    "Keep the notification visible during a run, and tap Finish to save it. " +
                    "Your history stays on this device."
            )
            .setNegativeButton("Later") { _, _ -> prefs.onboardingShown = true }
            .setPositiveButton("Start a run") { _, _ ->
                prefs.onboardingShown = true
                startRun()
            }
            .show()
    }

    override fun onStart() {
        super.onStart()
        liveMapView.onStart()
    }

    override fun onPause() {
        liveMapView.onPause()
        super.onPause()
    }

    override fun onDestroy() {
        uiHandler.removeCallbacks(uiTicker)
        musicController.stop()
        liveMapView.onDestroy()
        if (bound) {
            unbindService(serviceConnection)
            bound = false
        }
        super.onDestroy()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putString("pending_photo_path", pendingPhotoPath)
        outState.putLong("pending_photo_run_id", pendingPhotoRunId)
        outState.putBoolean("config_expanded", binding.configContent.visibility == View.VISIBLE)
        liveMapView.onSaveInstanceState(outState)
        super.onSaveInstanceState(outState)
    }

    override fun onLowMemory() {
        super.onLowMemory()
        liveMapView.onLowMemory()
    }

    override fun onStop() {
        musicController.stop()
        liveMapView.onStop()
        super.onStop()
    }

    override fun onResume() {
        super.onResume()
        liveMapView.onResume()
        refreshActiveRouteLabel()
        refreshHistoryFromDatabase()
        val prefs = TrackingPreferences(this)
        binding.profileText.text = "Tracking Profile: ${prefs.trackingProfile}"
        if (prefs.mediaControlsEnabled) {
            musicController.start()
            musicController.refresh()
        } else {
            musicController.stop()
            renderMediaState(MediaPlaybackState())
        }
    }

    /** Shows the route selected for off-route monitoring, refreshed after returning from RouteActivity. */
    private fun refreshActiveRouteLabel() {
        val routeId = TrackingPreferences(this).activeRouteId
        if (routeId <= 0L) {
            binding.activeRouteText.text = "No route selected"
            return
        }
        lifecycleScope.launch {
            val db = AppDatabase.getInstance(applicationContext as Application)
            val route = kotlinx.coroutines.withContext(Dispatchers.IO) { db.routeDao().getById(routeId) }
            binding.activeRouteText.text = route?.let { "Route: ${it.name}" } ?: "No route selected"
        }
    }

    private fun exportData() {
        exportFolderPicker.launch(null)
    }

    private fun exportDataTo(folderUri: android.net.Uri) {
        lifecycleScope.launch(Dispatchers.IO) {
            try {
                val exporter = CsvExporter()
                val folder = DocumentFile.fromTreeUri(this@MainActivity, folderUri)
                    ?: throw IllegalStateException("The selected folder could not be opened.")
                val db = AppDatabase.getInstance(applicationContext as Application)
                val runEntities = db.runDao().observeAllRuns().first()
                val allRuns = runEntities.map { it.toRecord() }
                createDocument(folder, "runs.csv", "text/csv", exporter.exportRuns(allRuns))
                val diagnostics = AppDatabase.getInstance(applicationContext as Application)
                    .runDiagnosticDao().getAllDiagnostics()
                createDocument(folder, "run_diagnostics.csv", "text/csv", exporter.exportDiagnostics(diagnostics))
                val jsonGps = allRuns.associate { run -> run.id to db.gpsDao().getGpsForRun(run.id) }
                val jsonSplits = allRuns.flatMap { db.splitDao().getSplitsForRun(it.id) }
                val jsonEvents = allRuns.flatMap { db.runEventDao().getEventsForRun(it.id) }
                createDocument(
                    folder,
                    "runs.json",
                    "application/json",
                    dev.schrammel.personal_running_tracker.data.JsonExporter().export(
                        allRuns, jsonGps, diagnostics, jsonSplits, jsonEvents,
                    ),
                )
                createDocument(folder, "tracking_tuning.csv", "text/csv", exporter.exportTuning(TrackingPreferences(this@MainActivity)))
                createDocument(folder, "run_splits.csv", "text/csv", exporter.exportSplits(jsonSplits))
                val gpx = GpxExporter()
                var gpxCount = 0
                allRuns.forEach { run ->
                    val gps = db.gpsDao().getGpsForRun(run.id)
                    if (gps.size >= 2) {
                        createDocument(
                            folder,
                            "run-${run.id}.gpx",
                            "application/gpx+xml",
                            gpx.toGpx(run.id, gps.map { it.toObservation() }),
                        )
                        gpxCount++
                    }
                }
                kotlinx.coroutines.withContext(Dispatchers.Main) {
                    binding.statusText.text = "Exported 5 data files and $gpxCount GPX files to the selected folder."
                }
            } catch (e: Exception) {
                kotlinx.coroutines.withContext(Dispatchers.Main) {
                    binding.statusText.text = "Export failed: ${e.message}"
                }
            }
        }
    }

    private fun createDocument(folder: DocumentFile, name: String, mimeType: String, contents: String) {
        val document = folder.createFile(mimeType, name)
            ?: throw IllegalStateException("Could not create $name in the selected folder.")
        contentResolver.openOutputStream(document.uri, "w")?.bufferedWriter(Charsets.UTF_8)?.use {
            it.write(contents)
        } ?: throw IllegalStateException("Could not write $name.")
    }

    private fun backupData() {
        if (trackingService?.isRunningFlag() == true) {
            binding.statusText.text = "Finish the current run before creating a backup."
            return
        }
        requestBackupPassword(confirm = true) { password ->
            lifecycleScope.launch(Dispatchers.IO) {
                try {
                    val file = BackupManager(this@MainActivity).createBackup(password)
                    kotlinx.coroutines.withContext(Dispatchers.Main) {
                        pendingBackupFile = file
                        backupDestinationPicker.launch(file.name)
                    }
                } catch (error: Exception) {
                    kotlinx.coroutines.withContext(Dispatchers.Main) {
                        binding.statusText.text = "Backup failed: ${error.message}"
                    }
                }
            }
        }
    }

    private fun restoreData() {
        backupSourcePicker.launch(arrayOf("application/octet-stream", "application/zip", "application/x-zip-compressed"))
    }

    private fun prepareBackupRestore(uri: android.net.Uri) {
        val imported = File(cacheDir, "selected-backup-${System.currentTimeMillis()}.prtbackup")
        lifecycleScope.launch(Dispatchers.IO) {
            try {
                contentResolver.openInputStream(uri)?.use { input -> imported.outputStream().use { input.copyTo(it) } }
                    ?: throw IllegalStateException("The selected backup could not be opened.")
                val manager = BackupManager(this@MainActivity)
                kotlinx.coroutines.withContext(Dispatchers.Main) {
                    if (manager.isPasswordProtectedBackup(imported)) {
                        requestBackupPassword(confirm = false) { password -> restoreBackupFile(imported, password) }
                    } else {
                        androidx.appcompat.app.AlertDialog.Builder(this@MainActivity)
                            .setTitle("Restore older backup?")
                            .setMessage("This backup is not password-protected. Its database will be encrypted when restored.")
                            .setNegativeButton("Cancel") { _, _ -> imported.delete() }
                            .setPositiveButton("Restore") { _, _ -> restoreBackupFile(imported, null) }
                            .show()
                    }
                }
            } catch (error: Exception) {
                kotlinx.coroutines.withContext(Dispatchers.Main) {
                    binding.statusText.text = "Restore failed: ${error.message}"
                }
                imported.delete()
            }
        }
    }

    private fun restoreBackupFile(file: File, password: String?) {
        lifecycleScope.launch(Dispatchers.IO) {
            try {
                val ok = BackupManager(this@MainActivity).restoreBackup(file, password)
                kotlinx.coroutines.withContext(Dispatchers.Main) {
                    binding.statusText.text = if (ok) {
                        "Backup restored. Restart the app to load the restored data."
                    } else "Restore failed. Check the file and password; existing data was kept."
                }
            } catch (error: Exception) {
                kotlinx.coroutines.withContext(Dispatchers.Main) {
                    binding.statusText.text = "Restore failed: ${error.message}"
                }
            } finally {
                file.delete()
            }
        }
    }

    private fun requestBackupPassword(confirm: Boolean, onPassword: (String) -> Unit) {
        val password = EditText(this).apply {
            hint = "Backup password (12+ characters)"
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD or android.text.InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        }
        val confirmation = if (confirm) EditText(this).apply {
            hint = "Confirm backup password"
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD or android.text.InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        } else null
        val fields = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val sidePadding = (24 * resources.displayMetrics.density).toInt()
            setPadding(sidePadding, 8, sidePadding, 0)
            addView(password)
            confirmation?.let { addView(it) }
        }
        val dialog = androidx.appcompat.app.AlertDialog.Builder(this)
            .setTitle(if (confirm) "Protect backup" else "Unlock backup")
            .setMessage("The password encrypts your backup. You will need it to restore the file.")
            .setView(fields)
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Continue", null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(androidx.appcompat.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val value = password.text.toString()
                when {
                    value.length < 12 -> password.error = "Use at least 12 characters."
                    confirmation != null && confirmation.text.toString() != value ->
                        confirmation.error = "Passwords do not match."
                    else -> {
                        dialog.dismiss()
                        onPassword(value)
                    }
                }
            }
        }
        dialog.show()
    }

    private val gpxImportPicker = registerForActivityResult(
        ActivityResultContracts.OpenMultipleDocuments()
    ) { uris ->
        if (uris.isNotEmpty()) importGpxFrom(uris)
    }

    private fun importGpx() {
        gpxImportPicker.launch(arrayOf("application/gpx+xml", "application/xml", "text/xml", "*/*"))
    }

    private fun importGpxFrom(uris: List<android.net.Uri>) {
        lifecycleScope.launch(Dispatchers.IO) {
            val failures = mutableListOf<String>()
            var imported = 0
            uris.forEachIndexed { index, uri ->
                try {
                    val maxMb = dev.schrammel.personal_running_tracker.settings.TrackingPreferences(this@MainActivity).importMaxMb
                    val importPrefs = dev.schrammel.personal_running_tracker.settings.TrackingPreferences(this@MainActivity)
                    val text = contentResolver.openInputStream(uri)?.bufferedReader()?.use { reader ->
                        val sb = StringBuilder()
                        val buf = CharArray(8192)
                        while (true) {
                            val n = reader.read(buf)
                            if (n < 0) break
                            sb.append(buf, 0, n)
                            if (sb.length > maxMb * 1_000_000) {
                                throw IllegalArgumentException("GPX file too large (limit $maxMb MB)")
                            }
                        }
                        sb.toString()
                    } ?: throw IllegalStateException("Cannot read selected file")
                    val result = GpxImporter().importGpx(
                        text,
                        runId = System.currentTimeMillis() + index,
                        smoothTrack = importPrefs.importSmoothingEnabled,
                        smoothingWindowMs = importPrefs.tuningGpsSmoothingWindowMs,
                        smoothingStddevMs = importPrefs.tuningGpsSmoothingStddevMs,
                    )
                    val db = AppDatabase.getInstance(applicationContext as Application)
                    db.withTransaction {
                        db.runDao().insertRun(result.run.toEntity())
                        result.gpsObservations.forEach { obs ->
                            db.gpsDao().insertGps(
                                dev.schrammel.personal_running_tracker.data.GpsEntity(
                                    runId = obs.runId, timestamp = obs.timestamp,
                                    latitude = obs.latitude, longitude = obs.longitude,
                                    altitudeMeters = obs.altitudeMeters,
                                    horizontalAccuracyMeters = obs.horizontalAccuracyMeters,
                                    verticalAccuracyMeters = obs.verticalAccuracyMeters,
                                    speedMetersPerSecond = obs.speedMetersPerSecond,
                                    bearingDegrees = obs.bearingDegrees,
                                    provider = obs.provider, measurementQuality = obs.measurementQuality,
                                )
                            )
                        }
                    }
                    imported++
                } catch (e: Exception) {
                    failures += "${index + 1}: ${e.message ?: "invalid GPX"}"
                }
            }
            kotlinx.coroutines.withContext(Dispatchers.Main) {
                binding.statusText.text = buildString {
                    append("Imported $imported of ${uris.size} GPX files")
                    if (failures.isNotEmpty()) append("; skipped ${failures.joinToString()}")
                }
            }
        }
    }

    private var filterDays: Int? = null
    private var displayedRuns: List<dev.schrammel.personal_running_tracker.model.RunRecord> = emptyList()
    private lateinit var historyAdapter: HistoryAdapter
    private val thumbnailsLoading = mutableSetOf<Long>()

    private fun setupHistoryList() {
        historyAdapter = HistoryAdapter(this)
        binding.runHistoryList.adapter = historyAdapter
        lifecycleScope.launch {
            try {
                repository.allRuns.collect { runs ->
                    android.util.Log.d("MainActivity", "History flow emitted ${runs.size} runs")
                    applyHistoryFilter(runs)
                }
            } catch (error: Throwable) {
                // A dead collector must not hide saved runs; reload from the DB.
                android.util.Log.e("MainActivity", "History stream failed", error)
                refreshHistoryFromDatabase()
            }
        }
        // Always paint from the database on open as well. The stream above is the
        // live path, but a stuck/closed Room invalidation flow previously left the
        // list empty even though the run was committed.
        refreshHistoryFromDatabase()
        binding.filterButton.setOnClickListener { showFilterDialog() }
    }

    private var historyRefreshJob: kotlinx.coroutines.Job? = null

    /** Reads runs straight from the database and renders them, independent of the live flow. */
    private fun refreshHistoryFromDatabase() {
        historyRefreshJob = lifecycleScope.launch {
            val runs = withContext(Dispatchers.IO) {
                runCatching {
                    AppDatabase.getInstance(applicationContext as Application)
                        .runDao().getAllRuns().map { it.toRecord() }
                }.onFailure { error ->
                    android.util.Log.e("MainActivity", "Could not load run history", error)
                }.getOrElse { _ -> emptyList<dev.schrammel.personal_running_tracker.model.RunRecord>() }
            }
            android.util.Log.d("MainActivity", "Direct DB query returned ${runs.size} runs")
            applyHistoryFilter(runs)
        }
    }

    private fun applyHistoryFilter(runs: List<dev.schrammel.personal_running_tracker.model.RunRecord>) {
        android.util.Log.d("MainActivity", "applyHistoryFilter: runs=${runs.size}, filterDays=$filterDays")
        val prefs = TrackingPreferences(this)
        val units = dev.schrammel.personal_running_tracker.domain.units.Units
        displayedRuns = runs.filter { run ->
            filterDays == null ||
                run.startTimestamp >= System.currentTimeMillis() - filterDays!! * 86_400_000L
        }
        // Empty state (Strava-style): guide a first-time user or explain the filter
        binding.emptyHistoryText.visibility =
            if (displayedRuns.isEmpty()) View.VISIBLE else View.GONE
        binding.emptyHistoryText.text = if (runs.isEmpty())
            "No runs yet — hit Start Run to record your first one."
        else "No runs in this period."
        android.util.Log.d("MainActivity", "applyHistoryFilter: displayedRuns=${displayedRuns.size}, emptyTextVisible=${binding.emptyHistoryText.visibility == View.VISIBLE}")
        val fmt = java.text.SimpleDateFormat("MMM d HH:mm", java.util.Locale.US)
        historyAdapter.setRows(displayedRuns.map { run ->
            val name = run.notes.lineSequence().firstOrNull { it.isNotBlank() }?.take(30)
                ?: "Run ${run.id}"
            HistoryAdapter.Row(
                runId = run.id,
                title = name,
                subtitle = fmtUs("%s  •  %.2f %s  •  %s", 
                    fmt.format(java.util.Date(run.startTimestamp)),
                    units.distance(run.distanceMeters, prefs.distanceUnit.name),
                    units.distanceLabel(prefs.distanceUnit.name),
                    units.durationText(run.elapsedDurationSeconds),
                ),
            )
        })
        // With stable IDs the ListView otherwise keeps the previous anchor item visible
        // after new runs are prepended, hiding the newest run. Show the newest run at top.
        if (displayedRuns.isNotEmpty()) binding.runHistoryList.setSelection(0)
        // Render route thumbnails lazily, off the main thread
        val db = AppDatabase.getInstance(applicationContext as Application)
        for (run in displayedRuns) {
            if (historyAdapter.hasThumbnail(run.id) || !thumbnailsLoading.add(run.id)) continue
            lifecycleScope.launch(Dispatchers.IO) {
                val points = db.gpsDao().getGpsForRun(run.id)
                val bitmap = if (points.size >= 2) {
                    // Sample to at most 200 points for the tiny canvas
                    val step = maxOf(1, points.size / 200)
                    HistoryAdapter.renderThumbnail(points.filterIndexed { i, _ -> i % step == 0 })
                } else null
                if (bitmap != null) {
                    kotlinx.coroutines.withContext(Dispatchers.Main) {
                        historyAdapter.setThumbnail(run.id, bitmap)
                    }
                }
                thumbnailsLoading.remove(run.id)
            }
        }
    }

    private fun showFilterDialog() {
        val options = arrayOf("All", "Last 7 days", "Last 30 days", "Last 90 days")
        val values = listOf<Int?>(null, 7, 30, 90)
        androidx.appcompat.app.AlertDialog.Builder(this)
            .setTitle("Filter history")
            .setSingleChoiceItems(options, values.indexOf(filterDays)) { dialog, which ->
                filterDays = values[which]
                binding.filterButton.text = "Filter: ${options[which]}"
                dialog.dismiss()
                lifecycleScope.launch {
                    repository.allRuns.first().let { runs -> applyHistoryFilter(runs) }
                }
            }
            .show()
    }

    private fun showTrackingProfileDialog() {
        val prefs = TrackingPreferences(this)
        val options = arrayOf("Saver", "Balanced", "High Accuracy")
        // Single-choice items carry their descriptions in the label: AlertDialog cannot
        // display both a setMessage text and a single-choice list (message hides the list).
        val labels = arrayOf(
            "Saver — fewer GPS fixes, lowest battery drain",
            "Balanced — adaptive GPS and sensor fusion",
            "High Accuracy — most frequent fixes, highest battery use",
        )
        val checked = options.indexOf(prefs.trackingProfile).coerceAtLeast(0)
        AlertDialog.Builder(this)
            .setTitle("Tracking profile")
            .setSingleChoiceItems(labels, checked) { dialog, which ->
                val selected = options[which]
                prefs.trackingProfile = selected
                binding.profileText.text = "Tracking Profile: $selected"
                dialog.dismiss()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun showActivityTypeDialog() {
        val prefs = TrackingPreferences(this)
        val options = arrayOf("Outdoor", "Treadmill", "Elliptical", "Weight room", "Stopwatch")
        val currentLabels = mapOf(
            "OUTDOOR_RUN" to "Outdoor",
            "TREADMILL" to "Treadmill",
            "ELLIPTICAL" to "Elliptical",
            "WEIGHT_ROOM" to "Weight room",
            "STOPWATCH" to "Stopwatch",
        )
        val current = currentLabels[prefs.defaultActivityType] ?: "Outdoor"
        val checked = options.indexOf(current).coerceAtLeast(0)
        AlertDialog.Builder(this)
            .setTitle("Activity type")
            .setSingleChoiceItems(options, checked) { dialog, which ->
                val selected = options[which]
                prefs.defaultActivityType = selected.uppercase().replace(" ", "_")
                updateActivityTypeButton(selected)
                dialog.dismiss()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun updateActivityTypeButton(label: String) {
        binding.activityTypeButton.text = "Activity: $label"
    }

    private fun startRun() {
        pendingIntervalStart = false
        continueStartRun()
    }

    private fun startIntervalRun() {
        pendingIntervalStart = true
        continueStartRun()
    }

    private fun continueStartRun() {
        val activityType = TrackingPreferences(this).defaultActivityType
        if (activityType != "OUTDOOR_RUN") {
            if (android.os.Build.VERSION.SDK_INT < 29 ||
                ContextCompat.checkSelfPermission(this, Manifest.permission.ACTIVITY_RECOGNITION) == PackageManager.PERMISSION_GRANTED) {
                actuallyStartRun()
            } else {
                activityRecognitionLauncher.launch(Manifest.permission.ACTIVITY_RECOGNITION)
            }
            return
        }
        val granted = ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION)
        if (granted == PackageManager.PERMISSION_GRANTED) {
            actuallyStartRun()
        } else {
            locationPermissionLauncher.launch(Manifest.permission.ACCESS_FINE_LOCATION)
        }
    }

    private fun shareLiveLocation() {
        val coordinates = trackingService?.currentCoordinates()
        if (coordinates == null) {
            android.widget.Toast.makeText(this, "No GPS location is available for this activity yet", android.widget.Toast.LENGTH_LONG).show()
            return
        }
        val (latitude, longitude) = coordinates
        val mapLink = "https://maps.google.com/?q=$latitude,$longitude"
        val message = "My current running location: $latitude, $longitude\n$mapLink"
        lifecycleScope.launch {
            val contacts = withContext(Dispatchers.IO) {
                AppDatabase.getInstance(applicationContext as Application).safetyContactDao().getAll()
            }
            if (contacts.isEmpty()) {
                openGeneralShareSheet(message)
                return@launch
            }
            val options = contacts.map { contact ->
                listOfNotNull(contact.name, contact.phone.takeIf { it.isNotBlank() }, contact.email.takeIf { it.isNotBlank() })
                    .joinToString(" · ")
            } + "Other apps…"
            AlertDialog.Builder(this@MainActivity).setTitle("Share location")
                .setItems(options.toTypedArray()) { _, which ->
                    if (which == contacts.size) openGeneralShareSheet(message)
                    else openContactComposer(contacts[which], message)
                }.setNegativeButton("Cancel", null).show()
        }
    }

    private fun captureRunPhoto() {
        val service = trackingService
        if (service?.isRunningFlag() != true || !TrackingPreferences(this).photosDuringRunEnabled) return
        val runId = service.currentRunId()
        val directory = File(filesDir, "run_photos")
        if (!directory.exists() && !directory.mkdirs()) {
            android.widget.Toast.makeText(this, "Could not prepare private photo storage", android.widget.Toast.LENGTH_SHORT).show()
            return
        }
        val file = File(directory, "run_${runId}_${System.currentTimeMillis()}.jpg")
        val uri = runCatching {
            androidx.core.content.FileProvider.getUriForFile(this, "$packageName.fileprovider", file)
        }.getOrElse {
            android.widget.Toast.makeText(this, "Could not open the camera", android.widget.Toast.LENGTH_SHORT).show()
            return
        }
        pendingPhotoPath = file.absolutePath
        pendingPhotoRunId = runId
        binding.capturePhotoButton.isEnabled = false
        runCatching { photoCaptureLauncher.launch(uri) }.onFailure {
            pendingPhotoPath = null
            pendingPhotoRunId = 0L
            binding.capturePhotoButton.isEnabled = true
            file.delete()
            android.widget.Toast.makeText(this, "Could not open the camera", android.widget.Toast.LENGTH_SHORT).show()
        }
    }

    private fun openGeneralShareSheet(message: String) {
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, message)
        }
        startActivity(Intent.createChooser(send, "Share live location"))
    }

    private fun openContactComposer(contact: dev.schrammel.personal_running_tracker.data.SafetyContactEntity, message: String) {
        val intent = if (contact.email.isNotBlank()) {
            Intent(Intent.ACTION_SENDTO, android.net.Uri.fromParts("mailto", contact.email, null)).apply {
                putExtra(Intent.EXTRA_SUBJECT, "My running location")
                putExtra(Intent.EXTRA_TEXT, message)
            }
        } else {
            Intent(Intent.ACTION_SENDTO, android.net.Uri.fromParts("smsto", contact.phone, null)).apply {
                putExtra("sms_body", message)
            }
        }
        if (intent.resolveActivity(packageManager) != null) {
            startActivity(intent)
        } else {
            android.widget.Toast.makeText(this, "No messaging app is available", android.widget.Toast.LENGTH_SHORT).show()
        }
    }

    private fun actuallyStartRun() {
        liveMapCentered = false
        liveMapLastPointCount = -1
        liveTrackSource?.setGeoJson(FeatureCollection.fromFeatures(emptyList()))
        val startIntent = Intent(this, TrackingService::class.java).apply {
            action = TrackingService.ACTION_START_RUN
            if (pendingIntervalStart) putExtra(TrackingService.EXTRA_START_INTERVAL, true)
        }
        pendingIntervalStart = false
        startService(startIntent)
        binding.statusText.text = "Tracking…"
        resetMetricPlaceholders()
        binding.elapsedText.text = "00:00"
    }

    private fun showIntervalDialog() {
        val prefs = TrackingPreferences(this)
        val workInput = EditText(this).apply {
            hint = "Work seconds (15–600)"
            inputType = android.text.InputType.TYPE_CLASS_NUMBER
            setText(prefs.intervalWorkSeconds.toString())
        }
        val restInput = EditText(this).apply {
            hint = "Rest seconds (0–300)"
            inputType = android.text.InputType.TYPE_CLASS_NUMBER
            setText(prefs.intervalRestSeconds.toString())
        }
        val repeatsInput = EditText(this).apply {
            hint = "Repeats (1–30)"
            inputType = android.text.InputType.TYPE_CLASS_NUMBER
            setText(prefs.intervalRepeats.toString())
        }
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(56, 24, 56, 0)
            addView(android.widget.TextView(this@MainActivity).apply {
                text = "Work/rest intervals are announced with beeps and spoken cues. " +
                    "Pauses pause the interval clock."
                textSize = 13f
                setPadding(0, 0, 0, 12)
            })
            addView(workInput)
            addView(restInput)
            addView(repeatsInput)
        }
        AlertDialog.Builder(this)
            .setTitle("Interval workout")
            .setView(container)
            .setPositiveButton("Start") { _, _ ->
                val work = workInput.text.toString().toIntOrNull() ?: prefs.intervalWorkSeconds
                val rest = restInput.text.toString().toIntOrNull() ?: prefs.intervalRestSeconds
                val repeats = repeatsInput.text.toString().toIntOrNull() ?: prefs.intervalRepeats
                prefs.intervalWorkSeconds = work
                prefs.intervalRestSeconds = rest
                prefs.intervalRepeats = repeats
                startIntervalRun()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun pauseRun() {
        val svc = trackingService
        val action = if (svc?.isPausedFlag() == true) TrackingService.ACTION_RESUME_RUN
        else TrackingService.ACTION_PAUSE_RUN
        startService(Intent(this, TrackingService::class.java).apply { this.action = action })
        binding.statusText.text = if (action == TrackingService.ACTION_RESUME_RUN) "Resumed" else "Paused"
    }

    private fun finishRun() {
        val svc = trackingService
        if (svc?.isRunningFlag() == true) {
            androidx.appcompat.app.AlertDialog.Builder(this)
                .setTitle("Finish run?")
                .setMessage("The current run will be saved.")
                .setPositiveButton("Finish") { _, _ -> actuallyFinishRun() }
                .setNegativeButton("Keep running", null)
                .show()
        } else {
            actuallyFinishRun()
        }
    }

    private fun actuallyFinishRun() {
        val finishedAt = System.currentTimeMillis()
        startService(Intent(this, TrackingService::class.java).apply {
            action = TrackingService.ACTION_FINISH_RUN
        })
        binding.statusText.text = "Run finished"
        lifecycleScope.launch {
            // The service writes the run asynchronously. Query the database directly
            // rather than trusting the bound service or the live history flow: either
            // one can be gone if the service was recreated while the activity was away.
            val db = AppDatabase.getInstance(applicationContext as Application)
            var summary: dev.schrammel.personal_running_tracker.data.RunEntity? = null
            var diag: dev.schrammel.personal_running_tracker.data.RunDiagnostic? = null
            var attempts = 0
            while (summary == null && attempts < 20) {
                attempts++
                kotlinx.coroutines.delay(400)
                summary = withContext(Dispatchers.IO) {
                    db.runDao().getAllRuns().firstOrNull { it.createdAt >= finishedAt }
                }
                diag = summary?.let {
                    withContext(Dispatchers.IO) {
                        db.runDiagnosticDao().getDiagnosticByRunId(it.id)
                    }
                }
            }
            refreshHistoryFromDatabase()
            summary?.let { showRunSummary(it, diag) }
            if (summary == null) {
                binding.statusText.text = "Run was not saved — check the notification"
            }
        }
    }

    private fun discardRun() {
        val svc = trackingService
        if (svc?.isRunningFlag() == true) {
            androidx.appcompat.app.AlertDialog.Builder(this)
                .setTitle("Discard run?")
                .setMessage("All data from the current run will be lost. This cannot be undone.")
                .setPositiveButton("Discard") { _, _ -> actuallyDiscardRun() }
                .setNegativeButton("Keep running", null)
                .show()
        } else {
            actuallyDiscardRun()
        }
    }

    private fun actuallyDiscardRun() {
        startService(Intent(this, TrackingService::class.java).apply {
            action = TrackingService.ACTION_DISCARD_RUN
        })
        binding.statusText.text = "Run discarded"
        resetMetricPlaceholders()
    }

    private fun showRunSummary(
            run: dev.schrammel.personal_running_tracker.data.RunEntity,
            diag: dev.schrammel.personal_running_tracker.data.RunDiagnostic?,
        ) {
            val prefs = TrackingPreferences(this)
            val units = dev.schrammel.personal_running_tracker.domain.units.Units
            val name = run.notes.lineSequence().firstOrNull { it.isNotBlank() }?.take(40) ?: "Run Summary"
            // Primary speed/pace metric respects the user's PACE/SPEED display setting.
            val primaryLabel = units.primaryMetricLabel(prefs.speedDisplayMode.name)
            val avgPrimary = units.speedOrPaceText(
                run.averageSpeedMetersPerSecond,
                run.averagePaceSecondsPerMeter,
                prefs.speedDisplayMode.name, prefs.paceUnit.name, prefs.distanceUnit.name)
            val metricsText = buildString {
                append(fmtUs("Distance: %.2f %s\n", 
                    units.distance(run.distanceMeters, prefs.distanceUnit.name),
                    units.distanceLabel(prefs.distanceUnit.name)))
                append(fmtUs("Duration: %s\n", units.durationText(run.elapsedDurationSeconds)))
                append(fmtUs("Moving: %s\n", units.durationText(run.movingDurationSeconds)))
                append(fmtUs("Paused: %s\n", units.durationText(run.pausedDurationSeconds)))
                // Run/walk breakdown (ultra #5)
                if (run.runningDurationSeconds > 0 || run.walkingDurationSeconds > 0) {
                    append(fmtUs("Running: %s\n", units.durationText(run.runningDurationSeconds)))
                    append(fmtUs("Walking: %s\n", units.durationText(run.walkingDurationSeconds)))
                }
                append(fmtUs("Avg %-10s %s\n", "$primaryLabel:", avgPrimary))
                append(fmtUs("Steps: %d\n", run.stepCount))
                if (run.elevationGainMeters > 0 || run.elevationLossMeters > 0) {
                    append(fmtUs("Elevation: +%.0f m / −%.0f m\n", 
                        run.elevationGainMeters, run.elevationLossMeters))
                }
                if (diag != null) {
                    append(fmtUs("\nBattery: %s%% used (start %s%%, end %s%%)\n", 
                        diag.batteryConsumedPercent.toString(),
                        diag.batteryStartPercent?.toString() ?: "?",
                        diag.batteryEndPercent?.toString() ?: "?"))
                    append(fmtUs("GPS fixes: %d, sensor samples: %d\n", diag.gpsFixCount, diag.sensorFixCount))
                    append(fmtUs("Raw GPS vs fused distance: %+.1f m\n", diag.fusedVsGpsDeltaMeters))
                    append(fmtUs("Max GPS error: %.0f m (rating %s/5)", 
                        diag.maxAccuracyMeters ?: 0f,
                        diag.accuracyRating?.toString() ?: "?"))
                }
            }
        // Strava-style save sheet: metrics + editable run name
        val container = android.widget.LinearLayout(this).apply {
            orientation = android.widget.LinearLayout.VERTICAL
            setPadding(56, 24, 56, 0)
        }
        container.addView(TextView(this@MainActivity).apply {
            text = metricsText
            textSize = 14f
            setPadding(0, 0, 0, 16)
        })
        var selectedFeelRating: Int? = run.feelRating
        if (prefs.askRunFeelEnabled) {
            container.addView(TextView(this@MainActivity).apply {
                text = "How did this run feel?"
                textSize = 15f
                setPadding(0, 0, 0, 4)
            })
            val smileys = listOf("😄", "🙂", "😐", "🙁", "😢")
            val smileyViews = mutableListOf<TextView>()
            val smileyRow = LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = android.view.Gravity.CENTER
                setPadding(0, 0, 0, 12)
            }
            fun updateSmileySelection() {
                smileyViews.forEachIndexed { index, textView ->
                    val rating = 5 - index
                    textView.alpha = if (rating == selectedFeelRating) 1f else 0.55f
                    textView.isSelected = rating == selectedFeelRating
                }
            }
            smileys.forEachIndexed { index, emoji ->
                val textView = TextView(this@MainActivity).apply {
                    text = emoji
                    textSize = 28f
                    gravity = android.view.Gravity.CENTER
                    setPadding(5, 5, 5, 5)
                    contentDescription = "Feel rating ${5 - index} of 5"
                    setOnClickListener {
                        selectedFeelRating = 5 - index
                        updateSmileySelection()
                    }
                }
                smileyViews += textView
                smileyRow.addView(textView)
            }
            updateSmileySelection()
            container.addView(smileyRow)
        }
        val defaultName = java.text.SimpleDateFormat("EEE MMM d", java.util.Locale.US)
            .format(java.util.Date(run.startTimestamp)) + " run"
        val nameInput = android.widget.EditText(this@MainActivity).apply {
            hint = "Run name"
            setText(defaultName)
            setSelection(defaultName.length)
        }
        container.addView(nameInput)
        androidx.appcompat.app.AlertDialog.Builder(this)
            .setTitle("Save run")
            .setView(container)
            .setPositiveButton("Save") { _, _ ->
                // Name-your-run flow (Strava-style): the name becomes the run's
                // title in the history list; originals are untouched.
                val typed = nameInput.text.toString().trim()
                lifecycleScope.launch(Dispatchers.IO) {
                    AppDatabase.getInstance(applicationContext as Application).runDao().updateRun(
                        run.copy(
                            notes = typed.ifBlank { run.notes },
                            feelRating = if (prefs.askRunFeelEnabled) selectedFeelRating else run.feelRating,
                            modifiedAt = System.currentTimeMillis(),
                        )
                    )
                    withContext(Dispatchers.Main) { refreshHistoryFromDatabase() }
                }
            }
            .setNegativeButton("Close", null)
            .show()
    }
}
