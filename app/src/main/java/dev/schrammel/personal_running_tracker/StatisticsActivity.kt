package dev.schrammel.personal_running_tracker
import dev.schrammel.personal_running_tracker.domain.units.fmtUs

import android.app.Application
import android.content.Intent
import android.os.Bundle
import android.widget.ArrayAdapter
import android.widget.Spinner
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import dev.schrammel.personal_running_tracker.data.AppDatabase
import dev.schrammel.personal_running_tracker.data.toRecord
import dev.schrammel.personal_running_tracker.data.toObservation
import dev.schrammel.personal_running_tracker.domain.split.GpsPoint
import dev.schrammel.personal_running_tracker.domain.stats.Comparison
import dev.schrammel.personal_running_tracker.domain.stats.PersonalRecord
import dev.schrammel.personal_running_tracker.domain.stats.RacePredictor
import dev.schrammel.personal_running_tracker.domain.stats.RacePrediction
import dev.schrammel.personal_running_tracker.domain.stats.StatisticsEngine
import dev.schrammel.personal_running_tracker.domain.stats.StreakCalculator
import dev.schrammel.personal_running_tracker.domain.stats.StreakSummary
import dev.schrammel.personal_running_tracker.domain.stats.Totals
import dev.schrammel.personal_running_tracker.domain.stats.GoalEngine
import dev.schrammel.personal_running_tracker.domain.stats.TargetTracker
import dev.schrammel.personal_running_tracker.domain.stats.TargetGoalPresentation
import dev.schrammel.personal_running_tracker.domain.units.Units
import dev.schrammel.personal_running_tracker.model.TimeRange
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Statistics section (spec §8): overview, comparison, rolling chart, personal records. */
class StatisticsActivity : AppLockActivity() {

