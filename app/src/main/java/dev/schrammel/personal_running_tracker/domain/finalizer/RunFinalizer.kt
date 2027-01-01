package dev.schrammel.personal_running_tracker.domain.finalizer

import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import androidx.core.app.NotificationCompat
import dev.schrammel.personal_running_tracker.R
import dev.schrammel.personal_running_tracker.data.AppDatabase
import dev.schrammel.personal_running_tracker.data.GpsEntity
import dev.schrammel.personal_running_tracker.domain.gps.GpxSmoother
import dev.schrammel.personal_running_tracker.data.PersonalRecordCache
import dev.schrammel.personal_running_tracker.data.RunDiagnostic
import dev.schrammel.personal_running_tracker.data.RunEntity
import dev.schrammel.personal_running_tracker.data.SplitEntity
import dev.schrammel.personal_running_tracker.domain.PersonalBestTracker
import dev.schrammel.personal_running_tracker.domain.elevation.ElevationCalculator
import dev.schrammel.personal_running_tracker.domain.split.GpsPoint
import dev.schrammel.personal_running_tracker.domain.split.SplitCalculator
import dev.schrammel.personal_running_tracker.domain.stats.MilestoneChecker
import dev.schrammel.personal_running_tracker.domain.stats.StatisticsEngine
import dev.schrammel.personal_running_tracker.domain.units.Units
import dev.schrammel.personal_running_tracker.settings.TrackingPreferences
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import androidx.room.withTransaction
import java.io.File
import java.io.FileWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import dev.schrammel.personal_running_tracker.weather.WeatherClient

