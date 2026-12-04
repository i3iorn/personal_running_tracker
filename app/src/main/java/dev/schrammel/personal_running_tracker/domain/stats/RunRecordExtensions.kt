package dev.schrammel.personal_running_tracker.domain.stats

import dev.schrammel.personal_running_tracker.model.RunRecord

/** Average pace in seconds per kilometer, distance-weighted. */
val RunRecord.averagePaceSecondsPerKm: Double
    get() = averagePaceSecondsPerMeter * 1000.0