    private lateinit var overview: TextView
    private lateinit var comparisonText: TextView
    private lateinit var prText: TextView
    private var selectedRange: TimeRange = TimeRange.LAST_30_DAYS

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_statistics)
        findViewById<android.view.View>(R.id.backButton).setOnClickListener { finish() }
        overview = findViewById(R.id.statsOverview)
        comparisonText = findViewById(R.id.statsComparison)
        prText = findViewById(R.id.prText)
        findViewById<android.view.View>(R.id.heatmapButton).setOnClickListener {
            startActivity(Intent(this, HeatmapActivity::class.java))
        }

        val ranges = listOf(
            TimeRange.LAST_7_DAYS, TimeRange.LAST_30_DAYS, TimeRange.LAST_90_DAYS,
            TimeRange.LAST_365_DAYS, TimeRange.CURRENT_WEEK, TimeRange.CURRENT_MONTH,
            TimeRange.CURRENT_YEAR, TimeRange.PREVIOUS_YEAR, TimeRange.ALL_TIME,
        )
        val spinner = findViewById<Spinner>(R.id.rangeSpinner)
        spinner.adapter = ArrayAdapter(
            this, android.R.layout.simple_spinner_dropdown_item,
            ranges.map { it.label }
        )
        spinner.onItemSelectedListener = object : android.widget.AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: android.widget.AdapterView<*>?, view: android.view.View?, pos: Int, id: Long) {
                selectedRange = ranges[pos]
                reload()
            }
            override fun onNothingSelected(parent: android.widget.AdapterView<*>?) {}
        }
        reload()
    }

    private fun reload() {
        lifecycleScope.launch {
            val db = AppDatabase.getInstance(applicationContext as Application)
            val now = System.currentTimeMillis()
            // All aggregation happens off the main thread; only UI assignment below.
            val computed = withContext(Dispatchers.IO) {
                val allRuns = db.runDao().observeAllRuns().first().map { it.toRecord() }
                val filtered = StatisticsEngine.filterRuns(allRuns, selectedRange, now)
                val totals = StatisticsEngine.totals(filtered, now)

                val previous = previousWindowTotals(allRuns, selectedRange, now)
                val comparison = previous?.let { StatisticsEngine.compare(totals, it) }

                val prefs = prefs()
                val rolling = StatisticsEngine.rollingDistance(allRuns, prefs.rollingWindowDays, now)
                val trends = StatisticsEngine.weeklyTrends(allRuns, prefs.chartWeeks, now)
                val distribution = StatisticsEngine.distanceDistribution(
                    allRuns, distanceUnit = prefs.distanceUnit.name,
                )
                val fitness = dev.schrammel.personal_running_tracker.domain.stats.FitnessFreshnessCalculator.compute(
                    allRuns, now, prefs.fitnessDecayDays, prefs.fatigueDecayDays, prefs.gapCoefficient)
                val paceZoneTotals = mutableMapOf<Int, Long>()
                for (run in filtered.filter { it.activityType == "OUTDOOR_RUN" }) {
                    val observations = db.gpsDao().getGpsForRun(run.id).map { it.toObservation() }
                    dev.schrammel.personal_running_tracker.domain.stats.PaceZoneCalculator
                        .computeZones(observations, prefs.gapCoefficient, listOf(
                            prefs.paceZoneBoundary1Percent, prefs.paceZoneBoundary2Percent,
                            prefs.paceZoneBoundary3Percent, prefs.paceZoneBoundary4Percent,
                        )).forEach { (zone, seconds) ->
                            paceZoneTotals[zone] = (paceZoneTotals[zone] ?: 0L) + seconds
                        }
                }
                val targetProgress = db.targetDao().getAll().map { target ->
                    val progress = (TargetTracker(target).progress(allRuns, now).coerceIn(0.0, 1.0) * 100).toInt()
                    "${TargetGoalPresentation.kindLabel(target.kind)} ${TargetGoalPresentation.formatValue(target.kind, target.targetValue)}: $progress%"
                }
                val goalProgress = db.goalDao().getAll().map { goal ->
                    val progress = (GoalEngine(goal).progress(allRuns, now).coerceIn(0.0, 1.0) * 100).toInt()
                    "${goal.period.lowercase().replaceFirstChar { it.uppercase() }} ${TargetGoalPresentation.kindLabel(goal.kind)} ${TargetGoalPresentation.formatValue(goal.kind, goal.targetValue)}: $progress%"
                }

                val streak = StreakCalculator.compute(allRuns.map { it.startTimestamp }, now)
                val racePredictions = RacePredictor.predict(allRuns, now, 90)

                ComputedStats(allRuns, totals, comparison,
                    rolling.reversed().map { it.second.toFloat() },
                    trends, distribution, fitness, paceZoneTotals, (targetProgress + goalProgress).joinToString("\n"),
                    streak, racePredictions)
            }

            overview.text = formatTotals(computed.totals)
            comparisonText.text = computed.comparison?.let { formatComparison(it) } ?: ""
            findViewById<TextView>(R.id.fitnessFreshnessText).text =
                dev.schrammel.personal_running_tracker.domain.stats.FitnessFreshnessCalculator.summary(
                    computed.fitness.first, computed.fitness.second, computed.fitness.third) +
                    "\n" + dev.schrammel.personal_running_tracker.domain.stats.FitnessFreshnessCalculator.freshnessTag(computed.fitness.third)
            findViewById<TextView>(R.id.streakText).text = with(computed.streak) {
                fmtUs(
                    "Streak: %d %s (longest %d) · %d active %s in the last 30 days",
                    currentDays,
                    if (currentDays == 1) "day" else "days",
                    longestDays,
                    activeDaysLast30,
                    if (activeDaysLast30 == 1) "day" else "days",
                )
            }
            findViewById<TextView>(R.id.paceZonesText).text = "Pace zones (time): " +
                (1..5).joinToString("  ") { "Z$it ${computed.paceZones[it] ?: 0}s" }
            findViewById<TextView>(R.id.targetsGoalsProgressText).text = computed.targetGoalProgress

            val uiPrefs = prefs()
            fun distanceText(meters: Double) = Units.formatLocale(
                "%.1f %s",
                Units.distance(meters, uiPrefs.distanceUnit.name),
                Units.distanceLabel(uiPrefs.distanceUnit.name),
            )
            fun paceText(secondsPerKm: Double) =
                Units.paceText(secondsPerKm / 1000.0, uiPrefs.paceUnit.name) + " " + Units.paceLabel(uiPrefs.paceUnit.name)

            findViewById<TextView>(R.id.rollingChartTitle).text =
                "ROLLING ${uiPrefs.rollingWindowDays}-DAY DISTANCE"
            findViewById<TextView>(R.id.weeklyDistanceChartTitle).text =
                "WEEKLY DISTANCE (LAST ${uiPrefs.chartWeeks} WEEKS)"
            val charts = findViewById<dev.schrammel.personal_running_tracker.view.BarChartView>(R.id.rollingChart)
            charts.setValues(computed.rolling)
            charts.contentDescription = "Rolling distance chart. " + computed.rolling.mapIndexed { index, value ->
                "Point ${index + 1}: ${distanceText(value.toDouble())}"
            }.joinToString("; ").ifBlank { "No data" }
            val weeklyDistanceChart = findViewById<dev.schrammel.personal_running_tracker.view.BarChartView>(R.id.weeklyDistanceChart)
            weeklyDistanceChart.setValues(computed.trends.map { it.second.toFloat() })
            weeklyDistanceChart.contentDescription = "Weekly distance chart. " + computed.trends.mapIndexed { index, trend ->
                "Week ${index + 1}: ${distanceText(trend.second)}"
            }.joinToString("; ").ifBlank { "No data" }
            val weeklyPaceChart = findViewById<dev.schrammel.personal_running_tracker.view.BarChartView>(R.id.weeklyPaceChart)
            weeklyPaceChart.setValues(computed.trends.map { if (it.third > 0) it.third.toFloat() else 0f })
            weeklyPaceChart.contentDescription = "Weekly average pace chart. Lower bars are faster. " +
                computed.trends.mapIndexed { index, trend ->
                    "Week ${index + 1}: ${if (trend.third > 0) paceText(trend.third) else "No data"}"
                }.joinToString("; ").ifBlank { "No data" }
            findViewById<TextView>(R.id.distributionText).text =
                computed.distribution.joinToString("\n") { fmtUs("%-10s %d", it.first, it.second) }

            prText.text = withContext(Dispatchers.IO) { computePersonalRecords(db) }
            findViewById<TextView>(R.id.racePredictionsText).text =
                if (computed.racePredictions.isEmpty()) "Race predictions need at least one recent run with 1 km+ distance."
                else computed.racePredictions.joinToString("\n") {
                    fmtUs("%-8s %s", it.label, dev.schrammel.personal_running_tracker.domain.units.Units.durationText(it.seconds))
                }
        }
    }

    private class ComputedStats(
        val allRuns: List<dev.schrammel.personal_running_tracker.model.RunRecord>,
        val totals: Totals,
        val comparison: Comparison?,
        val rolling: List<Float>,
        val trends: List<Triple<Long, Double, Double>>,
        val distribution: List<Pair<String, Int>>,
        val fitness: Triple<Long, Long, Long>,
        val paceZones: Map<Int, Long>,
        val targetGoalProgress: String,
        val streak: StreakSummary,
        val racePredictions: List<RacePrediction>,
    )

    private fun prefs() = dev.schrammel.personal_running_tracker.settings.TrackingPreferences(this)

    /** Previous equal-length calendar window for comparison (spec §8.5). */
    private fun previousWindowTotals(
        allRuns: List<dev.schrammel.personal_running_tracker.model.RunRecord>,
        range: TimeRange,
        now: Long,
    ): Totals? {
        val bounds = StatisticsEngine.previousRangeBounds(range, now) ?: return null
        return StatisticsEngine.totals(
            allRuns.filter { it.startTimestamp in bounds.first until bounds.second },
            now,
        )
    }

    /** Best times from the incremental PR cache; falls back to a full scan
     *  when the cache is empty (e.g. data recorded before the cache existed). */
    private suspend fun computePersonalRecords(db: AppDatabase): String {
        val prefs = dev.schrammel.personal_running_tracker.settings.TrackingPreferences(this)
        val units = dev.schrammel.personal_running_tracker.domain.units.Units
        val targets = prefs.prDistanceKmList.split(",")
            .mapNotNull { it.trim().toDoubleOrNull() }
            .filter { it > 0 }
            .map { it * 1000.0 }
        if (targets.isEmpty()) return "No PR distances configured"

        val best = mutableMapOf<Double, PersonalRecord>()
        db.personalRecordCacheDao().getAll().forEach { row ->
            best[row.distanceMeters] = PersonalRecord(
                distanceMeters = row.distanceMeters,
                bestSeconds = row.bestSeconds,
                paceSecondsPerKm = 0.0,
                runId = row.runId,
            )
        }
        val missing = targets.filter { it !in best }
        if (missing.isNotEmpty()) {
            val runs = db.runDao().observeAllRuns().first()
            for (run in runs) {
                val points = db.gpsDao().getGpsForRun(run.id).map {
                    GpsPoint(it.latitude, it.longitude, it.altitudeMeters, it.timestamp)
                }
                for (target in missing) {
                    val pr = StatisticsEngine.bestTimeForDistance(points, target, run.id)
                    if (pr != null) {
                        val current = best[target]
                        if (current == null || pr.bestSeconds < current.bestSeconds) best[target] = pr
                    }
                }
            }
            for (target in missing) {
                val pr = best[target] ?: continue
                db.personalRecordCacheDao().upsert(
                    dev.schrammel.personal_running_tracker.data.PersonalRecordCache(
                        distanceMeters = target,
                        bestSeconds = pr.bestSeconds,
                        runId = pr.runId,
                        updatedAt = System.currentTimeMillis(),
                    )
                )
            }
        }

        fun formatTarget(target: Double): String {
            val label = units.formatLocale(
                "%.1f %s",
                units.distance(target, prefs.distanceUnit.name),
                units.distanceLabel(prefs.distanceUnit.name),
            )
            val pr = best[target] ?: return "$label  No GPS data"
            return "$label  ${units.elapsedText(pr.bestSeconds)}"
        }
        return targets.joinToString("\n") { formatTarget(it) }
    }

    private fun formatTotals(t: Totals): String {
        val prefs = dev.schrammel.personal_running_tracker.settings.TrackingPreferences(this)
        val units = dev.schrammel.personal_running_tracker.domain.units.Units
        fun dist(m: Double) = fmtUs("%.2f %s", units.distance(m, prefs.distanceUnit.name), units.distanceLabel(prefs.distanceUnit.name))
        fun hms(s: Long) = units.durationText(s)
        // Primary speed/pace metric respects the user's PACE/SPEED display setting.
        val primaryLabel = units.primaryMetricLabel(prefs.speedDisplayMode.name)
        val avgPrimary = units.speedOrPaceText(
            t.averageSpeedMetersPerSecond,
            t.averagePaceSecondsPerKm / 1000.0,
            prefs.speedDisplayMode.name, prefs.paceUnit.name, prefs.distanceUnit.name)
        return buildString {
            append(fmtUs("Runs:            %d\n", t.runCount))
            append(fmtUs("Distance:        %s\n", dist(t.totalDistanceMeters)))
            append(fmtUs("Time:            %s\n", hms(t.totalElapsedSeconds)))
            append(fmtUs("Moving:          %s\n", hms(t.totalMovingSeconds)))
            append(fmtUs("Avg distance:    %s\n", dist(t.averageDistanceMeters)))
            append(fmtUs("Avg %-12s %s\n", "$primaryLabel:", avgPrimary))
            append(fmtUs("Longest run:     %s\n", dist(t.longestRunMeters)))
            t.fastestRunPaceSecondsPerKm?.let { spk ->
                val secPerMeter = spk / 1000.0
                val fastestSpeed = if (secPerMeter > 0) 1.0 / secPerMeter else 0.0
                append(fmtUs("Fastest run:     %s\n", 
                    units.speedOrPaceText(
                        fastestSpeed, secPerMeter,
                        prefs.speedDisplayMode.name, prefs.paceUnit.name, prefs.distanceUnit.name)))
            }
            append(fmtUs("Avg weekly:      %s\n", dist(t.averageWeeklyDistanceMeters)))
            append(fmtUs("Avg monthly:     %s", dist(t.averageMonthlyDistanceMeters)))
        }
    }

    private fun formatComparison(c: Comparison): String {
        fun pct(v: Double?): String = if (v == null) "n/a" else fmtUs("%+.1f%%", v)
        val prefs = dev.schrammel.personal_running_tracker.settings.TrackingPreferences(this)
        val units = dev.schrammel.personal_running_tracker.domain.units.Units
        val displayMode = prefs.speedDisplayMode.name
        return buildString {
            append("vs previous period\n")
            append(fmtUs("Distance: %+.1f %s (%s)\n",
                units.distance(c.absoluteDeltaDistanceMeters, prefs.distanceUnit.name),
                units.distanceLabel(prefs.distanceUnit.name),
                pct(c.percentDeltaDistance)))
            append(fmtUs("Runs:     %+d (%s)\n", c.absoluteDeltaRuns, pct(c.percentDeltaRuns)))
            append(fmtUs("Time:     %+.0f min (%s)\n", c.absoluteDeltaSeconds / 60.0, pct(c.percentDeltaSeconds)))
            // Show only the primary metric delta the user prefers (PACE or SPEED).
            if (displayMode == "SPEED") {
                c.percentDeltaSpeed?.let { append(fmtUs("Speed:    %s\n", pct(it))) }
            } else {
                c.percentDeltaPace?.let { append(fmtUs("Pace:     %s (negative = faster)", pct(it))) }
            }
        }
    }
}