/** Handles all post-run finalization: persistence, diagnostics, splits, records, notifications. */
class RunFinalizer(
    private val database: AppDatabase,
    private val prefs: TrackingPreferences,
    private val context: Context,
    private val finalizationScope: CoroutineScope,
) {

    /** Finalizes a run asynchronously. Returns the generated run ID on success. */
    fun finalizeRun(
        runId: Long,
        elapsedMs: Long,
        movingMs: Long,
        runMs: Long,
        walkMs: Long,
        distance: Double,
        stepCount: Long,
        trackingProfile: String,
        activityType: String,
        startWeatherSummary: String?,
        weatherCoordinates: Pair<Double, Double>?,
        now: Long,
        gpsFixCount: Int,
        sensorFixCount: Int,
        rawGpsDistanceMeters: Double,
        maxAccuracyMetersSeen: Float,
        batteryStartPct: Int?,
        onComplete: (Long) -> Unit,
        onFailure: (String, Throwable) -> Unit,
    ) {
        finalizationScope.launch {
            try {
                withTimeoutOrNull(5_000L) { /* startWeatherJob?.join() */ }
                val startWeather = startWeatherSummary
                val endWeather = weatherCoordinates?.let { (lat, lng) ->
                    WeatherClient.current(lat, lng)?.displayText()
                }

                flushPendingGps()
                val gpsRows = database.gpsDao().getGpsForRun(runId)
                val (gain, loss) = ElevationCalculator.totals(gpsRows.map { it.altitudeMeters })
                // Smooth the raw GPS track to remove jitter before computing final distance.
                // Only applies outdoors with at least two fixes; falls back to the original
                // distance when smoothing looks unreasonable.
                val smoothingEnabled = prefs.tuningGpsSmoothingEnabled
                val smoothingWindowMs = prefs.tuningGpsSmoothingWindowMs
                val smoothingStddevMs = prefs.tuningGpsSmoothingStddevMs
                val smoothingApplied = activityType == "OUTDOOR_RUN" && gpsRows.size >= 2 && smoothingEnabled
                val smoothedGps = if (smoothingApplied) {
                    GpxSmoother.smooth(gpsRows, smoothingWindowMs, smoothingStddevMs)
                } else gpsRows
                val rawChordDistance = if (activityType == "OUTDOOR_RUN" && gpsRows.size >= 2) {
                    GpxSmoother.computeDistanceFromSmoothed(gpsRows)
                } else 0.0
                val smoothedDistance = if (smoothingApplied) {
                    GpxSmoother.computeDistanceFromSmoothed(smoothedGps)
                } else 0.0
                val choice = if (activityType == "OUTDOOR_RUN") {
                    dev.schrammel.personal_running_tracker.domain.gps.PostRunDistance.chooseOutdoor(
                        runtimeDistanceMeters = distance,
                        rawGpsChordMeters = rawChordDistance,
                        smoothedDistanceMeters = smoothedDistance,
                        smoothingApplied = smoothingApplied,
                    )
                } else dev.schrammel.personal_running_tracker.domain.gps.PostRunDistance.Choice(distance, false)
                val finalDistance = choice.finalDistanceMeters
                // Splits must be computed from the exact track that produced finalDistance.
                val distanceTrackRows = if (choice.useSmoothedTrack) smoothedGps else gpsRows
                val distanceTrackPoints = distanceTrackRows.map {
                    GpsPoint(it.latitude, it.longitude, it.altitudeMeters, it.timestamp)
                }
                // Pace/speed from moving time when movement was recorded (matches live semantics).
                val paceDurationSeconds = (if (movingMs > 0L) minOf(movingMs, elapsedMs) else elapsedMs).toDouble() / 1000.0

                val run = RunEntity(
                    id = 0L,
                    startTimestamp = now - elapsedMs,
                    endTimestamp = now,
                    elapsedDurationSeconds = elapsedMs / 1000L,
                    movingDurationSeconds = minOf(movingMs, elapsedMs) / 1000L,
                    pausedDurationSeconds = ((elapsedMs - minOf(movingMs, elapsedMs)).coerceAtLeast(0L)) / 1000L,
                    distanceMeters = finalDistance,
                    originalDistanceMeters = distance,
                    averagePaceSecondsPerMeter = if (finalDistance > 0.0 && paceDurationSeconds > 0.0) paceDurationSeconds / finalDistance else 0.0,
                    averageSpeedMetersPerSecond = if (finalDistance > 0.0 && paceDurationSeconds > 0.0) finalDistance / paceDurationSeconds else 0.0,
                    elevationGainMeters = gain,
                    elevationLossMeters = loss,
                    stepCount = stepCount,
                    trackingProfile = trackingProfile,
                    trackingAlgorithmVersion = "1.0.0",
                    userAdjusted = false,
                    notes = "",
                    runningDurationSeconds = runMs / 1000L,
                    walkingDurationSeconds = walkMs / 1000L,
                    createdAt = now,
                    modifiedAt = now,
                    activityType = activityType,
                    startWeatherSummary = startWeather,
                    endWeatherSummary = endWeather,
                )
                val generatedRunId = persistFinishedRun(run) ?: return@launch

                database.withTransaction {
                    database.gpsDao().updateRunId(runId, generatedRunId)
                    database.lapDao().updateRunId(runId, generatedRunId)
                    database.splitDao().updateRunId(runId, generatedRunId)
                    database.sensorDao().updateRunId(runId, generatedRunId)
                    database.estimatedPositionDao().updateRunId(runId, generatedRunId)
                    database.runDiagnosticDao().updateRunId(runId, generatedRunId)
                    database.runEventDao().updateRunId(runId, generatedRunId)
                database.runPhotoDao().updateRunId(runId, generatedRunId)
            }

            try {
                database.withTransaction {
                    recordDiagnostics(generatedRunId, elapsedMs, distance, gpsFixCount, sensorFixCount, rawGpsDistanceMeters, maxAccuracyMetersSeen, batteryStartPct)
                    computeAndStoreSplits(generatedRunId, distanceTrackPoints)
                    updatePersonalRecordCache(generatedRunId)
                    val allRuns = database.runDao().getAllRuns()
                    val currentRun = database.runDao().getRunById(generatedRunId)
                    if (currentRun != null && PersonalBestTracker.isNewPersonalBest(currentRun, allRuns)) {
                        PersonalBestTracker.notifyNewPersonalBest(currentRun, context)
                    }
                    if (prefs.milestoneNotificationsEnabled && currentRun != null) {
                        val previousMeters = allRuns.asSequence()
                            .filter { it.id != generatedRunId }
                            .sumOf { it.distanceMeters }
                        val crossed = MilestoneChecker.newlyReached(previousMeters, currentRun.distanceMeters, allRuns.size == 1)
                        crossed.forEachIndexed { index, milestone ->
                            val label = if (milestone == 0.0) "First run completed" else {
                                val milestoneText = if (milestone >= 1000) {
                                    Units.formatLocale(
                                        "%.1f %s",
                                        Units.distance(milestone, prefs.distanceUnit.name),
                                        Units.distanceLabel(prefs.distanceUnit.name),
                                    )
                                } else Units.formatLocale("%.0f m", milestone)
                                "$milestoneText lifetime distance reached"
                            }
                            val notification = NotificationCompat.Builder(context, "milestones")
                                .setSmallIcon(R.drawable.ic_runner)
                                .setContentTitle("Running milestone")
                                .setContentText(label)
                                .setAutoCancel(true)
                                .build()
                            (context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager)
                                .notify(20_000 + (milestone.toInt() / 1000) + index, notification)
                        }
                    }
                }
            } catch (error: Throwable) {
                onFailure("derived run data", error)
            }

            onComplete(generatedRunId)
            } catch (error: Throwable) {
                onFailure("run save", error)
            }
        }
    }

    private suspend fun flushPendingGps() {
        // GPS flush is handled by TrackingService before calling finalizeRun
    }

    private suspend fun persistFinishedRun(run: RunEntity): Long? = database.withTransaction {
        repeat(3) { attempt ->
            try {
                val generatedId = database.runDao().insertRun(run)
                return@withTransaction generatedId
            } catch (error: Throwable) {
                logFinalizationFailure("run save attempt ${attempt + 1}", error)
                if (attempt < 2) delay(500)
            }
        }
        notifyRunSaveFailure()
        null
    }

    private suspend fun recordDiagnostics(
        runId: Long,
        durationMs: Long,
        fusedDistanceMeters: Double,
        gpsFixCount: Int,
        sensorFixCount: Int,
        rawGpsDistanceMeters: Double,
        maxAccuracyMetersSeen: Float,
        batteryStartPct: Int?,
    ) {
        val benchEnabled = prefs.batteryBenchmarkEnabled
        val batteryStart = if (benchEnabled) batteryStartPct else null
        val batteryEnd = if (benchEnabled) getBatteryLevel() else null
        val batteryConsumed = if (batteryStart != null && batteryEnd != null) {
            (batteryStart - batteryEnd).coerceAtLeast(0).coerceAtMost(100)
        } else 0
        val batteryDurationMs = durationMs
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
            gpsFixCount = gpsFixCount,
            sensorFixCount = sensorFixCount,
            fusedVsGpsDeltaMeters = fusedVsGpsDelta,
            maxAccuracyMeters = maxAccuracy,
            accuracyRating = accuracyRating
        )

        database.runDiagnosticDao().insertDiagnostic(diagnostic)
    }

    private suspend fun computeAndStoreSplits(runId: Long, points: List<GpsPoint>) {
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

    private suspend fun updatePersonalRecordCache(runId: Long) {
        val targets = prefs.prDistanceKmList.split(",")
            .mapNotNull { it.trim().toDoubleOrNull() }.filter { it > 0 }.map { it * 1000.0 }
        val points = database.gpsDao().getGpsForRun(runId).map {
            GpsPoint(it.latitude, it.longitude, it.altitudeMeters, it.timestamp)
        }
        for (target in targets) {
            val pr = StatisticsEngine.bestTimeForDistance(points, target, runId) ?: continue
            val current = database.personalRecordCacheDao().get(target)
            if (current == null || pr.bestSeconds < current.bestSeconds) {
                database.personalRecordCacheDao().upsert(
                    PersonalRecordCache(
                        distanceMeters = target, bestSeconds = pr.bestSeconds,
                        runId = runId, updatedAt = System.currentTimeMillis())
                )
            }
        }
    }

    private fun getBatteryLevel(): Int? {
        return try {
            val filter = android.content.IntentFilter(android.content.Intent.ACTION_BATTERY_CHANGED)
            val battery = context.registerReceiver(null, filter)
            val level = battery?.getIntExtra(android.os.BatteryManager.EXTRA_LEVEL, -1) ?: -1
            val scale = battery?.getIntExtra(android.os.BatteryManager.EXTRA_SCALE, -1) ?: -1
            if (level >= 0 && scale > 0) (level * 100 / scale) else null
        } catch (e: Exception) {
            null
        }
    }

    private fun logFinalizationFailure(stage: String, error: Throwable) {
        android.util.Log.e("RunFinalizer", "Failed to persist $stage", error)
        try {
            val timestamp = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date())
            FileWriter(File(context.filesDir, "crash_log.txt"), true).use { writer ->
                writer.append("[$timestamp] [RUN_SAVE_FAILURE] $stage: ${error.stackTraceToString()}\n")
            }
        } catch (e: Exception) {
            // Ignore logging failures
        }
    }

    private fun notifyRunSaveFailure() {
        try {
            val notification = NotificationCompat.Builder(context, "run_save_errors")
                .setSmallIcon(R.drawable.ic_runner)
                .setContentTitle("Run could not be saved")
                .setContentText("Your run data is still in memory. Open the app and finish again.")
                .setAutoCancel(true)
                .build()
            (context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager)
                .notify(9999, notification)
        } catch (e: Exception) {
            // Ignore notification failures
        }
    }

    companion object {
        fun create(database: AppDatabase, prefs: TrackingPreferences, context: Context): RunFinalizer {
            val finalizationScope = CoroutineScope(Dispatchers.IO + SupervisorJob())
            return RunFinalizer(database, prefs, context, finalizationScope)
        }
    }
}