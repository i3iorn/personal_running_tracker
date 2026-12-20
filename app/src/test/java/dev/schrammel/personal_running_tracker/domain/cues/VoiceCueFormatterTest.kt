package dev.schrammel.personal_running_tracker.domain.cues

import org.junit.Assert.assertEquals
import org.junit.Test

class VoiceCueFormatterTest {

    @Test
    fun `spoken duration formats contracted units`() {
        assertEquals("0 seconds", VoiceCueFormatter.spokenDuration(0L))
        assertEquals("1 second", VoiceCueFormatter.spokenDuration(1_000L))
        assertEquals("1 minute 5 seconds", VoiceCueFormatter.spokenDuration(65_000L))
        assertEquals("1 hour 1 minute", VoiceCueFormatter.spokenDuration(3_660_000L))
    }

    @Test
    fun `distance cue uses configured distance and pace units`() {
        val metric = VoiceCueFormatter.distanceCue(
            distanceMeters = 1_000.0,
            elapsedMs = 330_000L,
            averagePaceSecondsPerMeter = 0.33,
            distanceUnit = "KILOMETERS",
            paceUnit = "MIN_PER_KM",
        )
        assertEquals(
            "1 kilometer. 5 minutes 30 seconds. Average pace 5:30 per kilometer.",
            metric,
        )

        val imperial = VoiceCueFormatter.distanceCue(
            distanceMeters = 1609.344,
            elapsedMs = 600_000L,
            averagePaceSecondsPerMeter = 600.0 / 1609.344,
            distanceUnit = "MILES",
            paceUnit = "MIN_PER_MILE",
        )
        assertEquals(
            "1 mile. 10 minutes. Average pace 10:00 per mile.",
            imperial,
        )
    }

    @Test
    fun `distance cue rounds to one decimal when not whole`() {
        val cue = VoiceCueFormatter.distanceCue(
            distanceMeters = 500.0,
            elapsedMs = 150_000L,
            averagePaceSecondsPerMeter = 0.3,
            distanceUnit = "KILOMETERS",
            paceUnit = "MIN_PER_KM",
        )
        assertEquals("0.5 kilometers. 2 minutes 30 seconds. Average pace 5:00 per kilometer.", cue)
    }

    @Test
    fun `lap and finish cues match spoken format`() {
        assertEquals(
            "Lap 2. 1 kilometer in 5 minutes.",
            VoiceCueFormatter.lapCue(2, 1_000.0, 300_000L, "KILOMETERS"),
        )
        assertEquals(
            "Run finished. 5.00 kilometers in 25 minutes.",
            VoiceCueFormatter.finishCue(5_000.0, 1_500_000L, "KILOMETERS"),
        )
        assertEquals("Paused.", VoiceCueFormatter.pauseCue(true))
        assertEquals("Resumed.", VoiceCueFormatter.pauseCue(false))
    }
}
