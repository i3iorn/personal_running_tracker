package dev.schrammel.personal_running_tracker.domain.stats

import dev.schrammel.personal_running_tracker.model.RunRecord
import dev.schrammel.personal_running_tracker.settings.TrackingPreferences
import kotlin.math.exp
import kotlin.math.log

/** Banister fitness-freshness calculator (pure domain, no Android deps).
 *
 * Models training load using the Banister impulse-response model:
 * - Fitness = exponentially decayed cumulative TSS with half-life fitnessHalfLifeDays
 * - Fatigue = exponentially decayed cumulative TSS with half-life fatigueHalfLifeDays
 * - Freshness = Fitness - Fatigue
 *
 * TSS (Training Stress Score) is approximated from duration and intensity
 * using a VDOT-inspired formula: TSS = duration_min × (vDOT_ratio)^2
 * where vDOT_ratio = observed_pace_threshold / threshold_pace.
 *
 * All values are configurable via TrackingPreferences:
 *   fitnessDecayDays (default 42) — Banister standard
 *   fatigueDecayDays (default 7)   — Banister standard
 *   gapCoefficient (default 10.0)  — GAP formula coefficient, also used for pace zone thresholds
 */
object FitnessFreshnessCalculator {

    /** Compute fitness, fatigue, and freshness from a list of runs.
     *
     * @param runs       list of RunRecord objects (most recent first recommended)
     * @param nowMs      current time in milliseconds (for decay computation)
     * @param prefs      TrackingPreferences, read inside for defaults; pass explicitly if you prefer
     * @return Triple(fitnessScore, fatigueScore, freshnessScore) all non-negative longs
     */
    fun compute(
        runs: List<RunRecord>,
        nowMs: Long,
        fitnessDecayDays: Int = 42,
        fatigueDecayDays: Int = 7,
        gapCoefficient: Double = 10.0,
    ): Triple<Long, Long, Long> {

        // VDOT threshold pace (seconds per km) — typical "threshold" effort
        val thresholdPaceSecondsPerKm = 30.0 * gapCoefficient.coerceIn(1.0, 30.0)

        // Compute TSS per run using a VDOT-inspired formula
        // TSS ≈ duration_minutes × (threshold_pace / observed_pace)^2
        // Clamped at 150 per run for safety
        val tssList = runs.map { run ->
            val durationMin = run.elapsedDurationSeconds / 60.0
            val observedPace = run.averagePaceSecondsPerKm
            if (observedPace <= 0.0 || durationMin <= 0.0) {
                0.0
            } else {
                val paceRatio = thresholdPaceSecondsPerKm / observedPace
                Math.min(150.0, durationMin * paceRatio * paceRatio)
            }
        }

        // Exponential decay constants: τ = halfLifeDays / ln(2) in days
        val fitnessTauDays = fitnessDecayDays.toDouble() / Math.log(2.0)
        val fatigueTauDays = fatigueDecayDays.toDouble() / Math.log(2.0)

        // Milliseconds per day
        val msPerDay = 24.0 * 60.0 * 60.0 * 1000.0

        var fitnessAccum = 0.0
        var fatigueAccum = 0.0

        // Process runs most recent first (chronological order = most recent last)
        for ((index, run) in runs.withIndex()) {
            val ageDays = (nowMs - run.startTimestamp) / msPerDay
            if (ageDays < 0.0) continue // skip future-dated runs

            val weightFitness = exp(-ageDays / fitnessTauDays)
            val weightFatigue = exp(-ageDays / fatigueTauDays)

            val tss = tssList[index]
            fitnessAccum += tss * weightFitness
            fatigueAccum += tss * weightFatigue
        }

        val fitnessScore = Math.max(0L, (fitnessAccum).toLong())
        val fatigueScore = Math.max(0L, (fatigueAccum).toLong())
        val freshnessScore = fitnessScore - fatigueScore

        return Triple(fitnessScore, fatigueScore, freshnessScore)
    }

    /** Return a human-readable summary string for the given scores. */
    fun summary(fitness: Long, fatigue: Long, freshness: Long): String {
        return "Fitness: $fitness • Fatigue: $fatigue • Freshness: $freshness"
    }

    /** Return a descriptive tag based on freshness score. */
    fun freshnessTag(freshness: Long): String {
        return when {
            freshness >= 20 -> "Fresh — ready for hard training"
            freshness >= 10 -> "Ready — moderate training OK"
            freshness >= 0  -> "Fatigued — easy/active recovery"
            else            -> "Overreaching — rest recommended"
        }
    }
}
