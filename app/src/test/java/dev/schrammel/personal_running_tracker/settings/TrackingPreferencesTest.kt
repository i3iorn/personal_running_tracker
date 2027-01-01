package dev.schrammel.personal_running_tracker.settings

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Validates the clamp/validation choke point in TrackingPreferences (security pass). */
@RunWith(RobolectricTestRunner::class)
class TrackingPreferencesTest {

    private lateinit var prefs: TrackingPreferences

    @Before
    fun setUp() {
        prefs = TrackingPreferences(ApplicationProvider.getApplicationContext<Application>())
    }

    @Test
    fun `defaults are the documented values`() {
        assertEquals("Balanced", prefs.trackingProfile)
        assertEquals(60_000L, prefs.saverGpsMinIntervalMs)
        assertEquals(10_000L, prefs.paceSmoothingWindowMs)
        assertEquals(1000f, prefs.splitLengthMeters.toFloat(), 0.01f)
    }

    @Test
    fun `gps intervals are clamped to a safe range`() {
        prefs.saverGpsMinIntervalMs = 1L          // below floor
        assertEquals(1_000L, prefs.saverGpsMinIntervalMs)
        prefs.saverGpsMinIntervalMs = 999_999L    // above ceiling
        assertEquals(600_000L, prefs.saverGpsMinIntervalMs)
        prefs.highAccuracyGpsMinIntervalMs = 0L
        assertEquals(1_000L, prefs.highAccuracyGpsMinIntervalMs)
    }

    @Test
    fun `distances are clamped to positive values`() {
        prefs.saverGpsMinDistanceMeters = 0f
        assertEquals(1f, prefs.saverGpsMinDistanceMeters, 0.01f)
        prefs.splitLengthMeters = 1.0             // absurdly short split
        assertEquals(100.0, prefs.splitLengthMeters, 0.01)
        prefs.paceMaxAccuracyMeters = 99_999f
        assertEquals(1_000f, prefs.paceMaxAccuracyMeters, 0.01f)
    }

    @Test
    fun `default activity type is canonical uppercase`() {
        val context = ApplicationProvider.getApplicationContext<Application>()
        val raw = context.getSharedPreferences("personal_running_tracker_prefs", android.content.Context.MODE_PRIVATE)
        raw.edit().remove("default_activity_type").commit()
        assertEquals("OUTDOOR_RUN", prefs.defaultActivityType)

        raw.edit().putString("default_activity_type", "treadmill").commit()
        assertEquals("TREADMILL", prefs.defaultActivityType)
    }

    @Test
    fun `profile values normalize to canonical casing`() {
        prefs.trackingProfile = "SAVER"
        assertEquals("Saver", prefs.trackingProfile)
        prefs.trackingProfile = "high accuracy"
        assertEquals("High Accuracy", prefs.trackingProfile)
        prefs.trackingProfile = "garbage"
        assertEquals("Balanced", prefs.trackingProfile)
    }

    @Test
    fun `pr distance list rejects invalid entries and falls back`() {
        prefs.prDistanceKmList = "abc,-2,0,999,5"
        val parsed = prefs.prDistanceKmList.split(",").map { it.toDouble() }
        assertEquals(listOf(5.0), parsed)
        prefs.prDistanceKmList = "junk"
        assertEquals("1,3,5,10", prefs.prDistanceKmList)
    }

    @Test
    fun `rating bands stay positive`() {
        prefs.ratingExcellentMeters = -5f
        assertEquals(1f, prefs.ratingExcellentMeters, 0.01f)
        prefs.mapAssistedMeters = -1f
        assertEquals(1f, prefs.mapAssistedMeters, 0.01f)
    }

    @Test
    fun `auto pause sensitivity is clamped to its slider range`() {
        prefs.autoPauseSensitivity = -1
        assertEquals(0, prefs.autoPauseSensitivity)
        prefs.autoPauseSensitivity = 99
        assertEquals(10, prefs.autoPauseSensitivity)
    }

    @Test
    fun `boolean toggles round trip`() {
        prefs.batteryBenchmarkEnabled = true
        assertTrue(prefs.batteryBenchmarkEnabled)
        prefs.autoPauseEnabled = false
        assertEquals(false, prefs.autoPauseEnabled)
    }

