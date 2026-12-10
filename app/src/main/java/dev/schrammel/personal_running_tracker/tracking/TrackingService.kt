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
import dev.schrammel.personal_running_tracker.data.RunDiagnostic
import dev.schrammel.personal_running_tracker.data.RunEvent
import dev.schrammel.personal_running_tracker.data.RunStateEntity
import dev.schrammel.personal_running_tracker.data.SplitEntity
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
        private const val ROUTE_ALERT_NOTIFICATION_ID = 2
    }

    private val serviceScope = CoroutineScope(Dispatchers.Default + SupervisorJob())

    /**
     * Finishing a run calls [stopSelf], which can destroy the service (and cancel
     * [serviceScope]) before the asynchronous write completes. Finalization work
     * therefore runs on a scope that outlives the service instance so a recorded
     * run is never lost just because the activity is not bound during finish.
     */
    private val finalizationScope = CoroutineScope(Dispatchers.IO + SupervisorJob())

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
    // Followed route (Phase 5): loaded on start, checked per fix
    @Volatile private var routeChecker: RouteDeviationChecker? = null
    @Volatile private var activeRouteName: String = ""
    private var offRouteAlerted: Boolean = false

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

    override fun onCreate() {
        super.onCreate()
        locationManager = getSystemService(Context.LOCATION_SERVICE) as LocationManager
        database = AppDatabase.getInstance(getApplication() as Application)
        prefs = TrackingPreferences(this)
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
        val lapDistance = prefs.autoLapDistanceMeters
        nextAutoLapDistanceMeters = if (lapDistance > 0) {
            (kotlin.math.floor(currentDistanceMeters() / lapDistance) + 1.0) * lapDistance
        } else 0.0
        if (!isPaused) {
            startForegroundIfNeeded()
            startLocationUpdates()
            startSensorUpdates()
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
            ACTION_START_RUN -> { activityType = prefs.defaultActivityType; startRun(); START_NOT_STICKY }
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


    private fun startRun() {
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
        publishWidgetStatus(force = true)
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

    /** Surface degraded GPS quality on the foreground notification (spec §14). */
    private fun updateNotificationText(accuracy: Float) {
        val degraded = accuracy > prefs.degradedGpsThresholdMeters
        if (degraded == lastNotificationDegraded) return
        lastNotificationDegraded = degraded
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        manager.notify(
            1,
            NotificationCompat.Builder(this, "tracking_service_channel")
                .setContentTitle("Personal Running Tracker")
                .setContentText(if (degraded) "Tracking — poor GPS, sensor-assisted" else "Tracking")
                .setSmallIcon(dev.schrammel.personal_running_tracker.R.drawable.ic_runner)
                .setOngoing(true)
                .build()
        )
    }

    private fun startForegroundIfNeeded() {
        val notification = NotificationCompat.Builder(this, "tracking_service_channel")
            .setContentTitle("Personal Running Tracker")
            .setContentText("Tracking")
            .setSmallIcon(dev.schrammel.personal_running_tracker.R.drawable.ic_runner)
            .build()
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
        val minTime = prefs.tuningGpsMinIntervalMs.coerceAtLeast(1_000L)
        val minDistance = prefs.tuningGpsMinDistanceMeters.coerceAtLeast(1f)
        return when (profile) {
            "Saver" -> Pair(prefs.saverGpsMinIntervalMs, prefs.saverGpsMinDistanceMeters)
            "High Accuracy" -> Pair(prefs.highAccuracyGpsMinIntervalMs, prefs.highAccuracyGpsMinDistanceMeters)
            else -> Pair(minTime, minDistance)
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
        isSpeedRequired = false
        isAltitudeRequired = false
        // accuracy = android.location.Criteria.ACCURACY_HIGH  // Removed: ACCURACY_HIGH is out of range [0, 2] in Android 35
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
        // Outlier rejection: a wild inaccurate fix must not poison the route,
        // distance, splits or map. Drop it entirely and keep the previous anchor.
        if (dev.schrammel.personal_running_tracker.domain.gps.FixPlausibility.isImplausible(
                segment, gapMs, accuracy)
        ) {
            return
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
            if (effectiveSpeed >= prefs.runningSpeedThresholdMps) runSegmentMs += gapMs
            else walkSegmentMs += gapMs
        }
        // Partial wake lock while actually moving; released when stationary/paused (ultra #13)
        updateWakeLock(moving)
        if (isRunning) updateNotificationText(accuracy)
        publishWidgetStatus()
        lastLat = lat
        lastLng = lng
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
                String.format(Locale.US, "%.0f m from %s (alert at %.0f m)", distance, label, threshold)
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
        isRunning = false
        isPaused = false
        clearRouteState()
        updateWakeLock(false)
        publishWidgetStatus(elapsedMs, distanceOverride = currentDistanceMeters(), force = true)
        stopLocationUpdates()
        stopSensorUpdates()
        val distance = currentDistanceMeters()
        val finishedRunId = runId
        val finishedActivityType = activityType
        val finishedTrackingProfile = trackingProfile
        val finishedStepCount = stepCount
        val weatherCoordinates = if (prefs.weatherEnabled && finishedActivityType == "OUTDOOR_RUN") {
            lastLat?.let { lat -> lastLng?.let { lng -> lat to lng } }
        } else null
        if (finishedRunId > 0L) {
            lastFinishedRunId = finishedRunId
            finalizationScope.launch {
                try {
                    // Weather is optional and remote; never let it hold the save open.
                    withTimeoutOrNull(5_000L) { startWeatherJob?.join() }
                    val startWeather = startWeatherSummary
                    val endWeather = weatherCoordinates?.let { (lat, lng) ->
                        WeatherClient.current(lat, lng)?.displayText()
                    }
                    // Flush queued fixes first: elevation, splits and PR cache read from the DB
                    flushPendingGps()
                    val gpsRows = database.gpsDao().getGpsForRun(finishedRunId)
                    val (gain, loss) = dev.schrammel.personal_running_tracker.domain.elevation.ElevationCalculator
                        .totals(gpsRows.map { it.altitudeMeters })
                    // Persist the run with auto-generated ID to avoid timestamp collisions.
                    val run = RunEntity(
                        id = 0L,
                        startTimestamp = now - elapsedMs,
                        endTimestamp = now,
                        elapsedDurationSeconds = elapsedMs / 1000L,
                        movingDurationSeconds = movingMs / 1000L,
                        pausedDurationSeconds = (elapsedMs - movingMs) / 1000L,
                        distanceMeters = distance,
                        originalDistanceMeters = distance,
                        averagePaceSecondsPerMeter = if (distance > 0.0) (elapsedMs.toDouble() / 1000.0) / distance else 0.0,
                        averageSpeedMetersPerSecond = if (distance > 0.0) distance / (elapsedMs.toDouble() / 1000.0) else 0.0,
                        elevationGainMeters = gain,
                        elevationLossMeters = loss,
                        stepCount = finishedStepCount,
                        trackingProfile = finishedTrackingProfile,
                        trackingAlgorithmVersion = "1.0.0",
                        userAdjusted = false,
                        notes = "",
                        runningDurationSeconds = runMs / 1000L,
                        walkingDurationSeconds = walkMs / 1000L,
                        createdAt = now,
                        modifiedAt = now,
                        activityType = finishedActivityType,
                        startWeatherSummary = startWeather,
                        endWeatherSummary = endWeather,
                    )
                    val generatedRunId = persistFinishedRun(run) ?: return@launch
                    lastFinishedRunId = generatedRunId
                    // Update all related entities to use the generated run ID.
                    database.withTransaction {
                        database.gpsDao().updateRunId(finishedRunId, generatedRunId)
                        database.lapDao().updateRunId(finishedRunId, generatedRunId)
                        database.splitDao().updateRunId(finishedRunId, generatedRunId)
                        database.sensorDao().updateRunId(finishedRunId, generatedRunId)
                        database.estimatedPositionDao().updateRunId(finishedRunId, generatedRunId)
                        database.runDiagnosticDao().updateRunId(finishedRunId, generatedRunId)
                        database.runEventDao().updateRunId(finishedRunId, generatedRunId)
                        database.runPhotoDao().updateRunId(finishedRunId, generatedRunId)
                    }
                    runCatching {
                        database.withTransaction {
                            recordDiagnostics(generatedRunId, elapsedMs, distance)
                            computeAndStoreSplits(generatedRunId)
                            updatePersonalRecordCache(generatedRunId)
                            val allRuns = database.runDao().getAllRuns()
                            Log.i("TrackingService", "After derived data: ${allRuns.size} total runs in DB")
                            val currentRun = database.runDao().getRunById(generatedRunId)
                            if (currentRun != null &&
                                dev.schrammel.personal_running_tracker.domain.PersonalBestTracker
                                    .isNewPersonalBest(currentRun, allRuns)
                            ) {
                                dev.schrammel.personal_running_tracker.domain.PersonalBestTracker
                                    .notifyNewPersonalBest(currentRun, applicationContext)
                            }
                            if (prefs.milestoneNotificationsEnabled && currentRun != null) {
                                val previousMeters = allRuns.asSequence()
                                    .filter { it.id != generatedRunId }
                                    .sumOf { it.distanceMeters }
                                val crossed = dev.schrammel.personal_running_tracker.domain.stats.MilestoneChecker
                                    .newlyReached(previousMeters, currentRun.distanceMeters, allRuns.size == 1)
                                crossed.forEachIndexed { index, milestone ->
                                    val label = if (milestone == 0.0) "First run completed" else
                                        "${if (milestone >= 1000) "%.1f km".format(milestone / 1000.0) else "${milestone.toInt()} m"} lifetime distance reached"
                                    val notification = NotificationCompat.Builder(this@TrackingService, "milestones")
                                        .setSmallIcon(dev.schrammel.personal_running_tracker.R.drawable.ic_runner)
                                        .setContentTitle("Running milestone")
                                        .setContentText(label)
                                        .setAutoCancel(true)
                                        .build()
                                    (getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager)
                                        .notify(20_000 + (milestone.toInt() / 1000) + index, notification)
                                }
                            }
                        }
                    }.onFailure { logFinalizationFailure("derived run data", it) }
                } catch (error: Throwable) {
                    logFinalizationFailure("run save", error)
                    notifyRunSaveFailure()
                } finally {
                    runCatching { database.runStateDao().clear() }
                    runCatching { stopForeground(0) }
                    stopSelf()
                }
            }
            // The service is stopped from the coroutine above, only after the run
            // has been committed. Stopping now could end the process mid-write.
            return
        }
        stopForeground(0)
        stopSelf()
    }

    /**
     * Writes the finished run before anything else. Retries briefly because a
     * transient SQLite/SQLCipher failure must not cost the user their run.
     * Returns the generated run ID on success, null on failure.
     */
    private suspend fun persistFinishedRun(run: RunEntity): Long? {
        repeat(3) { attempt ->
            val result = runCatching { database.runDao().insertRun(run) }
            if (result.isSuccess) {
                val generatedId = result.getOrThrow()
                Log.i("TrackingService", "Run saved successfully with generated ID: $generatedId")
                // Verify the run is immediately readable
                val verifyRun = database.runDao().getRunById(generatedId)
                Log.i("TrackingService", "Verify read: ${if (verifyRun != null) "FOUND id=${verifyRun.id}" else "NOT FOUND"}")
                return generatedId
            }
            logFinalizationFailure("run save attempt ${attempt + 1}", result.exceptionOrNull()!!)
            if (attempt < 2) delay(500)
        }
        notifyRunSaveFailure()
        return null
    }

    private fun logFinalizationFailure(stage: String, error: Throwable) {
        Log.e("TrackingService", "Failed to persist $stage for run $lastFinishedRunId", error)
        runCatching {
            val timestamp = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date())
            FileWriter(File(filesDir, "crash_log.txt"), true).use { writer ->
                writer.append("[$timestamp] [RUN_SAVE_FAILURE] $stage: ${error.stackTraceToString()}\n")
            }
        }
    }

    private fun notifyRunSaveFailure() {
        runCatching {
            val notification = NotificationCompat.Builder(this, "run_save_errors")
                .setSmallIcon(dev.schrammel.personal_running_tracker.R.drawable.ic_runner)
                .setContentTitle("Run could not be saved")
                .setContentText("Your run data is still in memory. Open the app and finish again.")
                .setAutoCancel(true)
                .build()
            (getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager)
                .notify(30_000, notification)
        }
    }

    /** Fetched by MainActivity after finish to show the run summary. */
    suspend fun fetchLastRunSummary(): RunEntity? =
        lastFinishedRunId.takeIf { it > 0L }?.let { database.runDao().getRunById(it) }
    suspend fun fetchLastRunDiagnostic(): RunDiagnostic? =
        lastFinishedRunId.takeIf { it > 0L }?.let {
            database.runDiagnosticDao().getDiagnosticByRunId(it)
        }

    /** Incremental PR cache update: keep the best time per configured distance. */
    private suspend fun updatePersonalRecordCache(runId: Long) {
        val targets = prefs.prDistanceKmList.split(",")
            .mapNotNull { it.trim().toDoubleOrNull() }.filter { it > 0 }.map { it * 1000.0 }
        val points = database.gpsDao().getGpsForRun(runId).map {
            dev.schrammel.personal_running_tracker.domain.split.GpsPoint(
                it.latitude, it.longitude, it.altitudeMeters, it.timestamp)
        }
        for (target in targets) {
            val pr = dev.schrammel.personal_running_tracker.domain.stats.StatisticsEngine
                .bestTimeForDistance(points, target, runId) ?: continue
            val current = database.personalRecordCacheDao().get(target)
            if (current == null || pr.bestSeconds < current.bestSeconds) {
                database.personalRecordCacheDao().upsert(
                    dev.schrammel.personal_running_tracker.data.PersonalRecordCache(
                        distanceMeters = target, bestSeconds = pr.bestSeconds,
                        runId = runId, updatedAt = System.currentTimeMillis())
                )
            }
        }
    }

    private suspend fun computeAndStoreSplits(runId: Long) {
        val points = database.gpsDao().getGpsForRun(runId).map {
            GpsPoint(it.latitude, it.longitude, it.altitudeMeters, it.timestamp)
        }
        val splits = SplitCalculator.computeSplits(points, prefs.splitLengthMeters)
        database.splitDao().deleteSplitsForRun(runId)
        if (splits.isNotEmpty()) {
            database.splitDao().insertSplits(splits.map {
                SplitEntity(
                    runId = runId,
                    splitNumber = it.splitNumber,
                    distanceMeters = it.distanceMeters,
                    durationSeconds = it.durationMs / 1000L,
                    averagePaceSecondsPerMeter = it.averagePaceSecondsPerMeter,
                    averageSpeedMetersPerSecond = it.averageSpeedMetersPerSecond,
                    elevationChangeMeters = it.elevationChangeMeters,
                )
            })
        }
    }

    private suspend fun recordDiagnostics(runId: Long, durationMs: Long, fusedDistanceMeters: Double) {
        val benchEnabled = prefs.batteryBenchmarkEnabled
        val batteryStart = if (benchEnabled) batteryStartPct else null
        val batteryEnd = if (benchEnabled) getBatteryLevel() else null
        // Compute battery consumed percent: (start - end), clamped to 0-100
        val batteryConsumed = if (batteryStart != null && batteryEnd != null) {
            (batteryStart - batteryEnd).coerceAtLeast(0).coerceAtMost(100)
        } else 0
        val batteryDurationMs = durationMs
        val gpsCount = gpsFixCount
        val sensorCount = sensorFixCount
        val fusedVsGpsDelta = rawGpsDistanceMeters - fusedDistanceMeters
        val maxAccuracy = if (gpsFixCount > 0) maxAccuracyMetersSeen else 0f
        val accuracyRating = when {
            gpsFixCount == 0 -> null
            maxAccuracy <= prefs.ratingExcellentMeters -> 5
            maxAccuracy <= prefs.ratingGoodMeters -> 4
            maxAccuracy <= prefs.ratingFairMeters -> 3
            maxAccuracy <= prefs.ratingPoorMeters -> 2
            else -> 1
        }

        val diagnostic = RunDiagnostic(
            runId = runId,
            batteryStartPercent = batteryStart,
            batteryEndPercent = batteryEnd,
            batteryConsumedPercent = batteryConsumed,
            batteryDurationMs = batteryDurationMs,
            gpsFixCount = gpsCount,
            sensorFixCount = sensorCount,
            fusedVsGpsDeltaMeters = fusedVsGpsDelta,
            maxAccuracyMeters = maxAccuracy,
            accuracyRating = accuracyRating
        )

        database.runDiagnosticDao().insertDiagnostic(diagnostic)
    }

    private fun discardRun() {
        val discardedRunId = runId
        isRunning = false
        isPaused = false
        clearRouteState()
        publishWidgetStatus(0L, 0.0, force = true)
        synchronized(pendingGps) { pendingGps.clear() }  // discarded run must not persist queued fixes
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
        serviceScope.cancel()
        updateWakeLock(false)
        stopLocationUpdates()
        stopSensorUpdates()
    }
}
