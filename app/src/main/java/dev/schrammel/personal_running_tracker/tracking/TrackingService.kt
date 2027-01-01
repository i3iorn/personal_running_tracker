package dev.schrammel.personal_running_tracker.tracking

import android.app.*
import android.content.Context
import android.content.Intent
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.IBinder
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.room.withTransaction
import dev.schrammel.personal_running_tracker.data.AppDatabase
import dev.schrammel.personal_running_tracker.data.GpsEntity
import dev.schrammel.personal_running_tracker.data.RunEntity
import dev.schrammel.personal_running_tracker.domain.PersonalBestTracker
import dev.schrammel.personal_running_tracker.domain.gps.LiveTrackSmoother
import dev.schrammel.personal_running_tracker.data.RunDiagnostic
import dev.schrammel.personal_running_tracker.data.RunEvent
import dev.schrammel.personal_running_tracker.data.RunStateEntity
import dev.schrammel.personal_running_tracker.data.SplitEntity
import dev.schrammel.personal_running_tracker.domain.finalizer.RunFinalizer
import dev.schrammel.personal_running_tracker.domain.cues.VoiceCueFormatter
import dev.schrammel.personal_running_tracker.domain.units.Units
import dev.schrammel.personal_running_tracker.domain.workout.IntervalTimer
import dev.schrammel.personal_running_tracker.domain.split.GpsPoint
import dev.schrammel.personal_running_tracker.domain.split.SplitCalculator
import dev.schrammel.personal_running_tracker.domain.route.RouteDeviationChecker
import dev.schrammel.personal_running_tracker.domain.route.RoutePoint
import dev.schrammel.personal_running_tracker.domain.sensor.GpsAnchor
import dev.schrammel.personal_running_tracker.domain.sensor.SensorFusion
import dev.schrammel.personal_running_tracker.settings.TrackingPreferences
import dev.schrammel.personal_running_tracker.weather.WeatherClient
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.io.FileWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit

import dev.schrammel.personal_running_tracker.data.LapDao
import dev.schrammel.personal_running_tracker.data.LapEntity

class TrackingService : Service(), SensorAdapter.Callback {

    companion object {
        const val SERVICE_NAME = "TrackingService"
        const val ACTION_START_RUN = "action_start_run"
        const val ACTION_PAUSE_RUN = "action_pause_run"
        const val ACTION_RESUME_RUN = "action_resume_run"
        const val ACTION_FINISH_RUN = "action_finish_run"
        const val ACTION_DISCARD_RUN = "action_discard_run"
        const val ACTION_MARK_RUN = "action_mark_run"
        const val ACTION_LAP = "action_lap"
        const val EXTRA_START_INTERVAL = "extra_start_interval"
        private const val ROUTE_ALERT_NOTIFICATION_ID = 2
    }

    /**
     * Job for service-lifecycle coroutines (GPS, sensors, live updates).
     * Cancelled in [onDestroy] when the service is stopped.
     */
    private val serviceJob = SupervisorJob()
    private val serviceScope = CoroutineScope(Dispatchers.Default + serviceJob)

    /**
     * Job for finalization work that must survive [stopSelf] (run persistence, cleanup).
     * This job is deliberately NOT tied to the service lifecycle; it completes its
     * work and then cancels itself. We track it so we can cancel on explicit shutdown.
     */
    private val finalizationJob = SupervisorJob()
    private val finalizationScope = CoroutineScope(Dispatchers.IO + finalizationJob)

    private lateinit var locationManager: LocationManager
    private lateinit var database: AppDatabase
    private lateinit var prefs: TrackingPreferences
    private var locationListener: LocationListener? = null
    private var sensorAdapter: SensorAdapter? = null
    private val notificationId = 1001

    private var isRunning = false
    private var isPaused = false
    private var accumElapsedMs: Long = 0L
    private var accumMovingMs: Long = 0L
    private var segmentStartMs: Long = 0L

    private var runId: Long = 0L
    private var lastLat: Double? = null
    private var lastLng: Double? = null
    private var trackingProfile: String = "Balanced"
    private var stepCount: Long = 0L
    private var runStepBase: Long? = null
    private var lastStepEventMs: Long = 0L
    private var batteryStartPct: Int? = null
    private var gpsFixCount: Int = 0
    private var sensorFixCount: Int = 0
    private var maxAccuracyMetersSeen: Float = 0f
    private var lastAccuracyMeters: Float? = null
    private var lastNotificationDegraded: Boolean = false
    private var lastFixTimeMs: Long = 0L
    private var lastMovementTimeMs: Long = 0L
    private var lastFixGapMs: Long = 0L
    private var movingSegmentMs: Long = 0L
    private var fusion: SensorFusion? = null
    private var baseDistanceMeters: Double = 0.0
    private var rawGpsDistanceMeters: Double = 0.0
    private val pendingGps = mutableListOf<GpsEntity>()
    private var wakeLock: android.os.PowerManager.WakeLock? = null
    private var markerCount: Int = 0
    @Volatile private var currentBatteryPct: Int? = null
    // Run/walk classification (ultra review #5)
    private var accumRunMs: Long = 0L
    private var accumWalkMs: Long = 0L
    private var runSegmentMs: Long = 0L
    private var walkSegmentMs: Long = 0L
    private val recentSpeeds = ArrayDeque<Pair<Long, Float>>() // (timeMs, speedMps)
    @Volatile private var lastFinishedRunId: Long = 0L
    // Step history for live speed/movement between GPS fixes (indoor walking fix)
    private var stepHistory = ArrayDeque<Pair<Long, Long>>() // (timeMs, cumulativeTotalSteps)
    private var voiceCuePlayer: VoiceCuePlayer? = null
    private var nextVoiceCueDistanceMeters: Double = 0.0
    private var voiceCuesActive: Boolean = false
    private var intervalTimer: IntervalTimer? = null
    private var intervalJob: Job? = null
    private var lastIntervalPhaseKey: String = ""
    private var lastStepCountAtLastFix: Long = 0L
    private var activityType: String = "OUTDOOR_RUN"  // NEW: indoor/outdoor mode
    @Volatile private var startWeatherSummary: String? = null
    @Volatile private var startWeatherRequested: Boolean = false
    private var startWeatherJob: Job? = null
    // Lap tracking
    private var lapCount: Int = 0
    private var nextAutoLapDistanceMeters: Double = 0.0
    private var lapStartTimestamp: Long = 0L
    private var lapStartDistance: Double = 0.0
    private var lapStartElapsedMs: Long = 0L
    // Followed route (Phase 5): loaded on start, checked per fix
    @Volatile private var routeChecker: RouteDeviationChecker? = null
    @Volatile private var activeRouteName: String = ""
    private var offRouteAlerted: Boolean = false
    private val liveTrack = mutableListOf<Pair<Double, Double>>()
    // Live Gaussian smoothing for the on-screen track; display-only, raw fixes are untouched.
    @Volatile private var liveSmoother: LiveTrackSmoother? = null