    @Test
    fun `milestone notifications default on and round trip`() {
        assertTrue(prefs.milestoneNotificationsEnabled)
        prefs.milestoneNotificationsEnabled = false
        assertEquals(false, prefs.milestoneNotificationsEnabled)
        prefs.milestoneNotificationsEnabled = true
        assertTrue(prefs.milestoneNotificationsEnabled)
    }

    @Test
    fun `unit preferences use enums and reject invalid stored values`() {
        val context = ApplicationProvider.getApplicationContext<Application>()
        val raw = context.getSharedPreferences("personal_running_tracker_prefs", android.content.Context.MODE_PRIVATE)
        raw.edit().putString("distance_unit", "yards").putString("pace_unit", "unknown")
            .putString("speed_display_mode", "teleport").commit()

        assertEquals(DistanceUnit.KILOMETERS, prefs.distanceUnit)
        assertEquals(PaceUnit.MIN_PER_KM, prefs.paceUnit)
        assertEquals(SpeedDisplayMode.PACE, prefs.speedDisplayMode)

        prefs.distanceUnit = DistanceUnit.MILES
        prefs.paceUnit = PaceUnit.MIN_PER_MILE
        prefs.speedDisplayMode = SpeedDisplayMode.SPEED
        assertEquals("MILES", raw.getString("distance_unit", null))
        assertEquals("MIN_PER_MILE", raw.getString("pace_unit", null))
        assertEquals("SPEED", raw.getString("speed_display_mode", null))
    }

    @Test
    fun testRunSpeedPauseThresholdKmhClampsToRange() {
        assertEquals(30f, prefs.runSpeedPauseThresholdKmh, 0.01f)
        prefs.runSpeedPauseThresholdKmh = 10f   // below floor
        assertEquals(15f, prefs.runSpeedPauseThresholdKmh, 0.01f)
        prefs.runSpeedPauseThresholdKmh = 100f  // above ceiling
        assertEquals(40f, prefs.runSpeedPauseThresholdKmh, 0.01f)
    }

    @Test
    fun `auto lap enabled default false and round trip`() {
        assertFalse(prefs.autoLapEnabled)
        prefs.autoLapEnabled = true
        assertTrue(prefs.autoLapEnabled)
        prefs.autoLapEnabled = false
        assertFalse(prefs.autoLapEnabled)
    }

    @Test
    fun `auto lap distance meters clamped to range`() {
        assertEquals(1000.0, prefs.autoLapDistanceMeters, 0.01)
        prefs.autoLapDistanceMeters = 50.0    // below floor
        assertEquals(100.0, prefs.autoLapDistanceMeters, 0.01)
        prefs.autoLapDistanceMeters = 20_000.0 // above ceiling
        assertEquals(10_000.0, prefs.autoLapDistanceMeters, 0.01)
    }

    @Test
    fun `weather enabled default false and round trip`() {
        assertFalse(prefs.weatherEnabled)
        prefs.weatherEnabled = true
        assertTrue(prefs.weatherEnabled)
    }

    @Test
    fun `photos during run default false and round trip`() {
        assertFalse(prefs.photosDuringRunEnabled)
        prefs.photosDuringRunEnabled = true
        assertTrue(prefs.photosDuringRunEnabled)
    }

    @Test
    fun `ask run feel default true and round trip`() {
        assertTrue(prefs.askRunFeelEnabled)
        prefs.askRunFeelEnabled = false
        assertFalse(prefs.askRunFeelEnabled)
    }

    @Test
    fun `gap coefficient clamped to range`() {
        assertEquals(10.0, prefs.gapCoefficient, 0.01)
        prefs.gapCoefficient = 0.5    // below floor
        assertEquals(1.0, prefs.gapCoefficient, 0.01)
        prefs.gapCoefficient = 50.0   // above ceiling
        assertEquals(30.0, prefs.gapCoefficient, 0.01)
    }

    @Test
    fun `fitness decay days clamped to range`() {
        assertEquals(42, prefs.fitnessDecayDays)
        prefs.fitnessDecayDays = 1      // below floor
        assertEquals(7, prefs.fitnessDecayDays)
        prefs.fitnessDecayDays = 500    // above ceiling
        assertEquals(365, prefs.fitnessDecayDays)
    }

