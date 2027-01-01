package dev.schrammel.personal_running_tracker

import android.app.Application
import android.os.Bundle
import android.text.InputType
import android.view.View
import android.widget.ArrayAdapter
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import androidx.lifecycle.lifecycleScope
import com.google.android.material.switchmaterial.SwitchMaterial
import dev.schrammel.personal_running_tracker.BuildConfig
import dev.schrammel.personal_running_tracker.data.AppDatabase
import dev.schrammel.personal_running_tracker.data.BackupManager
import dev.schrammel.personal_running_tracker.data.GearEntity
import dev.schrammel.personal_running_tracker.data.GpsEntity
import dev.schrammel.personal_running_tracker.domain.gps.GpxSmoother
import dev.schrammel.personal_running_tracker.domain.units.Units
import dev.schrammel.personal_running_tracker.settings.TrackingPreferences
import dev.schrammel.personal_running_tracker.settings.DistanceUnit
import dev.schrammel.personal_running_tracker.settings.PaceUnit
import dev.schrammel.personal_running_tracker.settings.SpeedDisplayMode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale
import kotlin.math.roundToInt

/**
 * Comprehensive settings page: every value that used to be hardcoded in code is
 * editable here. Each control carries an ⓘ info icon; tapping it explains how
 * the setting is used. Deliberately exposes expert knobs that can degrade
 * tracking accuracy or battery life if set badly (per the user's request).
 */
class SettingsActivity : AppLockActivity() {