    // Public API for MainActivity to query live state
    fun isRunningFlag(): Boolean = isRunning
    fun isPausedFlag(): Boolean = isPaused
    fun currentRunId(): Long = runId
    fun canAttachPhoto(photoRunId: Long): Boolean =
        (isRunning && runId == photoRunId) || lastFinishedRunId == photoRunId
    fun currentElapsedMs(): Long = accumElapsedMs + (if (isPaused) 0L else System.currentTimeMillis() - segmentStartMs)
    fun currentDistanceMeters(): Double = if (activityType != "OUTDOOR_RUN") {
        // Indoor modes: distance derived solely from step count × stride length
        val steps = stepCount
        val stride = prefs.indoorStrideLengthMeters
        if (stride > 0) (steps * stride).toDouble() else 0.0
    } else {
        baseDistanceMeters + (fusion?.totalDistanceMeters ?: 0.0)
    }
    fun currentAccuracyMeters(): Float? = lastAccuracyMeters
    fun currentCoordinates(): Pair<Double, Double>? =
        lastLat?.let { latitude -> lastLng?.let { longitude -> latitude to longitude } }
    fun currentTrackSnapshot(): List<Pair<Double, Double>> =
        synchronized(liveTrack) { liveTrack.toList() }

    /**
     * Track for the live map: Gaussian-smoothed when the user enabled smoothing and the
     * activity uses GPS. Falls back to the raw track when smoothing is off, the smoother
     * is not initialized, or the smoothed track is empty. Distance is never derived from
     * this snapshot, so smoothing cannot corrupt statistics.
     */
    fun currentDisplayTrackSnapshot(): List<Pair<Double, Double>> {
        if (prefs.tuningGpsSmoothingEnabled && activityType == "OUTDOOR_RUN") {
            val smoother = liveSmoother
            if (smoother != null) {
                val smoothed = smoother.snapshot()
                if (smoothed.isNotEmpty()) return smoothed
            }
        }
        return currentTrackSnapshot()
    }

    /** Current (in-progress) lap number, 1-based. */
    fun currentActivityType(): String = activityType
    fun currentLapNumber(): Int = lapCount + 1
    fun currentLapDistanceMeters(): Double =
        (currentDistanceMeters() - lapStartDistance).coerceAtLeast(0.0)
    fun currentLapElapsedMs(): Long =
        (currentElapsedMs() - lapStartElapsedMs).coerceAtLeast(0L)

    /** Live cadence in steps per minute over the last ~15 s, or null when unavailable. */
    fun currentCadenceSpm(): Int? {
        if (!isRunning || isPaused) return null
        val now = System.currentTimeMillis()
        val cutoff = now - 15_000L
        val first = stepHistory.firstOrNull { it.first >= cutoff } ?: return null
        val last = stepHistory.lastOrNull() ?: return null
        val dtSec = (last.first - first.first) / 1000.0
        if (dtSec < 2.0) return null
        val steps = last.second - first.second
        if (steps <= 0L) return null
        return ((steps / dtSec) * 60.0).toInt().coerceIn(0, 300)
    }

    /** Live movement state for the live display: "RUN", "WALK" or null (unknown/stationary). */
    fun currentMovementState(): String? = when {
        isPaused -> "PAUSED"
        !isRunning -> null
        else -> {
            val info = currentSpeedInfo()
            val speed = info.first
            val fromGps = info.second
            if (speed == null) return null
            val stepsGrew = stepCount > lastStepCountAtLastFix
            when {
                speed >= prefs.runningSpeedThresholdMps -> "RUN"
                else -> if (stepsGrew) "WALK" else "STATIONARY"
            }
        }
    }

    /** Live battery percent, refreshed on the persist loop (off main thread). */
    fun currentBatteryPercent(): Int? = currentBatteryPct

    /** Battery drain per hour over the run so far; negative = draining. */
    fun batteryRatePerHour(): Int? {
        val start = batteryStartPct ?: return null
        val now = currentBatteryPct ?: return null
        val elapsedH = currentElapsedMs() / 3_600_000.0
        if (elapsedH < 0.25) return null  // too early for a stable rate
        return (((start - now) / elapsedH)).toInt()
    }

    /** Smoothed current speed (m/s). Falls back to a step-derived estimate so
     * walking is visible live between GPS fixes and indoors where GPS is poor.
     * The second value reports whether the figure came from GPS (true) or the
     * step sensor (false), so the UI can skip the accuracy gate for sensors. */
    fun currentSpeedInfo(): Pair<Double?, Boolean> {
        val gps = smoothedGpsSpeedMps()
        if (gps != null) {
            val acc = lastAccuracyMeters
            // Poor GPS accuracy -> prefer step-cadence speed so pace isn't gated to --:--.
            if (acc != null && acc <= prefs.paceMaxAccuracyMeters) return gps to true
            val step = stepSpeedMps()
            if (step != null) return step to false
        }
        if (gps != null) return gps to true
        val step = stepSpeedMps()
        return step to false
    }

    /** Back-compat convenience wrapper. */
    fun currentSmoothedSpeedMps(): Double? = currentSpeedInfo().first

    private fun smoothedGpsSpeedMps(): Double? {
        val effWindow = maxOf(prefs.paceSmoothingWindowMs, 3 * lastFixGapMs + 1_000L)
        val minSpeed = prefs.paceMinSpeedMps.toDouble()
        val cutoff = System.currentTimeMillis() - effWindow
        recentSpeeds.removeAll { it.first < cutoff }
        while (recentSpeeds.size > 30) recentSpeeds.removeFirst()
        if (recentSpeeds.isEmpty()) return null
        // sumOf avoids the intermediate list allocation of map{}.average()
        val sum = recentSpeeds.sumOf { it.second.toDouble() }
        val mean = sum / recentSpeeds.size
        return if (mean >= minSpeed) mean else null
    }

    /** Walking/running speed estimated from recent step cadence × stride length.
     * Returns null when there is not enough recent step activity. */
    private fun stepSpeedMps(): Double? {
        val now = System.currentTimeMillis()
        val cutoff = now - 6_000L
        while (stepHistory.isNotEmpty() && stepHistory.first().first < cutoff) stepHistory.removeFirst()
        if (stepHistory.size < 2) return null
        // Index into the deque directly; toList() allocated a full copy on every fix.
        val first = stepHistory.first()
        val last = stepHistory.last()
        val dtSec = (last.first - first.first) / 1000.0
        if (dtSec <= 0.5) return null
        val stepsPerSec = (last.second - first.second) / dtSec
        if (stepsPerSec <= 0.1) return null
        return stepsPerSec * prefs.tuningStrideLengthMeters
    }

    inner class LocalBinder : android.os.Binder() {
        fun getService(): TrackingService = this@TrackingService
    }

    override fun onBind(intent: Intent?): IBinder = LocalBinder()

    private lateinit var runFinalizer: RunFinalizer

    override fun onCreate() {
        super.onCreate()
        locationManager = getSystemService(Context.LOCATION_SERVICE) as LocationManager
        database = AppDatabase.getInstance(getApplication() as Application)
        prefs = TrackingPreferences(this)
        runFinalizer = RunFinalizer.create(database, prefs, this)
        createNotificationChannel()
        serviceScope.launch { restoreInterruptedRun() }
        serviceScope.launch {
            // Persist tracking state + flush queued GPS fixes on the configured cadence
            while (true) {
                kotlinx.coroutines.delay(prefs.statePersistIntervalMs.coerceAtLeast(1_000L))
                if (isRunning) {
                    currentBatteryPct = getBatteryLevel()
                    maybeAutoSwitchToSaver()
                    persistState()
                    flushPendingGps()
                    updateTrackingNotification()
                }
            }
        }
    }