    @Test
    fun `fatigue decay days clamped to range`() {
        assertEquals(7, prefs.fatigueDecayDays)
        prefs.fatigueDecayDays = 0      // below floor
        assertEquals(1, prefs.fatigueDecayDays)
        prefs.fatigueDecayDays = 100    // above ceiling
        assertEquals(90, prefs.fatigueDecayDays)
    }

    @Test
    fun `indoor stride length meters clamped to range`() {
        assertEquals(0.75, prefs.indoorStrideLengthMeters, 0.01)
        prefs.indoorStrideLengthMeters = 0.05    // below floor
        assertEquals(0.1, prefs.indoorStrideLengthMeters, 0.01)
        prefs.indoorStrideLengthMeters = 5.0     // above ceiling
        assertEquals(2.0, prefs.indoorStrideLengthMeters, 0.01)
    }

    @Test
    fun `off route threshold clamped to range`() {
        assertEquals(50f, prefs.offRouteThresholdMeters, 0.01f)
        prefs.offRouteThresholdMeters = 1f       // below floor
        assertEquals(10f, prefs.offRouteThresholdMeters, 0.01f)
        prefs.offRouteThresholdMeters = 500f     // above ceiling
        assertEquals(200f, prefs.offRouteThresholdMeters, 0.01f)
    }

    @Test
    fun `route match tolerance clamped to range`() {
        assertEquals(75f, prefs.routeMatchToleranceMeters, 0.01f)
        prefs.routeMatchToleranceMeters = 1f
        assertEquals(10f, prefs.routeMatchToleranceMeters, 0.01f)
        prefs.routeMatchToleranceMeters = 500f
        assertEquals(200f, prefs.routeMatchToleranceMeters, 0.01f)
    }

    @Test
    fun `active route id defaults to zero and rejects negatives`() {
        assertEquals(0L, prefs.activeRouteId)
        prefs.activeRouteId = 42L
        assertEquals(42L, prefs.activeRouteId)
        prefs.activeRouteId = -3L
        assertEquals(0L, prefs.activeRouteId)
    }

    @Test
    fun `route suggestion recent days clamped to range`() {
        assertEquals(90, prefs.routeSuggestionRecentDays)
        prefs.routeSuggestionRecentDays = 1
        assertEquals(7, prefs.routeSuggestionRecentDays)
        prefs.routeSuggestionRecentDays = 999
        assertEquals(365, prefs.routeSuggestionRecentDays)
    }

    @Test
    fun `route suggestion cluster radius clamped to range`() {
        assertEquals(300f, prefs.routeSuggestionClusterRadiusMeters, 0.01f)
        prefs.routeSuggestionClusterRadiusMeters = 1f
        assertEquals(50f, prefs.routeSuggestionClusterRadiusMeters, 0.01f)
        prefs.routeSuggestionClusterRadiusMeters = 5_000f
        assertEquals(1_000f, prefs.routeSuggestionClusterRadiusMeters, 0.01f)
    }

    @Test
    fun `heatmap cell size clamped to range`() {
        assertEquals(100f, prefs.heatmapCellSizeMeters, 0.01f)
        prefs.heatmapCellSizeMeters = 1f
        assertEquals(25f, prefs.heatmapCellSizeMeters, 0.01f)
        prefs.heatmapCellSizeMeters = 1_000f
        assertEquals(500f, prefs.heatmapCellSizeMeters, 0.01f)
    }

    @Test
    fun `music controls default off and round trip`() {
        assertEquals(false, prefs.mediaControlsEnabled)
        prefs.mediaControlsEnabled = true
        assertTrue(prefs.mediaControlsEnabled)
        prefs.mediaControlsEnabled = false
        assertEquals(false, prefs.mediaControlsEnabled)
    }

    @Test
    fun `backup passphrase defaults empty and round trips`() {
        assertEquals("", prefs.backupPassphrase)
        prefs.backupPassphrase = "secret123"
        assertEquals("secret123", prefs.backupPassphrase)
        prefs.backupPassphrase = ""
        assertEquals("", prefs.backupPassphrase)
    }