    private lateinit var prefs: TrackingPreferences
    private lateinit var container: LinearLayout
    private lateinit var scrollView: ScrollView
    private var currentSectionContent: LinearLayout? = null
    private var lastBackupView: TextView? = null
    private var smoothingPreviewView: View? = null
    private var searchQuery = ""
    private val expandedSections = mutableSetOf<SettingsSection>()
    private val db by lazy { AppDatabase.getInstance(applicationContext as Application) }
    private data class SettingsSection(
        val title: String,
        val root: LinearLayout,
        val content: LinearLayout,
        val chevron: TextView,
        val isExpert: Boolean = false,
    )
    private data class SliderBinding(
        val bar: SeekBar,
        val valueView: TextView,
        val labelText: String,
        val minValue: Double,
        val maxValue: Double,
        val step: Double,
        val unit: String,
        val get: () -> Double,
    )
    private val sections = mutableListOf<SettingsSection>()
    private val sliderBindings = mutableListOf<SliderBinding>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_settings)
        prefs = TrackingPreferences(this)
        container = findViewById(R.id.settingsContainer)
        scrollView = findViewById(R.id.settingsScroll)
        buildAll()
        filterSections("")
        findViewById<android.view.View>(R.id.backButton).setOnClickListener { finish() }
        findViewById<EditText>(R.id.settingsSearch).addTextChangedListener(
            object : android.text.TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) =
                    filterSections(s?.toString().orEmpty())
                override fun afterTextChanged(s: android.text.Editable?) = Unit
            },
        )
    }

    private fun filterSections(query: String) {
        val term = query.trim()
        searchQuery = term
        var visibleCount = 0
        sections.forEach { section ->
            val matches = term.isEmpty() || section.title.contains(term, ignoreCase = true) ||
                (0 until section.content.childCount).any { index ->
                    val child = section.content.getChildAt(index)
                    when (child) {
                        is TextView -> child.text.contains(term, ignoreCase = true)
                        is Spinner -> (0 until (child.adapter?.count ?: 0)).any { item ->
                            child.adapter.getItem(item)?.toString()?.contains(term, ignoreCase = true) == true
                        }
                        else -> false
                    }
                }
            val allowed = !section.isExpert || prefs.showExpertSettings
            val visible = matches && allowed
            if (visible) visibleCount++
            section.root.visibility = if (visible) View.VISIBLE else View.GONE
            val expanded = if (term.isNotEmpty()) visible else section in expandedSections
            section.content.visibility = if (visible && expanded) View.VISIBLE else View.GONE
            section.chevron.text = if (visible && expanded) "▼" else "▶"
            section.root.getChildAt(0).contentDescription =
                "${section.title} settings section, ${if (visible && expanded) "expanded" else "collapsed"}"
        }
        findViewById<TextView>(R.id.settingsNoResults).visibility =
            if (term.isNotEmpty() && visibleCount == 0) View.VISIBLE else View.GONE
    }

    private fun buildAll() {
        section("Units & profile")
        choice("Tracking profile", listOf("Saver", "Balanced", "High Accuracy"),
            { prefs.trackingProfile }, { prefs.trackingProfile = it },
            "Selects the GPS scheduling and sensor-reliance defaults. " +
                "Saver = fewest fixes and most battery saving, High Accuracy = most fixes. " +
                "Adaptive behaviour is active in all profiles.")
        choice("Distance unit", listOf("KILOMETERS", "MILES"),
            { prefs.distanceUnit.name }, { prefs.distanceUnit = DistanceUnit.valueOf(it) },
            "Used for every distance and speed shown: live display, run summary, " +
                "statistics, splits and history rows.")
        choice("Pace unit", listOf("MIN_PER_KM", "MIN_PER_MILE"),
            { prefs.paceUnit.name }, { prefs.paceUnit = PaceUnit.valueOf(it) },
            "Converts the pace display between min/km and min/mi.")
        choice("Speed display mode", listOf("PACE", "SPEED"),
            { prefs.speedDisplayMode.name }, { prefs.speedDisplayMode = SpeedDisplayMode.valueOf(it) },
            "Choose whether the primary live metric shows pace (min/km) or speed (km/h). " +
                "Both are always available in the run summary and statistics.")

        section("Behaviour")
        switch("Automatic pause", { prefs.autoPauseEnabled }, { prefs.autoPauseEnabled = it },
            "When enabled, stationary periods (waiting at lights, aid stations) do not " +
                "accumulate moving time. Total elapsed time always keeps running.")
        seek("Auto-pause sensitivity (0-10)", 0, 10,
            { prefs.autoPauseSensitivity }, { prefs.autoPauseSensitivity = it },
            "How easily the run is considered stationary. Higher values require more speed " +
                "to count as moving and pause more readily: 0 = least sensitive, 10 = most sensitive. " +
                "Feeds the moving-time threshold and the wake-lock.")
        switch("Keep screen on during run", { prefs.screenOnEnabled }, { prefs.screenOnEnabled = it },
            "Prevents the screen from turning off while a run is active. Costs battery; " +
                "useful when you glance at the display constantly.")
        switch("Require device authentication", { prefs.appLockEnabled }, { prefs.appLockEnabled = it },
            "Requires the device PIN, pattern or password when reopening the app after it has been in the background. " +
                "Configure a secure screen lock in Android settings first.")
        switch("Ultra mode (minimal display while running)", { prefs.ultraModeEnabled },
            { prefs.ultraModeEnabled = it },
            "Hides pace, speed and accuracy during a run so only the giant elapsed clock " +
                "and distance remain. Made for multi-hour efforts where every glance matters.")
        switch("Show expert settings", { prefs.showExpertSettings },
            { enabled ->
                prefs.showExpertSettings = enabled
                filterSections(searchQuery)
            },
            "Reveals GPS scheduling, algorithm tuning, diagnostics and map-colour thresholds. " +
                "These knobs can drain battery or degrade accuracy if set badly; most runs do not need them.")

        section("Run / walk & long efforts")
        slider("Running speed threshold (above = RUN)", 1.0, 4.0, 0.1, { prefs.runningSpeedThresholdMps.toDouble() },
            { prefs.runningSpeedThresholdMps = it.toFloat() }, "m/s", 2.2,
            "Speeds above this are classified as RUNNING, below as WALKING in the live " +
                "display and the run/walk time breakdown. 2.2 m/s is a brisk shuffle.")
        slider("Low battery auto-Saver threshold", 5.0, 30.0, 1.0, { prefs.lowBatteryThresholdPercent.toDouble() },
            { prefs.lowBatteryThresholdPercent = it.toInt() }, "%", 15.0,
            "When the battery drops to this level during a run, the profile automatically " +
                "switches to Battery Saver and a notification tells you.")

        slider("Run/walk top speed threshold (km/h, pause above)", 15.0, 40.0, 5.0, { prefs.runSpeedPauseThresholdKmh.toDouble() },
                { prefs.runSpeedPauseThresholdKmh = it.toFloat() }, "km/h", 30.0,
                "Runs beyond this speed are auto-paused — a human cannot run faster than this.")

        section("GPS scheduling (expert — bad values kill battery or accuracy)", true)
        slider("Battery Saver: GPS min interval", 1.0, 120.0, 1.0, { prefs.saverGpsMinIntervalMs / 1000.0 },
            { prefs.saverGpsMinIntervalMs = (it * 1000).toLong() }, "s", 60.0,
            "Minimum time between GPS fixes in Battery Saver. Longer = less battery, " +
                "coarser distance between fixes.")
        slider("Battery Saver: GPS min distance", 10.0, 190.0, 5.0, { prefs.saverGpsMinDistanceMeters.toDouble() },
            { prefs.saverGpsMinDistanceMeters = it.toFloat() }, "m", 100.0,
            "The GPS only reports when you moved this far — walking pace may produce " +
                "few fixes in Saver mode.")
        slider("High Accuracy: GPS min interval", 1.0, 10.0, 1.0, { prefs.highAccuracyGpsMinIntervalMs / 1000.0 },
            { prefs.highAccuracyGpsMinIntervalMs = (it * 1000).toLong() }, "s", 5.0,
            "Minimum time between fixes in High Accuracy. Small values drain the " +
                "battery quickly — the slider is deliberately capped low.")
        slider("High Accuracy: GPS min distance", 1.0, 19.0, 1.0, { prefs.highAccuracyGpsMinDistanceMeters.toDouble() },
            { prefs.highAccuracyGpsMinDistanceMeters = it.toFloat() }, "m", 10.0,
            "Distance that must be covered before the next fix is reported in " +
                "High Accuracy mode.")

        section("Algorithm tuning (overrides profile defaults)", true)
        slider("Balanced: GPS min interval", 1.0, 60.0, 1.0, { prefs.tuningGpsMinIntervalMs / 1000.0 },
            { prefs.tuningGpsMinIntervalMs = (it * 1000).toLong() }, "s", 10.0,
            "Baseline fix interval for the Balanced profile's adaptive scheduler (running-adjusted by speed).")
        slider("Balanced: GPS max interval", 60.0, 180.0, 5.0, { prefs.tuningGpsMaxIntervalMs / 1000.0 },
            { prefs.tuningGpsMaxIntervalMs = (it * 1000).toLong() }, "s", 120.0,
            "The scheduler never waits longer than this between fixes, even when " +
                "movement is stable and confidence is high.")
        slider("Balanced: GPS min distance", 5.0, 55.0, 5.0, { prefs.tuningGpsMinDistanceMeters.toDouble() },
            { prefs.tuningGpsMinDistanceMeters = it.toFloat() }, "m", 15.0,
            "Distance that must be covered before the next fix in Balanced mode.")
        slider("GPS accuracy threshold", 5.0, 55.0, 5.0, { prefs.tuningGpsAccuracyThresholdMeters.toDouble() },
            { prefs.tuningGpsAccuracyThresholdMeters = it.toFloat() }, "m", 30.0,
            "Fixes reporting worse accuracy than this are treated as low-quality " +
                "by the adaptive scheduler.")
        switch("GPS smoothing enabled", { prefs.tuningGpsSmoothingEnabled }, { prefs.tuningGpsSmoothingEnabled = it },
            "When enabled, the final run distance is recomputed from a smoothed GPS track " +
                "(Gaussian-weighted moving average) to reduce jitter-driven overestimation. " +
                "Raw GPS data is still stored unchanged.")
        slider("GPS smoothing window", 5.0, 300.0, 5.0, { prefs.tuningGpsSmoothingWindowMs / 1000.0 },
            { prefs.tuningGpsSmoothingWindowMs = (it * 1000).toLong() }, "s", 30.0,
            "Time span over which GPS points are averaged. Larger = smoother, " +
                "less responsive to direction changes.")
        slider("GPS smoothing stddev", 1.0, 60.0, 1.0, { prefs.tuningGpsSmoothingStddevMs / 1000.0 },
            { prefs.tuningGpsSmoothingStddevMs = (it * 1000).toLong() }, "s", 10.0,
            "Stdev of the Gaussian weight kernel. Larger = smoother (more averaging).")
        actionButton("Preset: Balanced (30s window, 10s stddev)") {
            prefs.tuningGpsSmoothingWindowMs = 30_000L
            prefs.tuningGpsSmoothingStddevMs = 10_000L
            refreshSliderBindings()
        }
        actionButton("Preset: Urban canyon (60s window, 5s stddev)") {
            prefs.tuningGpsSmoothingWindowMs = 60_000L
            prefs.tuningGpsSmoothingStddevMs = 5_000L
            refreshSliderBindings()
        }
        actionButton("Preset: Responsive (10s window, 5s stddev)") {
            prefs.tuningGpsSmoothingWindowMs = 10_000L
            prefs.tuningGpsSmoothingStddevMs = 5_000L
            refreshSliderBindings()
        }
        label("GPS smoothing preview (raw vs smoothed synthetic track)")
        smoothingPreviewView = SmoothingPreviewView(this)
        content().addView(smoothingPreviewView!!, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, dp(180)
        ))
        slider("GPS speed threshold", 1.0, 30.0, 0.5, { prefs.tuningGpsSpeedThresholdMps.toDouble() },
            { prefs.tuningGpsSpeedThresholdMps = it.toFloat() }, "m/s", 7.0,
            "Outdoor runs: GPS segments with implied speed above this (about 25 km/h by default) " +
                "are rejected as position bounces unless the fix accuracy is better than 10 m. " +
                "Applies across gaps of any length.")
        slider("GPS max accepted accuracy (outdoor)", 10.0, 200.0, 5.0,
            { prefs.tuningGpsMaxAcceptedAccuracyMeters.toDouble() },
            { prefs.tuningGpsMaxAcceptedAccuracyMeters = it.toFloat() }, "m", 60.0,
            "Outdoor runs: fixes reporting worse horizontal accuracy than this are rejected " +
                "completely and never become route or distance anchors. Lower = cleaner track, " +
                "fewer accepted fixes in urban canyons.")
        slider("GPS max jump distance", 50.0, 1000.0, 50.0, { prefs.tuningGpsMaxJumpMeters.toDouble() },
            { prefs.tuningGpsMaxJumpMeters = it.toFloat() }, "m", 200.0,
            "GPS jumps longer than this within the time jump window are rejected.")
        slider("GPS stationary threshold", 0.1, 10.0, 0.1, { prefs.tuningGpsStationaryThresholdMeters.toDouble() },
            { prefs.tuningGpsStationaryThresholdMeters = it.toFloat() }, "m", 1.0,
            "Fixes showing less movement than this are ignored while the device has " +
                "been stationary.")
        slider("GPS stationary timeout", 1.0, 300.0, 1.0, { prefs.tuningGpsStationaryTimeoutMs / 1000.0 },
            { prefs.tuningGpsStationaryTimeoutMs = (it * 1000).toLong() }, "s", 10.0,
            "After this period without movement, stationary GPS noise is ignored.")
        slider("Stride length", 0.3, 1.2, 0.05, { prefs.tuningStrideLengthMeters },
            { prefs.tuningStrideLengthMeters = it }, "m", 0.75,
            "Your step length; each step-count event adds this much to the " +
                "sensor-estimated distance until the next GPS anchor verifies it.")
        slider("Sensor fusion max GPS segment ratio", 3.0, 17.0, 1.0, { prefs.tuningSensorFusionMaxGpsSegmentRatio },
            { prefs.tuningSensorFusionMaxGpsSegmentRatio = it }, "x", 10.0,
            "If a GPS segment is longer than this multiple of the sensor estimate, it " +
                "is treated as a glitch and the sensor distance is trusted instead.")
        slider("Stable-uncertainty re-evaluate", 10.0, 90.0, 5.0, { prefs.tuningStableUncertaintyReevaluateMeters },
            { prefs.tuningStableUncertaintyReevaluateMeters = it }, "m", 50.0,
            "How far you may travel before accumulated uncertainty forces a fresh " +
                "GPS anchor in stable movement.")

        section("Live pace display")
        slider("Pace smoothing window", 2.0, 18.0, 1.0, { prefs.paceSmoothingWindowMs / 1000.0 },
            { prefs.paceSmoothingWindowMs = (it * 1000).toLong() }, "s", 10.0,
            "Current pace is the average GPS speed over this window — larger = steadier " +
                "but slower to react. The window is extended automatically at slow fix rates.")
        slider("Pace: min speed (below = stationary)", 0.0, 0.6, 0.05, { prefs.paceMinSpeedMps.toDouble() },
            { prefs.paceMinSpeedMps = it.toFloat() }, "m/s", 0.3,
            "Below this smoothed speed the pace shows --:-- instead of a huge number.")
        slider("Pace: max GPS error (above = hide pace)", 5.0, 35.0, 5.0, { prefs.paceMaxAccuracyMeters.toDouble() },
            { prefs.paceMaxAccuracyMeters = it.toFloat() }, "m", 20.0,
            "When the latest fix's accuracy is worse than this, the pace display is " +
                "hidden rather than showing a garbage number.")

        section("Splits & records")
        slider("Split length", 200.0, 10_000.0, 100.0, { prefs.splitLengthMeters },
            { prefs.splitLengthMeters = it }, "m", 1000.0,
            "Length of each recorded split (every 1000 m = per kilometre). " +
                "New value applies to runs finished from now on.")
        slider("Indoor stride length", 0.1, 2.0, 0.05, { prefs.indoorStrideLengthMeters },
            { prefs.indoorStrideLengthMeters = it }, "m", 0.75,
            "Stride length used for indoor modes (treadmill, elliptical, stopwatch). " +
                "Distance is derived from step count × this length.")
        text("Personal record distances (km, comma separated)",
            { prefs.prDistanceKmList }, { prefs.prDistanceKmList = it },
            "Distances the PR engine scans for (1,3,5,10 = 1 km, 3 km, 5 km, 10 km). " +
                "Arbitrary values allowed, e.g. 1,2.5,50.")

        section("Laps & auto-lap")
        switch("Auto-lap enabled", { prefs.autoLapEnabled }, { prefs.autoLapEnabled = it },
            "When enabled, a lap is recorded automatically each time the configured auto-lap distance is crossed.")
        slider("Auto-lap distance", 100.0, 10_000.0, 100.0, { prefs.autoLapDistanceMeters },
            { prefs.autoLapDistanceMeters = it }, "m", 1000.0,
            "Distance at which an automatic lap is recorded. Default 1000 m = per kilometre.")
        switch("Milestone notifications", { prefs.milestoneNotificationsEnabled }, { prefs.milestoneNotificationsEnabled = it },
            "Notify when you complete your first run and reach lifetime distance milestones.")

        section("Grade Adjusted Pace")
        slider("GAP coefficient", 1.0, 30.0, 1.0, { prefs.gapCoefficient },
            { prefs.gapCoefficient = it }, "x", 10.0,
            "Coefficient for Grade Adjusted Pace: how much the pace is adjusted per percent of grade. 10 = standard approximation.")

        section("Fitness & Freshness")
        slider("Fitness decay (days)", 7.0, 365.0, 1.0, { prefs.fitnessDecayDays.toDouble() },
            { prefs.fitnessDecayDays = it.toInt() }, "d", 42.0,
            "Half-life for fitness accumulation (longer = slower decay). Standard ~42 days.")
        slider("Fatigue decay (days)", 1.0, 90.0, 1.0, { prefs.fatigueDecayDays.toDouble() },
            { prefs.fatigueDecayDays = it.toInt() }, "d", 7.0,
            "Half-life for fatigue accumulation (shorter = faster decay). Standard ~7 days.")
        section("Pace zone boundaries (% threshold speed)")
        slider("Zone 1 upper boundary", 50.0, 90.0, 1.0, { prefs.paceZoneBoundary1Percent.toDouble() }, { prefs.paceZoneBoundary1Percent = it.toInt() }, "%", 70.0)
        slider("Zone 2 upper boundary", 71.0, 100.0, 1.0, { prefs.paceZoneBoundary2Percent.toDouble() }, { prefs.paceZoneBoundary2Percent = it.toInt() }, "%", 85.0)
        slider("Zone 3 upper boundary", 86.0, 110.0, 1.0, { prefs.paceZoneBoundary3Percent.toDouble() }, { prefs.paceZoneBoundary3Percent = it.toInt() }, "%", 95.0)
        slider("Zone 4 upper boundary", 96.0, 125.0, 1.0, { prefs.paceZoneBoundary4Percent.toDouble() }, { prefs.paceZoneBoundary4Percent = it.toInt() }, "%", 105.0)

        section("Safety & context")
        switch("Weather during activity", { prefs.weatherEnabled }, { prefs.weatherEnabled = it },
            "When enabled, fetches current conditions at the first outdoor GPS fix and at finish via Open-Meteo. Your coordinates are sent only for these requests; indoor activities have no weather lookup.")

        section("Backup & restore")
        text(
            "Backup passphrase (required to create a backup)",
            { prefs.backupPassphrase },
            { prefs.backupPassphrase = it },
            help = "Used only to encrypt backups you create. A non-empty passphrase is required.",
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD,
        )
        lastBackupView = TextView(this).apply {
            text = "Last backup: ${formatTimestamp(prefs.lastBackupTimestampMs)}"
            textSize = 15f
            setPadding(0, dp(14), 0, dp(2))
        }
        content().addView(lastBackupView!!)
        actionButton("Create encrypted backup now") {
            val passphrase = prefs.backupPassphrase
            if (passphrase.isBlank()) {
                Toast.makeText(this@SettingsActivity, "Enter a passphrase first", Toast.LENGTH_SHORT).show()
                return@actionButton
            }
            val manager = BackupManager(this@SettingsActivity)
            try {
                val file = manager.createBackup(passphrase)
                prefs.lastBackupTimestampMs = System.currentTimeMillis()
                lastBackupView?.text = "Last backup: ${formatTimestamp(prefs.lastBackupTimestampMs)}"
                Toast.makeText(this@SettingsActivity, "Backup saved: ${file.name}", Toast.LENGTH_LONG).show()
            } catch (e: Exception) {
                Toast.makeText(this@SettingsActivity, "Backup failed: ${e.message}", Toast.LENGTH_LONG).show()
            }
        }
        section("Media")
        switch("Music controls", { prefs.mediaControlsEnabled }, { prefs.mediaControlsEnabled = it },
            "Shows play/pause/previous/next controls for the active music app on the run screen while recording. " +
                "Android requires notification access before one app may see another app's media session; " +
                "notification content is never read or stored.")
        actionButton("Open notification access settings") {
            startActivity(
                android.content.Intent(android.provider.Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)
            )
        }
        switch("Photos during run", { prefs.photosDuringRunEnabled }, { prefs.photosDuringRunEnabled = it },
            "When enabled, a camera button appears on the run screen to capture photos attached to the run.")

        section("Audio cues")
        switch("Spoken cues (local TTS)", { prefs.voiceCuesEnabled }, { prefs.voiceCuesEnabled = it },
            "Uses the device's TTS engine and short beeps for distance, lap, pause/resume and finish cues. " +
                "Choose an offline voice in Android's TTS settings to keep announcements fully offline; " +
                "no new permissions are required.")
        slider("Spoken distance interval", 0.5, 10.0, 0.5, { prefs.voiceCueDistanceKm.toDouble() },
            { prefs.voiceCueDistanceKm = it.toFloat() }, "km", 1.0,
            "How often spoken distance, elapsed time and average pace announcements play during a run.")

        section("Gear & shoes")
        text("Gear name", { prefs.gearName }, { prefs.gearName = it },
            "Name of the shoe or gear (e.g. Nike Pegasus 40, Hoka Clifton 9).")
        actionButton("Add gear") {
            val name = prefs.gearName.trim()
            if (name.isBlank()) {
                Toast.makeText(this@SettingsActivity, "Enter a gear name first", Toast.LENGTH_SHORT).show()
                return@actionButton
            }
            val retire = prefs.gearRetireDistanceMeters
            lifecycleScope.launch {
                withContext(Dispatchers.IO) {
                    db.gearDao().insert(GearEntity(name = name, retireAtMeters = retire.toDouble(), retired = false, createdAt = System.currentTimeMillis()))
                }
                prefs.gearName = ""
                rebuild()
                Toast.makeText(this@SettingsActivity, "Gear added: $name", Toast.LENGTH_SHORT).show()
            }
        }
        text(
            "Retire after (meters)",
            { prefs.gearRetireDistanceMeters.toString() },
            { prefs.gearRetireDistanceMeters = it.toInt() },
            help = "After this many meters the gear will be considered retired. Default 800000 m.",
            inputType = InputType.TYPE_CLASS_NUMBER,
            validator = { raw ->
                val value = raw.toIntOrNull()
                if (value != null && value in 50_000..3_000_000) null
                else "Enter a whole number from 50,000 to 3,000,000"
            },
        )

        section("Interval workout")
        slider("Default work interval", 15.0, 600.0, 5.0, { prefs.intervalWorkSeconds.toDouble() },
            { prefs.intervalWorkSeconds = it.toInt() }, "s", 60.0,
            "Work segment length for interval workouts started from Setup & tools; prefilled in the dialog.")
        slider("Default rest interval", 0.0, 300.0, 5.0, { prefs.intervalRestSeconds.toDouble() },
            { prefs.intervalRestSeconds = it.toInt() }, "s", 30.0,
            "Rest segment length; set to 0 for continuous work intervals.")
        slider("Default repeats", 1.0, 30.0, 1.0, { prefs.intervalRepeats.toDouble() },
            { prefs.intervalRepeats = it.toInt() }, "reps", 8.0,
            "How many work/rest repetitions the interval workout contains.")

        section("Run feel")
                switch("Ask how you felt after run", { prefs.askRunFeelEnabled }, { prefs.askRunFeelEnabled = it },
                    "When enabled, prompts for a 1-5 feel rating after finishing a run.")

                section("Target & goals defaults")
                choice("Default target kind", listOf("DISTANCE", "PACE", "DURATION", "RACE"),
                    { prefs.defaultTargetKind }, { prefs.defaultTargetKind = it },
                    "Kind of target to auto-create when starting a new target from the FAB.")
                slider("Default target value", 100.0, 50_000.0, 100.0, { prefs.defaultTargetValue },
                    { prefs.defaultTargetValue = it }, "", 5000.0,
                    "Default value when auto-creating a new target (e.g. distance in metres or duration in seconds).")
                choice("Default goal kind", listOf("DISTANCE", "TIME", "PACE", "RACE"),
                    { prefs.defaultGoalKind }, { prefs.defaultGoalKind = it },
                    "Kind of goal to track in recurring periods.")
                slider("Default goal value", 100.0, 50_000.0, 100.0, { prefs.defaultGoalValue },
                    { prefs.defaultGoalValue = it }, "", 5000.0,
                    "Default target value for auto-tracked recurring goals.")

                section("Import & charts")
        slider("GPX import max size", 1.0, 20.0, 1.0, { prefs.importMaxMb.toDouble() },
            { prefs.importMaxMb = it.toInt() }, "MB", 10.0,
            "Files larger than this are refused when importing GPX — a guard " +
                "against accidentally importing something absurd.")
        switch("Smooth imported GPX tracks", { prefs.importSmoothingEnabled },
            { prefs.importSmoothingEnabled = it },
            "When enabled, the distance of an imported GPX track is recomputed from a " +
                "Gaussian-smoothed track (uses the GPS smoothing window/stddev above). " +
                "The raw GPS points are still stored unchanged.")
        slider("Rolling-distance window", 7.0, 53.0, 1.0, { prefs.rollingWindowDays.toDouble() },
            { prefs.rollingWindowDays = it.toInt() }, "d", 30.0,
            "Length of the rolling distance window in the statistics chart.")
        slider("Weekly trend chart weeks", 2.0, 14.0, 1.0, { prefs.chartWeeks.toDouble() },
            { prefs.chartWeeks = it.toInt() }, "wk", 8.0,
            "How many weekly bars the distance and pace trend charts show.")

        section("Diagnostics & reliability", true)
        switch("Battery benchmarking", { prefs.batteryBenchmarkEnabled },
            { prefs.batteryBenchmarkEnabled = it },
            "Records battery start/end/used per run in the diagnostics table and CSV " +
                "export. Turn on to measure drain across tracking profiles.")
        slider("Degraded-GPS notification threshold", 5.0, 45.0, 5.0, { prefs.degradedGpsThresholdMeters.toDouble() },
            { prefs.degradedGpsThresholdMeters = it.toFloat() }, "m", 25.0,
            "When a fix's error exceeds this, the foreground notification says " +
                "'poor GPS, sensor-assisted'.")
        slider("Rating: excellent", 1.0, 9.0, 1.0, { prefs.ratingExcellentMeters.toDouble() },
            { prefs.ratingExcellentMeters = it.toFloat() }, "m", 5.0,
            "Worst GPS error at or below this earns a 5/5 accuracy rating. " +
                "The bands below define 4/3/2/1.")
        slider("Rating: good", 2.0, 18.0, 2.0, { prefs.ratingGoodMeters.toDouble() },
            { prefs.ratingGoodMeters = it.toFloat() }, "m", 10.0,
            "4/5 rating band boundary.")
        slider("Rating: fair", 4.0, 36.0, 2.0, { prefs.ratingFairMeters.toDouble() },
            { prefs.ratingFairMeters = it.toFloat() }, "m", 20.0,
            "3/5 rating band boundary.")
        slider("Rating: poor", 10.0, 90.0, 5.0, { prefs.ratingPoorMeters.toDouble() },
            { prefs.ratingPoorMeters = it.toFloat() }, "m", 50.0,
            "2/5 band boundary; anything worse gets 1/5.")
        slider("Crash-recovery persist interval", 1.0, 10.0, 1.0, { prefs.statePersistIntervalMs / 1000.0 },
            { prefs.statePersistIntervalMs = (it * 1000).toLong() }, "s", 5.0,
            "How often live tracking state and queued GPS fixes are written. " +
                "Smaller = less data lost in a crash, slightly more battery.")

        section("Routes & off-route alerts")
        slider("Off-route alert distance", 10.0, 200.0, 10.0, { prefs.offRouteThresholdMeters.toDouble() },
            { prefs.offRouteThresholdMeters = it.toFloat() }, "m", 50.0,
            "While following a saved route, a notification is posted when you move farther " +
                "than this from the route line. The alert resets once you are back on course.")
        slider("Route match tolerance", 10.0, 200.0, 5.0, { prefs.routeMatchToleranceMeters.toDouble() },
            { prefs.routeMatchToleranceMeters = it.toFloat() }, "m", 75.0,
            "Prior runs are treated as the same route when their evenly sampled GPS points " +
                "stay within this average distance. Raise it for noisy GPS or slightly varied paths.")

        section("Route map colouring", true)
        slider("Reliable segment max error", 2.0, 18.0, 1.0, { prefs.mapReliableMeters.toDouble() },
            { prefs.mapReliableMeters = it.toFloat() }, "m", 10.0,
            "Route segments drawn green when their fix error is at most this.")
        slider("Assisted segment max error", 5.0, 45.0, 5.0, { prefs.mapAssistedMeters.toDouble() },
            { prefs.mapAssistedMeters = it.toFloat() }, "m", 25.0,
            "Amber band boundary; worse errors draw red.")

        section("Suggested routes & heatmap")
        slider("Suggestion history window", 7.0, 365.0, 1.0, { prefs.routeSuggestionRecentDays.toDouble() },
            { prefs.routeSuggestionRecentDays = it.toInt() }, "days", 90.0,
            "Only runs within this many days are considered when proposing repeated routes.")
        slider("Start cluster radius", 50.0, 1_000.0, 50.0, { prefs.routeSuggestionClusterRadiusMeters.toDouble() },
            { prefs.routeSuggestionClusterRadiusMeters = it.toFloat() }, "m", 300.0,
            "Runs that started within this distance of each other are grouped into one suggestion. " +
                "Increase it if your GPS start point wanders.")
        slider("Heatmap cell size", 25.0, 500.0, 25.0, { prefs.heatmapCellSizeMeters.toDouble() },
            { prefs.heatmapCellSizeMeters = it.toFloat() }, "m", 100.0,
            "GPS samples are grouped into square cells of this size before drawing the heatmap. " +
                "Smaller cells show more detail but create more overlay data.")

        section("About")
        label("Personal Running Tracker v${BuildConfig.VERSION_NAME}\nOffline-first, sensor-assisted GPS tracking.\nRun data is stored on this device. Optional weather, backup, export, and map downloads have separate disclosures.")
        actionButton("Reset all settings to defaults") {
            androidx.appcompat.app.AlertDialog.Builder(this@SettingsActivity)
                .setTitle("Reset settings?")
                .setMessage("Every preference in this screen returns to its clamped default. Runs, routes, goals and photos are not deleted.")
                .setPositiveButton("Reset") { _, _ ->
                    prefs.resetAll()
                    rebuild()
                    Toast.makeText(this@SettingsActivity, "Settings reset to defaults", Toast.LENGTH_SHORT).show()
                }
                .setNegativeButton("Cancel", null)
                .show()
        }
    }

    private fun rebuild() {
        container.removeAllViews()
        sections.clear()
        currentSectionContent = null
        expandedSections.clear()
        sliderBindings.clear()
        lastBackupView = null
        smoothingPreviewView = null
        buildAll()
        filterSections(searchQuery)
        scrollView.scrollTo(0, 0)
    }

    // ---- builder helpers ----

        /** Creates a collapsible section card with header + content area. */
        private fun section(title: String, expert: Boolean = false) {
            val section = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(0, dp(16), 0, 0)
                visibility = if (expert && !prefs.showExpertSettings) View.GONE else View.VISIBLE
            }

            val header = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                setPadding(0, dp(14), 0, dp(14))
                minimumHeight = dp(48)
                gravity = android.view.Gravity.CENTER_VERTICAL
            }

            val titleView = TextView(this).apply {
                text = title
                textSize = 16f
                setTypeface(typeface, android.graphics.Typeface.BOLD)
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }

            val chevron = TextView(this).apply {
                text = "▶"
                textSize = 16f
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT)
            }

            header.addView(titleView)
            header.addView(chevron)
            header.isFocusable = true
            header.isClickable = true

            val content = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                visibility = View.GONE
            }

            section.addView(header)
            section.addView(content)
            container.addView(section)
            val model = SettingsSection(title, section, content, chevron, expert)
            sections += model
            currentSectionContent = content
            header.contentDescription = "$title settings section, collapsed"

            header.setOnClickListener {
                val expanded = content.visibility == View.VISIBLE
                if (expanded) expandedSections.remove(model) else expandedSections.add(model)
                content.visibility = if (expanded) View.GONE else View.VISIBLE
                chevron.text = if (expanded) "▶" else "▼"
                header.contentDescription = "$title settings section, ${if (expanded) "collapsed" else "expanded"}"
            }
        }

    /** The container that receives controls: the current section's content area. */
    private fun content(): LinearLayout =
        currentSectionContent ?: throw IllegalStateException("section() must be called before adding controls")

    private fun label(text: String) {
        content().addView(TextView(this).apply {
            this.text = text
            textSize = 14f
            setPadding(0, dp(10), 0, 0)
        })
    }

    /** Label row with an ⓘ info icon; tapping it explains the setting. */
    private fun labelView(text: String, help: String?) = TextView(this).apply {
        this.text = if (help != null) "$text   ⓘ" else text
        textSize = 15f
        setPadding(0, dp(14), 0, dp(2))
        contentDescription = text
        if (help != null) {
            minimumHeight = dp(48)
            isFocusable = true
            contentDescription = "$text. Tap for help: $help"
            setOnClickListener {
                androidx.appcompat.app.AlertDialog.Builder(this@SettingsActivity)
                    .setTitle(text)
                    .setMessage(help)
                    .setPositiveButton("OK", null)
                    .show()
            }
        }
    }

    private fun choice(labelText: String, options: List<String>, get: () -> String, set: (String) -> Unit, help: String? = null) {
        content().addView(labelView(labelText, help))
        content().addView(Spinner(this).apply {
            contentDescription = labelText
            minimumHeight = dp(48)
            adapter = ArrayAdapter(this@SettingsActivity,
                android.R.layout.simple_spinner_dropdown_item, options.map(::displayOption))
            setSelection(options.indexOf(get()).coerceAtLeast(0))
            onItemSelectedListener = object : android.widget.AdapterView.OnItemSelectedListener {
                override fun onItemSelected(p: android.widget.AdapterView<*>?, v: android.view.View?, pos: Int, id: Long) {
                    set(options[pos])
                }
                override fun onNothingSelected(p: android.widget.AdapterView<*>?) {}
            }
        })
    }

    private fun switch(labelText: String, get: () -> Boolean, set: (Boolean) -> Unit, help: String? = null) {
        content().addView(labelView(labelText, help))
        content().addView(SwitchMaterial(this).apply {
            contentDescription = labelText
            minimumHeight = dp(48)
            isChecked = get()
            setOnCheckedChangeListener { _, checked -> set(checked) }
        })
    }

    private fun actionButton(labelText: String, onClick: () -> Unit) {
        content().addView(com.google.android.material.button.MaterialButton(this).apply {
            text = labelText
            contentDescription = labelText
            minimumHeight = dp(48)
            setOnClickListener { onClick() }
        })
    }

    private fun seek(labelText: String, min: Int, max: Int, get: () -> Int, set: (Int) -> Unit, help: String? = null) {
        content().addView(labelView(labelText, help))
        val valueView = TextView(this).apply {
            textSize = 15f
            setPadding(0, dp(14), 0, dp(2))
        }
        content().addView(valueView)
        content().addView(SeekBar(this).apply {
            contentDescription = labelText
            minimumHeight = dp(48)
            this.max = (max - min).coerceAtLeast(0)

            fun showValue(value: Int) {
                val normalized = value.coerceIn(min, max)
                valueView.text = normalized.toString()
                contentDescription = "$labelText, $normalized"
            }

            val initial = get().coerceIn(min, max)
            progress = initial - min
            showValue(initial)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(bar: SeekBar?, value: Int, fromUser: Boolean) {
                    if (fromUser) {
                        set((value + min).coerceIn(min, max))
                        showValue(get().coerceIn(min, max))
                    }
                }
                override fun onStartTrackingTouch(bar: SeekBar?) {}
                override fun onStopTrackingTouch(bar: SeekBar?) {}
            })
        })
    }

    private fun slider(
        labelText: String,
        minVal: Double,
        maxVal: Double,
        stepVal: Double,
        get: () -> Double,
        set: (Double) -> Unit,
        unit: String,
        defaultValue: Double,
        help: String? = null,
    ) {
        val valueView = TextView(this).apply {
            textSize = 15f
            setPadding(0, dp(14), 0, dp(2))
        }
        val hintView = TextView(this).apply {
            text = Units.formatLocale("range %s–%s %s · default %s %s",
                fmtNum(minVal), fmtNum(maxVal), unit, fmtNum(defaultValue), unit)
            textSize = 12f
            setTextColor(resources.getColor(R.color.rt_on_surface_variant, theme))
        }
        val bar = SeekBar(this).apply {
            contentDescription = labelText
            minimumHeight = dp(48)
            val safeStep = stepVal.coerceAtLeast(0.000001)
            val steps = (((maxVal - minVal) / safeStep).roundToInt()).coerceAtLeast(1)
            max = steps

            fun progressFor(value: Double): Int =
                (((value - minVal) / safeStep).roundToInt()).coerceIn(0, steps)

            fun valueAt(progress: Int): Double = snapToStep(minVal + progress * safeStep, safeStep)

            fun showValue(value: Double) {
                val normalized = value.coerceIn(minVal, maxVal)
                valueView.text = formatValue(normalized, safeStep) + if (unit.isBlank()) "" else " $unit"
                contentDescription = "$labelText, ${valueView.text}"
            }

            val initialProgress = progressFor(get())
            progress = initialProgress
            showValue(valueAt(initialProgress))
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(b: SeekBar?, p: Int, fromUser: Boolean) {
                    if (fromUser) {
                        set(valueAt(p))
                        val normalizedProgress = progressFor(get())
                        b?.let { bar ->
                            if (bar.progress != normalizedProgress) bar.progress = normalizedProgress
                        }
                        showValue(valueAt(normalizedProgress))
                    }
                }
                override fun onStartTrackingTouch(b: SeekBar?) {}
                override fun onStopTrackingTouch(b: SeekBar?) {
                    refreshSliderBindings()
                }
            })
        }
        sliderBindings += SliderBinding(
            bar = bar,
            valueView = valueView,
            labelText = labelText,
            minValue = minVal,
            maxValue = maxVal,
            step = stepVal.coerceAtLeast(0.000001),
            unit = unit,
            get = get,
        )
        content().addView(labelView(labelText, help))
        content().addView(valueView)
        content().addView(bar)
        content().addView(hintView)
    }

    private fun refreshSliderBindings() {
        sliderBindings.forEach { binding ->
            val progress = (((binding.get() - binding.minValue) / binding.step).roundToInt())
                .coerceIn(0, binding.bar.max)
            binding.bar.progress = progress
            val value = snapToStep(binding.minValue + progress * binding.step, binding.step)
                .coerceIn(binding.minValue, binding.maxValue)
            binding.valueView.text = formatValue(value, binding.step) +
                if (binding.unit.isBlank()) "" else " ${binding.unit}"
            binding.bar.contentDescription = "${binding.labelText}, ${binding.valueView.text}"
        }
        // Redraw the smoothing preview with the freshly committed window/stddev values.
        smoothingPreviewView?.invalidate()
    }

    private fun text(
        labelText: String,
        get: () -> String,
        set: (String) -> Unit,
        help: String? = null,
        inputType: Int = InputType.TYPE_CLASS_TEXT,
        validator: ((String) -> String?)? = null,
    ) {
        content().addView(labelView(labelText, help))
        content().addView(EditText(this).apply {
            contentDescription = labelText
            setSingleLine(true)
            this.inputType = inputType
            setText(get())
            setOnFocusChangeListener { _, hasFocus ->
                if (hasFocus) {
                    error = null
                } else {
                    val raw = text.toString()
                    val validationError = validator?.invoke(raw)
                    error = validationError
                    if (validationError == null) {
                        set(raw)
                        setText(get())
                    }
                }
            }
        })
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).roundToInt()

    private fun displayOption(value: String): String = when (value) {
        "KILOMETERS" -> "Kilometers"
        "MILES" -> "Miles"
        "MIN_PER_KM" -> "min/km"
        "MIN_PER_MILE" -> "min/mi"
        "PACE" -> "Pace"
        "SPEED" -> "Speed"
        "DISTANCE" -> "Distance"
        "TIME" -> "Time"
        "DURATION" -> "Duration"
        "RACE" -> "Race"
        else -> if (value == value.uppercase()) {
            value.lowercase().replace('_', ' ').replaceFirstChar { it.uppercase() }
        } else value
    }

    private fun stepDecimals(step: Double): Int =
        java.math.BigDecimal.valueOf(step).stripTrailingZeros().scale().coerceIn(0, 6)

    private fun snapToStep(value: Double, step: Double): Double =
        java.math.BigDecimal.valueOf(value)
            .setScale(stepDecimals(step), java.math.RoundingMode.HALF_UP)
            .toDouble()

    internal fun formatValue(value: Double, step: Double): String {
        val decimals = stepDecimals(step)
        val formatted = Units.formatLocale("%.${decimals}f", value)
        return if (decimals == 0) formatted else formatted.trimEnd('0').trimEnd('.')
    }

    /** Render a number without needless decimals (5.0 -> "5", 0.3 -> "0.3"). */
    internal fun fmtNum(n: Double): String =
        if (n == n.toLong().toDouble()) Units.formatLocale("%.0f", n)
        else Units.formatLocale("%.1f", n)

    private fun formatTimestamp(ms: Long): String =
        if (ms == 0L) "never"
        else java.text.SimpleDateFormat("yyyy-MM-dd HH:mm", java.util.Locale.getDefault()).format(java.util.Date(ms))

    /**
     * Draws a synthetic noisy GPS track (raw) and its Gaussian-smoothed version using the
     * current GPS smoothing prefs. Raw is drawn thin in gray; smoothed is thick in accent.
     */
    private inner class SmoothingPreviewView(context: android.content.Context) : android.view.View(context) {
        private val rawPaint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            color = resources.getColor(R.color.rt_on_surface_variant, theme)
            style = android.graphics.Paint.Style.STROKE
            strokeWidth = dp(2).toFloat()
        }
        private val smoothPaint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            color = resources.getColor(R.color.rt_primary, theme)
            style = android.graphics.Paint.Style.STROKE
            strokeWidth = dp(4).toFloat()
        }
        private val raw: List<GpsEntity> = buildSyntheticTrack()

        private fun buildSyntheticTrack(): List<GpsEntity> {
            val rnd = java.util.Random(1234)
            return (0 until 40).map { i ->
                val t = i * 1000L
                val lat = 52.520000 + i * 0.0000125 + (rnd.nextDouble() - 0.5) * 0.00004
                val lng = 13.405000 + i * 0.0000125 + (rnd.nextDouble() - 0.5) * 0.00004
                GpsEntity(
                    runId = 0L,
                    timestamp = t,
                    latitude = lat,
                    longitude = lng,
                    altitudeMeters = 0.0,
                    horizontalAccuracyMeters = 10f,
                    verticalAccuracyMeters = 10f,
                    speedMetersPerSecond = 0f,
                    bearingDegrees = 0f,
                    provider = "synthetic",
                    measurementQuality = 1,
                )
            }
        }

        override fun onDraw(canvas: android.graphics.Canvas) {
            super.onDraw(canvas)
            val canvasWidth = width
            val canvasHeight = height
            val padding = dp(12).toFloat()

            val smoothed = if (raw.size >= 2) {
                GpxSmoother.smooth(
                    raw,
                    prefs.tuningGpsSmoothingWindowMs,
                    prefs.tuningGpsSmoothingStddevMs,
                )
            } else raw

            val minLat = raw.minOf { it.latitude }
            val maxLat = raw.maxOf { it.latitude }
            val minLng = raw.minOf { it.longitude }
            val maxLng = raw.maxOf { it.longitude }

            val scaleX = (canvasWidth - 2 * padding) / (maxLng - minLng)
            val scaleY = (canvasHeight - 2 * padding) / (maxLat - minLat)
            val scale = minOf(scaleX, scaleY)

            val drawWidth = (maxLng - minLng) * scale
            val drawHeight = (maxLat - minLat) * scale
            val originX = padding + (canvasWidth - 2 * padding - drawWidth) / 2
            val originY = padding + (canvasHeight - 2 * padding - drawHeight) / 2

            rawPaint.color = resources.getColor(R.color.rt_on_surface_variant, theme)
            smoothPaint.color = resources.getColor(R.color.rt_primary, theme)

            fun trackPath(points: List<GpsEntity>): android.graphics.Path {
                val path = android.graphics.Path()
                val first = points[0]
                path.moveTo(
                    (originX + (first.longitude - minLng) * scale).toFloat(),
                    (originY + drawHeight - (first.latitude - minLat) * scale).toFloat(),
                )
                for (p in points.drop(1)) {
                    path.lineTo(
                        (originX + (p.longitude - minLng) * scale).toFloat(),
                        (originY + drawHeight - (p.latitude - minLat) * scale).toFloat(),
                    )
                }
                return path
            }

            canvas.drawPath(trackPath(raw), rawPaint)
            canvas.drawPath(trackPath(smoothed), smoothPaint)

            // Legend: raw = gray, smoothed = accent.
            val legendPaint = android.graphics.Paint().apply {
                color = resources.getColor(R.color.rt_on_surface_variant, theme)
                textSize = dp(12).toFloat()
            }
            canvas.drawText("raw", padding + 2, canvasHeight - padding - 2, legendPaint)
            val legendPaintAccent = android.graphics.Paint().apply {
                color = resources.getColor(R.color.rt_primary, theme)
                textSize = dp(12).toFloat()
            }
            canvas.drawText("smoothed", padding + 2, canvasHeight - padding - 10, legendPaintAccent)
        }
    }
}