    /** Low battery strategy: auto-switch to Saver to stretch the remaining charge. */
    private suspend fun maybeAutoSwitchToSaver() {
        val level = currentBatteryPct ?: return
        val inPowerSave = isPowerSaveModeEnabled()
        if (trackingProfile != "Saver" && isRunning && !isPaused &&
            (level <= prefs.lowBatteryThresholdPercent || inPowerSave)
        ) {
            trackingProfile = "Saver"
            prefs.trackingProfile = "Saver"
            stopLocationUpdates()
            startLocationUpdates()
            val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            val reason = if (inPowerSave) {
                "Device power save active — switched to Battery Saver"
            } else {
                "Low battery ($level%) — switched to Battery Saver"
            }
            manager.notify(
                1,
                NotificationCompat.Builder(this, "tracking_service_channel")
                    .setContentTitle("Personal Running Tracker")
                    .setContentText(reason)
                    .setSmallIcon(dev.schrammel.personal_running_tracker.R.drawable.ic_runner)
                    .setOngoing(true)
                    .build()
            )
        }
    }

    /** Batch GPS inserts (ultra review #4): fewer transactions, less disk wakeups. */
    private suspend fun flushPendingGps() {
        val batch = synchronized(pendingGps) {
            val copy = pendingGps.toList()
            pendingGps.clear()
            copy
        }
        if (batch.isNotEmpty()) {
            database.withTransaction {
                batch.forEach { database.gpsDao().insertGps(it) }
            }
        }
    }

    /** Resume an interrupted run's counters after process death. */
    private suspend fun restoreInterruptedRun() {
        val state = database.runStateDao().get() ?: return
        if (!state.isRunning) return
        runId = state.runId
        isRunning = true
        isPaused = state.isPaused
        accumElapsedMs = state.accumElapsedMs
        accumMovingMs = state.accumMovingMs
        segmentStartMs = System.currentTimeMillis()
        baseDistanceMeters = state.distanceMeters
        stepCount = state.stepCount
        runStepBase = null // Re-anchor the hardware lifetime counter after process restoration.
        activityType = state.activityType
        startWeatherSummary = state.runStartWeatherSummary
        startWeatherRequested = startWeatherSummary != null
        trackingProfile = state.trackingProfile
        batteryStartPct = state.batteryStartPct
        movingSegmentMs = prefs.runStateMovingSegmentMs
        accumRunMs = prefs.runStateRunMs
        accumWalkMs = prefs.runStateWalkMs
        runSegmentMs = 0L
        walkSegmentMs = 0L
        // Rebuild fusion from the restored distance; anchors resume reconciliation
        // from here without double counting (pending sensor distance starts at 0).
        fusion = SensorFusion(
            maxGpsSegmentRatio = prefs.tuningSensorFusionMaxGpsSegmentRatio,
            uncertaintyPerStepMeters = 5.0,
        )
        baseDistanceMeters = state.distanceMeters
        loadFollowedRoute()
        lapCount = database.lapDao().getLapsForRun(runId).size
        lapStartTimestamp = System.currentTimeMillis()
        lapStartDistance = currentDistanceMeters()
        lapStartElapsedMs = currentElapsedMs()
        val lapDistance = prefs.autoLapDistanceMeters
        nextAutoLapDistanceMeters = if (lapDistance > 0) {
            (kotlin.math.floor(currentDistanceMeters() / lapDistance) + 1.0) * lapDistance
        } else 0.0
        if (!isPaused) {
            startForegroundIfNeeded()
            startLocationUpdates()
            startSensorUpdates()
        }
        runCatching {
            val restored = database.gpsDao().getGpsForRun(runId)
            synchronized(liveTrack) {
                liveTrack.clear()
                // Restore queued fixes with their timestamps for the live smoother.
                restored.forEach { fix ->
                    liveSmoother?.add(fix.latitude, fix.longitude, fix.timestamp)
                    liveTrack.add(fix.latitude to fix.longitude)
                }
            }
        }
        publishWidgetStatus(force = true)
    }

    private suspend fun persistState() {
        prefs.runStateMovingSegmentMs = movingSegmentMs
        prefs.runStateRunMs = accumRunMs + runSegmentMs
        prefs.runStateWalkMs = accumWalkMs + walkSegmentMs
        database.runStateDao().upsert(
            RunStateEntity(
                runId = runId, isRunning = isRunning, isPaused = isPaused,
                accumElapsedMs = accumElapsedMs, accumMovingMs = accumMovingMs,
                segmentStartMs = segmentStartMs, distanceMeters = currentDistanceMeters(),
                stepCount = stepCount, trackingProfile = trackingProfile,
                batteryStartPct = batteryStartPct,
                activityType = activityType,
                runStartWeatherSummary = startWeatherSummary,
            )
        )
    }

    private fun createNotificationChannel() {
        val channel = NotificationChannel(
            "tracking_service_channel",
            "Tracking",
            NotificationManager.IMPORTANCE_LOW
        ).apply { description = "Active run tracking" }
        val routeChannel = NotificationChannel(
            "route_alerts_channel",
            "Route alerts",
            NotificationManager.IMPORTANCE_DEFAULT
        ).apply { description = "Off-route notifications while following a saved route" }
        val milestoneChannel = NotificationChannel(
            "milestones", "Run milestones", NotificationManager.IMPORTANCE_DEFAULT
        ).apply { description = "Personal records and lifetime running milestones" }
        val saveErrorChannel = NotificationChannel(
            "run_save_errors", "Run saving", NotificationManager.IMPORTANCE_HIGH
        ).apply { description = "Alerts when a finished run could not be written to storage" }
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        manager.createNotificationChannel(channel)
        manager.createNotificationChannel(routeChannel)
        manager.createNotificationChannel(milestoneChannel)
        manager.createNotificationChannel(saveErrorChannel)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        return when (intent?.action) {
            ACTION_START_RUN -> {
                activityType = prefs.defaultActivityType
                startRun(withIntervals = intent.getBooleanExtra(EXTRA_START_INTERVAL, false))
                START_NOT_STICKY
            }
            ACTION_PAUSE_RUN -> { pauseRun(); START_NOT_STICKY }
            ACTION_RESUME_RUN -> { resumeRun(); START_NOT_STICKY }
            ACTION_FINISH_RUN -> { finishRun(); START_NOT_STICKY }
            ACTION_DISCARD_RUN -> { discardRun(); START_NOT_STICKY }
            ACTION_MARK_RUN -> { markRun(); START_NOT_STICKY }
            ACTION_LAP -> { recordManualLap(System.currentTimeMillis()); START_NOT_STICKY }
            else -> START_NOT_STICKY
        }
    }

    // (onBind is overridden above to expose LocalBinder)


