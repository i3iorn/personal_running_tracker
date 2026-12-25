package dev.schrammel.personal_running_tracker.domain.units

import java.util.Locale

/**
 * Unit conversion for displays (spec §3.2). Preferences store
 * "KILOMETERS"/"MILES" and "MIN_PER_KM"/"MIN_PER_MILE".
 * Pure Kotlin, deterministic, unit-testable.
 */
object Units {

    private const val METERS_PER_MILE = 1609.344

    /**
     * Locale-aware number formatting. Always formats with [Locale.US] so that
     * comma-decimal locales (de-DE, fr-FR) never produce "2,2" — a value that
     * would crash when parsed back with toDouble(). Every formatted number in
     * the UI must go through this single helper.
     */
    fun formatLocale(pattern: String, vararg args: Any?): String =
        String.format(Locale.US, pattern, *args)

    fun isMetricDistance(unit: String): Boolean = unit != "MILES"

    /** Distance in the configured unit from meters. */
    fun distance(meters: Double, distanceUnit: String): Double =
        if (isMetricDistance(distanceUnit)) meters / 1000.0 else meters / METERS_PER_MILE

    /** Meters from a distance in the configured unit. */
    fun metersFromDistance(distance: Double, distanceUnit: String): Double =
        if (isMetricDistance(distanceUnit)) distance * 1000.0 else distance * METERS_PER_MILE

    fun distanceLabel(distanceUnit: String): String =
        if (isMetricDistance(distanceUnit)) "km" else "mi"

    /** Speed in the distance unit per hour from m/s. */
    fun speed(mps: Double, distanceUnit: String): Double =
        if (isMetricDistance(distanceUnit)) mps * 3.6 else mps * 3600.0 / METERS_PER_MILE

    fun speedLabel(distanceUnit: String): String =
        if (isMetricDistance(distanceUnit)) "km/h" else "mph"

    /** Pace in seconds per distance unit from seconds-per-meter. */
    fun paceSecondsPerUnit(secondsPerMeter: Double, paceUnit: String): Double =
        if (paceUnit != "MIN_PER_MILE") secondsPerMeter * 1000.0 else secondsPerMeter * METERS_PER_MILE

    fun paceLabel(paceUnit: String): String =
        if (paceUnit != "MIN_PER_MILE") "/km" else "/mi"

    /** "m:ss" formatting for a pace in seconds per unit; negative values clamp to 0:00. */
    fun paceText(secondsPerMeter: Double, paceUnit: String): String {
        val s = paceSecondsPerUnit(secondsPerMeter, paceUnit).coerceAtLeast(0.0)
        return formatLocale("%d:%02d", (s / 60).toInt(), (s % 60).toInt())
    }

    /** Duration text that stays unambiguous past 24 h ("1d 02:30:07") - ultras think in days. */
    fun durationText(seconds: Long): String {
        val s = seconds.coerceAtLeast(0)
        if (s < 86_400) return formatLocale("%d:%02d:%02d", s / 3600, (s % 3600) / 60, s % 60)
        return formatLocale("%dd %02d:%02d:%02d", s / 86_400, (s % 86_400) / 3600, (s % 3600) / 60, s % 60)
    }

    /** Compact live elapsed time: MM:SS until an hour, then an unambiguous H:MM:SS value. */
    fun elapsedText(seconds: Long): String {
        val s = seconds.coerceAtLeast(0)
        return if (s < 3_600) formatLocale("%02d:%02d", s / 60, s % 60) else durationText(s)
    }

    /**
     * Centralized primary-metric formatter. Given both a live speed and a live
     * pace, plus the user's preferred display mode, returns the single string a
     * caller should show — so activities never branch on the setting themselves.
     *
     * @param speedMps raw instantaneous speed in metres/second
     * @param secondsPerMeter raw pace in seconds/metre
     * @param displayMode "PACE" or "SPEED" (from TrackingPreferences.speedDisplayMode)
     * @param paceUnit pace unit for the pace branch ("MIN_PER_KM"/"MIN_PER_MILE")
     * @param distanceUnit distance unit for the speed branch ("KILOMETERS"/"MILES")
     */
    fun speedOrPaceText(
        speedMps: Double,
        secondsPerMeter: Double,
        displayMode: String,
        paceUnit: String,
        distanceUnit: String,
    ): String = when (displayMode) {
        "SPEED" -> formatLocale("%.1f %s", speed(speedMps, distanceUnit), speedLabel(distanceUnit))
        else -> formatLocale("%s %s", paceText(secondsPerMeter, paceUnit), paceLabel(paceUnit))
    }

    /** The uppercase card label ("PACE" / "SPEED") matching [speedOrPaceText]. */
    fun primaryMetricLabel(displayMode: String): String =
        if (displayMode == "SPEED") {
            "SPEED"
        } else {
            "PACE"
        }
}

/** Locale-safe replacement for Kotlin's default-locale String.format extension. */
@JvmName("fmtUsExt")
fun String.fmtUs(vararg args: Any?): String = String.format(Locale.US, this, *args)

/** Locale-safe replacement for String.format(pattern, ...) without an explicit Locale. */
fun fmtUs(pattern: String, vararg args: Any?): String = String.format(Locale.US, pattern, *args)