    @Test
    fun `last backup timestamp defaults zero and round trips`() {
        assertEquals(0L, prefs.lastBackupTimestampMs)
        prefs.lastBackupTimestampMs = 12345L
        assertEquals(12345L, prefs.lastBackupTimestampMs)
    }

    @Test
    fun `voice cues default off and interval clamps`() {
        assertEquals(false, prefs.voiceCuesEnabled)
        prefs.voiceCuesEnabled = true
        assertTrue(prefs.voiceCuesEnabled)
        prefs.voiceCuesEnabled = false

        assertEquals(1.0f, prefs.voiceCueDistanceKm, 0.01f)
        prefs.voiceCueDistanceKm = 0.1f
        assertEquals(0.5f, prefs.voiceCueDistanceKm, 0.01f)
        prefs.voiceCueDistanceKm = 20f
        assertEquals(10.0f, prefs.voiceCueDistanceKm, 0.01f)
        prefs.voiceCueDistanceKm = 2.5f
        assertEquals(2.5f, prefs.voiceCueDistanceKm, 0.01f)
    }

    @Test
    fun `expert settings default hidden and round trip`() {
        assertEquals(false, prefs.showExpertSettings)
        prefs.showExpertSettings = true
        assertTrue(prefs.showExpertSettings)
    }

    @Test
    fun `resetAll restores defaults`() {
        prefs.distanceUnit = DistanceUnit.MILES
        prefs.voiceCuesEnabled = true
        prefs.autoPauseEnabled = false
        prefs.resetAll()
        assertEquals(DistanceUnit.KILOMETERS, prefs.distanceUnit)
        assertEquals(false, prefs.voiceCuesEnabled)
        assertTrue(prefs.autoPauseEnabled)
        assertEquals("Balanced", prefs.trackingProfile)
    }

    @Test
    fun `interval workout prefs clamp`() {
        assertEquals(60, prefs.intervalWorkSeconds)
        assertEquals(30, prefs.intervalRestSeconds)
        assertEquals(8, prefs.intervalRepeats)
        prefs.intervalWorkSeconds = 5
        assertEquals(15, prefs.intervalWorkSeconds)
        prefs.intervalRestSeconds = 999
        assertEquals(300, prefs.intervalRestSeconds)
        prefs.intervalRepeats = 99
        assertEquals(30, prefs.intervalRepeats)
    }

    @Test
    fun `rating bands remain ordered when edited out of order`() {
        prefs.resetAll()
        prefs.ratingExcellentMeters = 8f
        prefs.ratingGoodMeters = 2f
        assertTrue(prefs.ratingExcellentMeters <= prefs.ratingGoodMeters)
        assertTrue(prefs.ratingGoodMeters <= prefs.ratingFairMeters)
        assertTrue(prefs.ratingFairMeters <= prefs.ratingPoorMeters)
    }

    @Test
    fun `pace zone boundaries remain ordered`() {
        prefs.resetAll()
        prefs.paceZoneBoundary1Percent = 90
        assertTrue(prefs.paceZoneBoundary1Percent < prefs.paceZoneBoundary2Percent)
        assertTrue(prefs.paceZoneBoundary2Percent < prefs.paceZoneBoundary3Percent)
        assertTrue(prefs.paceZoneBoundary3Percent < prefs.paceZoneBoundary4Percent)
    }

    @Test
    fun `gear name and retire distance are clamped to safe ranges`() {
        // default values
        assertEquals("", prefs.gearName)
        assertEquals(800_000, prefs.gearRetireDistanceMeters)
        // below floor → clamped to 50_000
        prefs.gearName = "Nike Pegasus 40"
        prefs.gearRetireDistanceMeters = 10
        assertEquals("Nike Pegasus 40", prefs.gearName)
        assertEquals(50_000, prefs.gearRetireDistanceMeters)
        // above ceiling → clamped to 3_000_000
        prefs.gearRetireDistanceMeters = 4_500_000
        assertEquals(3_000_000, prefs.gearRetireDistanceMeters)
    }