    private fun startRun(withIntervals: Boolean = false) {
        if (!isRunning) {
            isRunning = true
            isPaused = false
            accumElapsedMs = 0L
            accumMovingMs = 0L
            movingSegmentMs = 0L
            lastFixTimeMs = 0L
            accumRunMs = 0L
            accumWalkMs = 0L
            runSegmentMs = 0L
            walkSegmentMs = 0L
            markerCount = 0
            stepCount = 0L
            runStepBase = null
            lastStepEventMs = 0L
            stepHistory.clear()
            startWeatherSummary = null
            startWeatherRequested = false
            lapCount = 0
            nextAutoLapDistanceMeters = prefs.autoLapDistanceMeters
            lapStartTimestamp = System.currentTimeMillis()
            lapStartDistance = 0.0
            lapStartElapsedMs = 0L
            voiceCuesActive = false
            synchronized(liveTrack) { liveTrack.clear() }
            liveSmoother = LiveTrackSmoother(
                windowMs = prefs.tuningGpsSmoothingWindowMs,
                stddevMs = prefs.tuningGpsSmoothingStddevMs,
            )
            segmentStartMs = System.currentTimeMillis()
            lastLat = null
            lastLng = null
            runId = System.currentTimeMillis()
            baseDistanceMeters = 0.0
            rawGpsDistanceMeters = 0.0
            lastStepCountAtLastFix = stepCount
            // Fresh fusion instance per run: GPS anchors reconcile with sensor estimates
            fusion = SensorFusion(
                maxGpsSegmentRatio = prefs.tuningSensorFusionMaxGpsSegmentRatio,
                uncertaintyPerStepMeters = 5.0,
            )
            // Battery reads are binder calls; keep them off the UI/caller thread.
            serviceScope.launch { batteryStartPct = getBatteryLevel() }
            gpsFixCount = 0
            sensorFixCount = 0
            maxAccuracyMetersSeen = 0f
        } else if (isPaused) {
            isPaused = false
            segmentStartMs = System.currentTimeMillis()
        }
        activityType = prefs.defaultActivityType
        loadFollowedRoute()
        startForegroundIfNeeded()
        startLocationUpdates()
        startSensorUpdates()
        if (withIntervals && !isPaused) startIntervalWorkout() else if (!withIntervals) clearIntervalWorkout()
        publishWidgetStatus(force = true)
    }

    private fun startIntervalWorkout() {
        val workMs = prefs.intervalWorkSeconds * 1000L
        val restMs = prefs.intervalRestSeconds * 1000L
        val repeats = prefs.intervalRepeats
        intervalTimer = IntervalTimer(workMs, restMs, repeats)
        lastIntervalPhaseKey = ""
        intervalJob?.cancel()
        intervalJob = serviceScope.launch {
            while (true) {
                delay(500L)
                if (!isRunning || intervalTimer == null) break
                updateIntervalProgress()
            }
        }
    }

    private fun clearIntervalWorkout() {
        intervalJob?.cancel()
        intervalJob = null
        intervalTimer = null
        lastIntervalPhaseKey = ""
    }

    private fun updateIntervalProgress() {
        val timer = intervalTimer ?: return
        if (!isRunning || isPaused) return
        val elapsed = currentElapsedMs()
        val phase = timer.phaseAt(elapsed)
        if (phase.finished) {
            if (lastIntervalPhaseKey != "done") {
                lastIntervalPhaseKey = "done"
                val player = ensureVoiceCuePlayer()
                player.beep()
                player.speak("Interval workout complete.")
            }
            intervalTimer = null
            intervalJob?.cancel()
            intervalJob = null
            return
        }
        val key = "${phase.repetition}:${phase.isWork}"
        if (key != lastIntervalPhaseKey) {
            lastIntervalPhaseKey = key
            val player = ensureVoiceCuePlayer()
            player.beep()
            val remainingSeconds = ((phase.endMs - elapsed) / 1000.0).toInt().coerceAtLeast(1)
            val phaseLabel = if (phase.isWork) "Run" else "Rest"
            val prefix = if (phase.isWork) "Rep ${phase.repetition} of ${timer.repeats}. " else ""
            player.speak("$prefix$phaseLabel $remainingSeconds seconds.")
        }
    }

    /** Compact live interval status for the run screen, or null when no workout is active. */
    fun currentIntervalStatus(): String? {
        val timer = intervalTimer ?: return null
        if (!isRunning || isPaused) return null
        val elapsed = currentElapsedMs()
        val phase = timer.phaseAt(elapsed)
        if (phase.finished) return "Intervals complete"
        val remainingSec = ((phase.endMs - elapsed) / 1000.0).toInt().coerceAtLeast(0)
        val label = if (phase.isWork) "Run" else "Rest"
        return Units.formatLocale(
            "Rep %d/%d · %s %d:%02d",
            phase.repetition,
            timer.repeats,
            label,
            remainingSec / 60,
            remainingSec % 60,
        )
    }

    /** Loads the saved route selected in RouteActivity, if any, for off-route monitoring. */
    private fun loadFollowedRoute() {
        routeChecker = null
        offRouteAlerted = false
        activeRouteName = ""
        val routeId = prefs.activeRouteId
        if (routeId <= 0L) return
        serviceScope.launch {
            val route = database.routeDao().getById(routeId) ?: return@launch
            val points = database.routePointDao().getPointsForRoute(routeId)
            if (points.size < 2) return@launch
            activeRouteName = route.name
            routeChecker = RouteDeviationChecker(
                points.map { RoutePoint(it.latitude, it.longitude) }
            )
        }
    }

    private fun getBatteryLevel(): Int? {
        val bm = getSystemService(Context.BATTERY_SERVICE) as android.os.BatteryManager
        val level = bm.getIntProperty(android.os.BatteryManager.BATTERY_PROPERTY_CAPACITY)
        return if (level in 1..100) level else null
    }

    /** Returns whether the device is currently in Power Save Mode.
     *  When true, background location updates may be throttled; inform the user. */
    private fun isPowerSaveModeEnabled(): Boolean {
        val pm = getSystemService(Context.POWER_SERVICE) as android.os.PowerManager
        return pm.isPowerSaveMode
    }

    /** Builds the persistent foreground notification with live stats and actions. */
    private fun buildTrackingNotification(): Notification {
        val distance = currentDistanceMeters()
        val distanceText = Units.formatLocale(
            "%.2f %s",
            Units.distance(distance, prefs.distanceUnit.name),
            Units.distanceLabel(prefs.distanceUnit.name),
        )
        val elapsedSeconds = currentElapsedMs() / 1000L
        val timeText = Units.elapsedText(elapsedSeconds)
        val speed = currentSpeedInfo().first
        val paceText = if (speed != null && speed > 0.0) {
            Units.speedOrPaceText(
                speed, 1.0 / speed, prefs.speedDisplayMode.name,
                prefs.paceUnit.name, prefs.distanceUnit.name,
            )
        } else "--"
        val degraded = (lastAccuracyMeters ?: 0f) > prefs.degradedGpsThresholdMeters
        val title = when {
            !isRunning -> "Tracking"
            isPaused -> "Paused"
            degraded -> "Tracking — poor GPS"
            else -> "Tracking"
        }
        val text = if (isPaused) {
            "Paused · $distanceText · $timeText"
        } else {
            "$distanceText · $timeText · $paceText"
        }
        val openIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, dev.schrammel.personal_running_tracker.MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val toggleAction = if (isPaused) ACTION_RESUME_RUN else ACTION_PAUSE_RUN
        val toggleIntent = PendingIntent.getService(
            this,
            1,
            Intent(this, TrackingService::class.java).setAction(toggleAction),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val lapIntent = PendingIntent.getService(
            this,
            2,
            Intent(this, TrackingService::class.java).setAction(ACTION_LAP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val builder = NotificationCompat.Builder(this, "tracking_service_channel")
            .setContentTitle(title)
            .setContentText(text)
            .setSmallIcon(dev.schrammel.personal_running_tracker.R.drawable.ic_runner)
            .setOngoing(isRunning)
            .setOnlyAlertOnce(true)
            .setContentIntent(openIntent)
            .addAction(dev.schrammel.personal_running_tracker.R.drawable.ic_runner, if (isPaused) "Resume" else "Pause", toggleIntent)
        if (isRunning && !isPaused) {
            builder.addAction(dev.schrammel.personal_running_tracker.R.drawable.ic_runner, "Lap", lapIntent)
        }
        return builder.build()
    }

    /** Publishes live stats to the foreground notification. */
    private fun updateTrackingNotification(accuracy: Float? = lastAccuracyMeters) {
        if (!isRunning) return
        lastAccuracyMeters = accuracy ?: lastAccuracyMeters
        lastNotificationDegraded = (lastAccuracyMeters ?: 0f) > prefs.degradedGpsThresholdMeters
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        manager.notify(1, buildTrackingNotification())
    }

    private fun startForegroundIfNeeded() {
        val notification = buildTrackingNotification()
        val serviceType = if (activityType == "OUTDOOR_RUN") {
            android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION
        } else if (android.os.Build.VERSION.SDK_INT >= 34) {
            android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_HEALTH
        } else 0
        ServiceCompat.startForeground(
            this,
            1,
            notification,
            serviceType
        )
    }

    private fun startLocationUpdates() {
        if (activityType != "OUTDOOR_RUN") return
        if (locationListener != null) return
        val listener = LocationListener { location: Location -> onLocationChanged(location) }
        locationListener = listener
        runCatching {
            val effectiveSpeed = currentSpeedForGPS()
            val adaptiveIntervalMs = adaptiveGpsMinIntervalMs(trackingProfile, effectiveSpeed)
            val (minTimeMs, minDistanceMeters) = locationRequestParams(trackingProfile, adaptiveIntervalMs)
            locationManager.requestLocationUpdates(
                minTimeMs,
                minDistanceMeters,
                CriteriaProvider(),
                listener,
                android.os.Looper.getMainLooper()
            )
        }.onFailure { locationListener = null }
    }

    /** Returns current effective speed for GPS interval adaptation. */
    private fun currentSpeedForGPS(): Double {
        val (speed, fromGps) = currentSpeedInfo()
        return if (speed != null) speed else 0.0
    }

    /** Returns current effective speed (m/s). */
    private fun currentSpeedMps(): Double = currentSpeedForGPS()

    /** Adaptive minimum GPS interval in ms based on profile and current speed.
     *  High speed (>= running threshold) -> tighter interval.
     *  Walking/slow (<~0.7 m/s) -> relaxed interval.
     *  Stationary/near-zero -> longest interval (save battery).
     */
    private fun adaptiveGpsMinIntervalMs(profile: String, currentSpeedMps: Double): Long {
        val baseIntervalMs = when (profile) {
            "Saver" -> prefs.saverGpsMinIntervalMs.coerceIn(1_000L, 600_000L)
            "High Accuracy" -> prefs.highAccuracyGpsMinIntervalMs.coerceIn(1_000L, 600_000L)
            else -> prefs.tuningGpsMinIntervalMs.coerceAtLeast(1_000L)
        }
        val walkingThresholdMps = prefs.runningSpeedThresholdMps / 3f
        val stationaryThresholdMps = 0.2f
        return when {
            currentSpeedMps >= walkingThresholdMps -> baseIntervalMs
            currentSpeedMps >= stationaryThresholdMps -> baseIntervalMs * 2L
            else -> baseIntervalMs * 4L
        }.coerceIn(1_000L, 600_000L)
    }

    private fun locationRequestParams(profile: String, adaptiveIntervalMs: Long): Pair<Long, Float> {
        val minDistance = prefs.tuningGpsMinDistanceMeters.coerceAtLeast(1f)
        return when (profile) {
            "Saver" -> Pair(prefs.saverGpsMinIntervalMs, prefs.saverGpsMinDistanceMeters)
            "High Accuracy" -> Pair(prefs.highAccuracyGpsMinIntervalMs, prefs.highAccuracyGpsMinDistanceMeters)
            // Honor the adaptive interval computed from speed rather than discarding it.
            else -> Pair(adaptiveIntervalMs.coerceIn(1_000L, 600_000L), minDistance)
        }
    }

    private fun stopLocationUpdates() {
        val listener: LocationListener? = locationListener
        if (listener != null) {
            locationManager.removeUpdates(listener)
        }
        locationListener = null
    }

    private fun startSensorUpdates() {
        if (sensorAdapter != null) return
        sensorAdapter = SensorAdapter(this, this).also { it.start() }
    }

    private fun stopSensorUpdates() {
        sensorAdapter?.stop()
        sensorAdapter = null
    }

    private fun CriteriaProvider(): android.location.Criteria = android.location.Criteria().apply {
        isBearingRequired = false
        // Ask for speed-bearing, fine-accuracy GNSS fixes: with accuracy left at
        // ACCURACY_NO_REQUIREMENT the platform picks network-grade fused fixes (100-300 m).
        isSpeedRequired = true
        isAltitudeRequired = false
        // Valid range is ACCURACY_NO_REQUIREMENT(0)..ACCURACY_COARSE(2); FINE == 1.
        accuracy = android.location.Criteria.ACCURACY_FINE
    }

    override fun onStepCount(totalSteps: Long) {
        if (!isRunning || isPaused) return
        val now = System.currentTimeMillis()
        val base = runStepBase
        if (base == null) {
            runStepBase = (totalSteps - stepCount).coerceAtLeast(0L)
            lastStepEventMs = now
        } else {
            val updated = (totalSteps - base).coerceAtLeast(stepCount)
            val delta = updated - stepCount
            if (delta > 0 && lastStepEventMs > 0L && activityType != "OUTDOOR_RUN") {
                val movementMs = (now - lastStepEventMs).coerceIn(0L, 15_000L)
                val speed = delta * prefs.indoorStrideLengthMeters / (movementMs / 1000.0).coerceAtLeast(0.1)
                movingSegmentMs += movementMs
                if (speed >= prefs.runningSpeedThresholdMps) runSegmentMs += movementMs
                else walkSegmentMs += movementMs
                updateWakeLock(true)
            }
            stepCount = updated
            lastStepEventMs = now
        }
        sensorFixCount++
        // Sensor-assisted distance: pending estimate until the next GPS anchor verifies it
        if (activityType == "OUTDOOR_RUN") fusion?.onSensorStep(prefs.tuningStrideLengthMeters)
        // Record step for live speed/movement detection between GPS fixes
        stepHistory.addLast(now to stepCount)
        while (stepHistory.size > 200) stepHistory.removeFirst()
        checkAutoLap()
        checkVoiceCue()
    }

    override fun onAccelerometerMagnitude(magnitude: Double) {}

    override fun onGyroscope(x: Float, y: Float, z: Float) {}

    override fun onHeading(azimuthDegrees: Float) {}

    private fun onLocationChanged(location: Location) {
        val lat = location.latitude
        val lng = location.longitude
        val timeMs = System.currentTimeMillis()
        val prevLat = lastLat
        val prevLng = lastLng
        val gapMs = if (lastFixTimeMs > 0) (timeMs - lastFixTimeMs).coerceAtLeast(0) else 0L
        val segment = if (prevLat != null && prevLng != null) haversineMeters(prevLat, prevLng, lat, lng) else 0.0
        val accuracy = location.accuracy.coerceAtLeast(0f)
        val speedThresholdMps = prefs.tuningGpsSpeedThresholdMps.toDouble()
        val maxJumpMeters = prefs.tuningGpsMaxJumpMeters.toDouble()
        val stationaryThresholdMeters = prefs.tuningGpsStationaryThresholdMeters.toDouble()
        val stationaryTimeoutMs = prefs.tuningGpsStationaryTimeoutMs

        if (activityType == "OUTDOOR_RUN") {
            // Outdoor running gate: reject inaccurate fixes outright, cap implied speed
            // across gaps of ANY length (so sparse-fix jumps are caught), and keep the
            // previous anchor so the next good fix bridges cleanly.
            val rejection = dev.schrammel.personal_running_tracker.domain.gps.FixPlausibility
                .rejectForOutdoorRun(
                    segmentMeters = segment,
                    gapMs = gapMs,
                    hasAnchor = prevLat != null && prevLng != null,
                    accuracyMeters = if (location.hasAccuracy()) accuracy else 0f,
                    maxAcceptedAccuracyMeters = prefs.tuningGpsMaxAcceptedAccuracyMeters,
                    maxSpeedMps = speedThresholdMps,
                    maxJumpMeters = maxJumpMeters,
                )
            if (rejection != null) {
                Log.d("TrackingService", "Rejected outdoor fix ($rejection, acc=${accuracy}m, gap=${gapMs}ms)")
                return
            }
        } else {
            // Non-outdoor activities keep the generic implausibility and jump checks.
            if (dev.schrammel.personal_running_tracker.domain.gps.FixPlausibility.isImplausible(
                    segment, gapMs, accuracy
            )) {
                return
            }
            val segmentSpeedMps = if (gapMs > 0L) segment / (gapMs / 1000.0) else 0.0
            if (segmentSpeedMps > speedThresholdMps && accuracy > prefs.tuningGpsAccuracyThresholdMeters) {
                return
            }
            if (segment > maxJumpMeters && gapMs < 10_000L) {
                return
            }
        }

        // Stationary GPS noise filter: if we haven't moved beyond the stationary threshold
        // and it's been longer than the stationary timeout since we last moved, skip this fix.
        if (segment < stationaryThresholdMeters) {
            if (lastMovementTimeMs > 0L && timeMs - lastMovementTimeMs > stationaryTimeoutMs) {
                return
            }
        } else {
            lastMovementTimeMs = timeMs
        }

        lastFixTimeMs = timeMs
        lastFixGapMs = gapMs
        rawGpsDistanceMeters += segment
        checkAutoLap()
        if (accuracy > maxAccuracyMetersSeen) maxAccuracyMetersSeen = accuracy
        lastAccuracyMeters = accuracy
        // Speed: trust the GPS-reported value when present, otherwise derive it
        // from the segment distance/time (reported speed is often 0 on network fixes).
        val reported = location.speed.coerceAtLeast(0f)
        val segmentSpeed = if (prevLat != null && gapMs > 0) {
            (segment / (gapMs / 1000.0)).toFloat()
        } else reported
        val effectiveSpeed = if (reported > 0.5f) reported else segmentSpeed.coerceAtLeast(0f)
        recentSpeeds.addLast(timeMs to effectiveSpeed)

        // Sensor fusion: reconcile this anchor with the pending sensor estimate.
        // Never double counts: the pending sensor distance is replaced by the
        // verified GPS segment (or kept when GPS looks glitchy).
        val f = fusion
        if (f != null) {
            f.onGpsAnchor(
                GpsAnchor(
                    latitude = lat, longitude = lng,
                    altitudeMeters = location.altitude, timestampMs = timeMs,
                    accuracyMeters = accuracy, speedMps = effectiveSpeed,
                    bearingDegrees = location.bearing,
                )
            )
        }
        checkVoiceCue()

        // Auto-pause: when enabled, stationary periods do not accumulate moving
        // time (spec §10). Run vs walk is classified separately for ultra efforts.
        // Steps are a reliable movement signal even when GPS looks stationary indoors.
        val stationaryThresholdMps = 0.2 + prefs.autoPauseSensitivity * 0.03
        val topSpeedPauseMps = prefs.runSpeedPauseThresholdKmh.toDouble() / 3.6
        val stepsGrew = stepCount > lastStepCountAtLastFix
        lastStepCountAtLastFix = stepCount
        val moving = !isPaused && gapMs > 0 && effectiveSpeed <= topSpeedPauseMps &&
            (!prefs.autoPauseEnabled || effectiveSpeed >= stationaryThresholdMps || stepsGrew)
        if (moving) {
            // Outdoor moving time must feed movingSegmentMs too; previously only indoor
            // step counting updated it, leaving outdoor runs with 0 s moving time.
            if (activityType == "OUTDOOR_RUN") movingSegmentMs += gapMs
            if (effectiveSpeed >= prefs.runningSpeedThresholdMps) runSegmentMs += gapMs
            else walkSegmentMs += gapMs
        }
        // Partial wake lock while actually moving; released when stationary/paused (ultra #13)
        updateWakeLock(moving)
        if (isRunning) updateTrackingNotification(accuracy)
        publishWidgetStatus()
        lastLat = lat
        lastLng = lng
        synchronized(liveTrack) {
            liveTrack.add(lat to lng)
            if (liveTrack.size > 5000) liveTrack.removeAt(0)
            // Keep the smoothed display track in lockstep (raw fixes stay untouched).
            liveSmoother?.add(lat, lng, location.time)
        }
        requestStartWeatherIfEnabled(lat, lng)
        checkRouteDeviation(lat, lng, accuracy)

        // Queue the fix; persisted in batches on the persist loop (ultra #4)
        synchronized(pendingGps) {
            pendingGps.add(
                GpsEntity(
                    runId = runId,
                    timestamp = timeMs,
                    latitude = lat,
                    longitude = lng,
                    altitudeMeters = location.altitude.toDouble(),
                    horizontalAccuracyMeters = accuracy,
                    verticalAccuracyMeters = 0f,
                    speedMetersPerSecond = effectiveSpeed,
                    bearingDegrees = location.bearing.coerceAtLeast(0.0f),
                    provider = location.provider ?: "unknown",
                    measurementQuality = 1
                )
            )
        }
        gpsFixCount++
    }

    private fun requestStartWeatherIfEnabled(latitude: Double, longitude: Double) {
        if (!prefs.weatherEnabled || activityType != "OUTDOOR_RUN" || startWeatherRequested) return
        startWeatherRequested = true
        val requestedForRun = runId
        startWeatherJob = serviceScope.launch {
            val summary = WeatherClient.current(latitude, longitude)?.displayText()
            if (summary != null && runId == requestedForRun) {
                startWeatherSummary = summary
                if (isRunning) persistState()
            } else if (runId == requestedForRun) {
                startWeatherRequested = false
            }
        }
    }

    private fun updateWakeLock(needed: Boolean) {
        val wm = getSystemService(Context.POWER_SERVICE) as android.os.PowerManager
        if (needed && wakeLock == null) {
            wakeLock = wm.newWakeLock(android.os.PowerManager.PARTIAL_WAKE_LOCK, "prt:moving").apply {
                setReferenceCounted(false)
                acquire(5 * 60 * 1000L) // safety cap; re-acquired on next moving fix
            }
        } else if (!needed && wakeLock != null) {
            wakeLock?.release()
            wakeLock = null
        }
    }

    /** Auto-lap: when cumulative distance crosses the next autoLapDistanceMeters mark, record a lap. */
    private fun checkAutoLap() {
        val autoDistance = prefs.autoLapDistanceMeters
        if (!prefs.autoLapEnabled || autoDistance <= 0.0 || !isRunning) return
        val current = currentDistanceMeters()
        if (nextAutoLapDistanceMeters <= 0.0) nextAutoLapDistanceMeters = autoDistance
        if (current >= nextAutoLapDistanceMeters - 1e-9) {
            recordAutoLap()
            nextAutoLapDistanceMeters = (kotlin.math.floor(current / autoDistance) + 1.0) * autoDistance
        }
    }

    private fun ensureVoiceCuePlayer(): VoiceCuePlayer =
        voiceCuePlayer ?: VoiceCuePlayer(this).also { voiceCuePlayer = it }

    /** Speaks the next distance interval cue when the configured threshold is crossed. */
    private fun checkVoiceCue() {
        if (!isRunning || !prefs.voiceCuesEnabled || isPaused) {
            voiceCuesActive = false
            return
        }
        val interval = (prefs.voiceCueDistanceKm * 1000.0).coerceAtLeast(100.0)
        val distance = currentDistanceMeters()
        if (!voiceCuesActive) {
            voiceCuesActive = true
            nextVoiceCueDistanceMeters = (kotlin.math.floor(distance / interval) + 1.0) * interval
            return
        }
        if (nextVoiceCueDistanceMeters <= 0.0) {
            nextVoiceCueDistanceMeters = interval
        }
        if (distance < nextVoiceCueDistanceMeters) return
        val cueDistance = nextVoiceCueDistanceMeters
        while (nextVoiceCueDistanceMeters <= distance) nextVoiceCueDistanceMeters += interval
        val elapsed = currentElapsedMs()
        val pace = if (cueDistance > 0.0) elapsed / 1000.0 / cueDistance else 0.0
        ensureVoiceCuePlayer().speak(
            VoiceCueFormatter.distanceCue(
                cueDistance,
                elapsed,
                pace,
                prefs.distanceUnit.name,
                prefs.paceUnit.name,
            )
        )
    }

    private fun announceLap(lapNumber: Int, distanceMeters: Double, durationSeconds: Double) {
        if (!prefs.voiceCuesEnabled) return
        val player = ensureVoiceCuePlayer()
        player.beep()
        player.speak(
            VoiceCueFormatter.lapCue(
                lapNumber,
                distanceMeters,
                (durationSeconds * 1000.0).toLong(),
                prefs.distanceUnit.name,
            )
        )
    }

    /** Record an auto lap at the current distance/time and advance the lap window. */
    private fun recordAutoLap() {
        val endTimeMs = System.currentTimeMillis()
        val lapNumber = lapCount + 1
        val startMs = lapStartTimestamp
        val distance = (currentDistanceMeters() - lapStartDistance).coerceAtLeast(0.0)
        val durationSec = ((endTimeMs - startMs) / 1000.0)
        val lap = LapEntity(
            runId = runId,
            lapNumber = lapNumber,
            startTimestamp = startMs,
            endTimestamp = endTimeMs,
            distanceMeters = distance,
            durationSeconds = durationSec.toLong(),
            avgPace = if (distance > 0.0) durationSec / distance else 0.0,
            avgSpeed = if (durationSec > 0.0) distance / durationSec else 0.0,
            isManual = false
        )
        serviceScope.launch {
            database.lapDao().insert(lap)
        }
        lapCount = lapNumber
        lapStartTimestamp = endTimeMs
        lapStartDistance = currentDistanceMeters()
        lapStartElapsedMs = currentElapsedMs()
        announceLap(lapNumber, distance, durationSec)
    }

    /** Record a manual lap (mid-run marker) and advance the lap window. */
    private fun recordManualLap(now: Long) {
        if (!isRunning) return
        val lapNumber = lapCount + 1
        val startMs = lapStartTimestamp
        val distance = (currentDistanceMeters() - lapStartDistance).coerceAtLeast(0.0)
        val durationSec = ((now - startMs) / 1000.0)
        val lap = LapEntity(
            runId = runId,
            lapNumber = lapNumber,
            startTimestamp = startMs,
            endTimestamp = now,
            distanceMeters = distance,
            durationSeconds = durationSec.toLong(),
            avgPace = if (distance > 0.0) durationSec / distance else 0.0,
            avgSpeed = if (durationSec > 0.0) distance / durationSec else 0.0,
            isManual = true
        )
        serviceScope.launch {
            database.lapDao().insert(lap)
        }
        lapCount = lapNumber
        lapStartTimestamp = now
        lapStartDistance = currentDistanceMeters()
        lapStartElapsedMs = currentElapsedMs()
        announceLap(lapNumber, distance, durationSec)
    }

    private fun haversineMeters(lat1: Double, lng1: Double, lat2: Double, lng2: Double): Double {
        val R = 6378137.0
        val dLat = Math.toRadians(lat2 - lat1)
        val dLng = Math.toRadians(lng2 - lng1)
        val a = Math.sin(dLat / 2) * Math.sin(dLat / 2) +
            Math.cos(Math.toRadians(lat1)) * Math.cos(Math.toRadians(lat2)) *
            Math.sin(dLng / 2) * Math.sin(dLng / 2)
        val c = 2 * Math.atan2(Math.sqrt(a), Math.sqrt(1 - a))
        return (R * c).coerceAtLeast(0.0)
    }

    /**
     * Off-route monitoring with a single alert per excursion. A fix whose accuracy
     * is worse than twice the threshold is ignored to avoid noise from poor GPS.
     */
    private fun checkRouteDeviation(latitude: Double, longitude: Double, accuracyMeters: Float) {
        if (!isRunning || isPaused) return
        val checker = routeChecker ?: return
        val threshold = prefs.offRouteThresholdMeters.toDouble()
        if (accuracyMeters > threshold * 2.0) return
        val distance = checker.distanceToRouteMeters(RoutePoint(latitude, longitude))
        val offRoute = distance > threshold
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (offRoute && !offRouteAlerted) {
            offRouteAlerted = true
            manager.notify(ROUTE_ALERT_NOTIFICATION_ID, buildOffRouteNotification(distance, threshold))
        } else if (!offRoute && offRouteAlerted && distance < threshold * 0.6) {
            offRouteAlerted = false
            manager.cancel(ROUTE_ALERT_NOTIFICATION_ID)
        }
    }

    private fun buildOffRouteNotification(distance: Double, threshold: Double): Notification {
        val label = activeRouteName.ifBlank { "your route" }
        val openApp = PendingIntent.getActivity(
            this,
            0,
            Intent(this, dev.schrammel.personal_running_tracker.MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        return NotificationCompat.Builder(this, "route_alerts_channel")
            .setContentTitle("Off route")
            .setContentText(
                Units.formatLocale("%.0f m from %s (alert at %.0f m)", distance, label, threshold)
            )
            .setSmallIcon(dev.schrammel.personal_running_tracker.R.drawable.ic_runner)
            .setContentIntent(openApp)
            .setAutoCancel(true)
            .build()
    }

    private fun clearRouteState() {
        routeChecker = null
        offRouteAlerted = false
        activeRouteName = ""
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        manager.cancel(ROUTE_ALERT_NOTIFICATION_ID)
    }

    private fun pauseRun() {
        if (!isRunning || isPaused) return
        val now = System.currentTimeMillis()
        accumElapsedMs += now - segmentStartMs
        // Run/walk times are accumulated per fix in onLocationChanged (auto-pause aware)
        accumRunMs += runSegmentMs
        accumWalkMs += walkSegmentMs
        runSegmentMs = 0
        walkSegmentMs = 0
        accumMovingMs += movingSegmentMs
        movingSegmentMs = 0
        updateWakeLock(false)
        isPaused = true
        runStepBase = null // Ignore hardware steps accumulated while tracking is paused.
        stopLocationUpdates()
        stopSensorUpdates()
        if (prefs.voiceCuesEnabled) {
            ensureVoiceCuePlayer().speak(VoiceCueFormatter.pauseCue(true))
        }
        updateTrackingNotification()
        publishWidgetStatus(force = true)
    }

    private fun resumeRun() {
        if (!isRunning || !isPaused) return
        isPaused = false
        runSegmentMs = 0L
        walkSegmentMs = 0L
        movingSegmentMs = 0L
        segmentStartMs = System.currentTimeMillis()
        startLocationUpdates()
        startSensorUpdates()
        if (prefs.voiceCuesEnabled) {
            ensureVoiceCuePlayer().speak(VoiceCueFormatter.pauseCue(false))
        }
        updateTrackingNotification()
        publishWidgetStatus(force = true)
    }

    private fun finishRun() {
        if (!isRunning) return
        val wasPaused = isPaused
        val now = System.currentTimeMillis()
        val elapsedMs = accumElapsedMs + (if (wasPaused) 0L else now - segmentStartMs)
        val movingMs = accumMovingMs + movingSegmentMs
        val runMs = accumRunMs + runSegmentMs
        val walkMs = accumWalkMs + walkSegmentMs
        if (prefs.voiceCuesEnabled) {
            ensureVoiceCuePlayer().speak(
                VoiceCueFormatter.finishCue(currentDistanceMeters(), elapsedMs, prefs.distanceUnit.name)
            )
        }
        isRunning = false
        isPaused = false
        clearRouteState()
        updateWakeLock(false)
        publishWidgetStatus(elapsedMs, distanceOverride = currentDistanceMeters(), force = true)
        stopLocationUpdates()
        stopSensorUpdates()
        val distance = currentDistanceMeters()
        val finishedRunId = runId
        clearIntervalWorkout()
        val finishedActivityType = activityType
        val finishedTrackingProfile = trackingProfile
        val finishedStepCount = stepCount
        val weatherCoordinates = if (prefs.weatherEnabled && finishedActivityType == "OUTDOOR_RUN") {
            lastLat?.let { lat -> lastLng?.let { lng -> lat to lng } }
        } else null
        if (finishedRunId > 0L) {
            lastFinishedRunId = finishedRunId
            // Finalization must survive onDestroy()/stopSelf() so a destroyed service
            // cannot lose the finished run; only serviceScope is cancelled there.
            finalizationScope.launch {
                flushPendingGps()
                runFinalizer.finalizeRun(
                    runId = finishedRunId,
                    elapsedMs = elapsedMs,
                    movingMs = movingMs,
                    runMs = runMs,
                    walkMs = walkMs,
                    distance = distance,
                    stepCount = finishedStepCount,
                    trackingProfile = finishedTrackingProfile,
                    activityType = finishedActivityType,
                    startWeatherSummary = startWeatherSummary,
                    weatherCoordinates = weatherCoordinates,
                    now = now,
                    gpsFixCount = gpsFixCount,
                    sensorFixCount = sensorFixCount,
                    rawGpsDistanceMeters = rawGpsDistanceMeters,
                    maxAccuracyMetersSeen = maxAccuracyMetersSeen,
                    batteryStartPct = batteryStartPct,
                    onComplete = { generatedRunId ->
                        lastFinishedRunId = generatedRunId
                        finalizationScope.launch {
                            runCatching { database.runStateDao().clear() }
                            runCatching { stopForeground(0) }
                            stopSelf()
                        }
                    },
                    onFailure = { _, _ ->
                        // RunFinalizer handles logging and notification internally
                        finalizationScope.launch {
                            runCatching { database.runStateDao().clear() }
                            runCatching { stopForeground(0) }
                            stopSelf()
                        }
                    },
                )
            }
            // The service is stopped from the callback above, only after the run
            // has been committed. Stopping now could end the process mid-write.
            return
        }
        stopForeground(0)
        stopSelf()
    }

    /** Fetched by MainActivity after finish to show the run summary. */
    suspend fun fetchLastRunSummary(): RunEntity? =
        lastFinishedRunId.takeIf { it > 0L }?.let { database.runDao().getRunById(it) }
    suspend fun fetchLastRunDiagnostic(): RunDiagnostic? =
        lastFinishedRunId.takeIf { it > 0L }?.let {
            database.runDiagnosticDao().getDiagnosticByRunId(it)
        }

    private fun discardRun() {
        val discardedRunId = runId
        isRunning = false
        isPaused = false
        clearRouteState()
        publishWidgetStatus(0L, 0.0, force = true)
        synchronized(pendingGps) { pendingGps.clear() }  // discarded run must not persist queued fixes
        synchronized(liveTrack) { liveTrack.clear() }
        liveSmoother?.clear()
        clearIntervalWorkout()
        stopLocationUpdates()
        stopSensorUpdates()
        updateWakeLock(false)
        finalizationScope.launch {
            runCatching {
                val photos = database.runPhotoDao().getPhotosForRun(discardedRunId)
                database.runPhotoDao().deleteForRun(discardedRunId)
                photos.forEach { java.io.File(it.filePath).delete() }
                database.runStateDao().clear()
            }
        }
        stopForeground(0)
        stopSelf()
    }

    private var lastWidgetPublishMs: Long = 0L

    private fun publishWidgetStatus(
        elapsedOverride: Long? = null,
        distanceOverride: Double? = null,
        force: Boolean = false,
    ) {
        // Throttle per-fix widget updates to at most once per second to avoid flooding
        // the main-thread SharedPreferences editor (active runs produce fixes at 1 Hz+).
        // State changes (start/pause/finish/discard) pass force = true so the widget
        // always reflects the new state immediately.
        val now = System.currentTimeMillis()
        if (!force && now - lastWidgetPublishMs < 1_000L) return
        lastWidgetPublishMs = now

        val state = when {
            !isRunning -> "Ready"
            isPaused -> "Paused"
            else -> "Tracking"
        }
        dev.schrammel.personal_running_tracker.TrackingStatusWidget.publish(
            this,
            state,
            elapsedOverride ?: currentElapsedMs(),
            distanceOverride ?: currentDistanceMeters(),
        )
    }

    /** Mid-run marker (aid station, crew stop) — recorded without pausing (ultra #9). */
    private fun markRun() {
        if (!isRunning) return
        markerCount++
        val now = System.currentTimeMillis()
        val eventId = runId
        serviceScope.launch {
            database.runEventDao().insert(
                RunEvent(
                    runId = eventId, timestamp = now,
                    label = "Marker $markerCount", type = "MARKER",
                )
            )
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        clearRouteState()
        serviceJob.cancel()
        // finalizationJob is deliberately NOT cancelled here — it must survive stopSelf()
        // to persist the finished run. It completes and cleans itself up.
        updateWakeLock(false)
        stopLocationUpdates()
        stopSensorUpdates()
        voiceCuePlayer?.shutdown()
        voiceCuePlayer = null
    }
}