    @Test
    fun `gps smoothing enabled default is true and round trip`() {
        assertTrue(prefs.tuningGpsSmoothingEnabled)
        prefs.tuningGpsSmoothingEnabled = false
        assertFalse(prefs.tuningGpsSmoothingEnabled)
        prefs.tuningGpsSmoothingEnabled = true
        assertTrue(prefs.tuningGpsSmoothingEnabled)
    }

    @Test
    fun `gps smoothing window clamped to range`() {
        assertEquals(30_000L, prefs.tuningGpsSmoothingWindowMs)
        prefs.tuningGpsSmoothingWindowMs = 5_000L
        assertEquals(5_000L, prefs.tuningGpsSmoothingWindowMs)
        prefs.tuningGpsSmoothingWindowMs = 300_000L
        assertEquals(300_000L, prefs.tuningGpsSmoothingWindowMs)
        prefs.tuningGpsSmoothingWindowMs = 1_000L   // below floor → 5_000
        assertEquals(5_000L, prefs.tuningGpsSmoothingWindowMs)
        prefs.tuningGpsSmoothingWindowMs = 400_000L  // above ceiling
        assertEquals(300_000L, prefs.tuningGpsSmoothingWindowMs)
    }

    @Test
    fun `gps smoothing stddev clamped to range`() {
        assertEquals(10_000L, prefs.tuningGpsSmoothingStddevMs)
        prefs.tuningGpsSmoothingStddevMs = 1_000L
        assertEquals(1_000L, prefs.tuningGpsSmoothingStddevMs)
        prefs.tuningGpsSmoothingStddevMs = 60_000L
        assertEquals(60_000L, prefs.tuningGpsSmoothingStddevMs)
        prefs.tuningGpsSmoothingStddevMs = 500L   // below floor → 1_000
        assertEquals(1_000L, prefs.tuningGpsSmoothingStddevMs)
        prefs.tuningGpsSmoothingStddevMs = 100_000L  // above ceiling
        assertEquals(60_000L, prefs.tuningGpsSmoothingStddevMs)
    }

    @Test
    fun `outdoor speed threshold defaults to 7 and clamps to 1-30`() {
        assertEquals(7f, prefs.tuningGpsSpeedThresholdMps, 0.001f)
        prefs.tuningGpsSpeedThresholdMps = 0.5f
        assertEquals(1f, prefs.tuningGpsSpeedThresholdMps, 0.001f)
        prefs.tuningGpsSpeedThresholdMps = 50f
        assertEquals(30f, prefs.tuningGpsSpeedThresholdMps, 0.001f)
    }

    @Test
    fun `max accepted accuracy defaults to 60 and clamps to 10-300`() {
        assertEquals(60f, prefs.tuningGpsMaxAcceptedAccuracyMeters, 0.001f)
        prefs.tuningGpsMaxAcceptedAccuracyMeters = 45f
        assertEquals(45f, prefs.tuningGpsMaxAcceptedAccuracyMeters, 0.001f)
        prefs.tuningGpsMaxAcceptedAccuracyMeters = 5f
        assertEquals(10f, prefs.tuningGpsMaxAcceptedAccuracyMeters, 0.001f)
        prefs.tuningGpsMaxAcceptedAccuracyMeters = 500f
        assertEquals(300f, prefs.tuningGpsMaxAcceptedAccuracyMeters, 0.001f)
    }

    @Test
    fun `profile selection updates tuning defaults through canonical names`() {
        prefs.trackingProfile = "High Accuracy"
        assertEquals("High Accuracy", prefs.trackingProfile)
        assertEquals(5_000L, prefs.tuningGpsMinIntervalMs)
        assertEquals(10f, prefs.tuningGpsMinDistanceMeters, 0.001f)
        assertEquals(15f, prefs.tuningGpsAccuracyThresholdMeters, 0.001f)
        prefs.trackingProfile = "Balanced"
        assertEquals(10_000L, prefs.tuningGpsMinIntervalMs)
        assertEquals(15f, prefs.tuningGpsMinDistanceMeters, 0.001f)
    }

    @Test
    fun `import smoothing enabled defaults true and round-trips`() {
        assertTrue(prefs.importSmoothingEnabled)
        prefs.importSmoothingEnabled = false
        assertFalse(prefs.importSmoothingEnabled)
    }
}
