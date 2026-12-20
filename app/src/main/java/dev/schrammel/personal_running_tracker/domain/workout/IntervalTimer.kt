package dev.schrammel.personal_running_tracker.domain.workout

/**
 * Pure interval phase calculator for run/rest repetitions. Given the run's
 * elapsed time it reports the active phase, so TrackingService can announce
 * transitions and the UI can show remaining time.
 */
class IntervalTimer(
    val workMs: Long,
    val restMs: Long,
    val repeats: Int,
) {
    data class Phase(
        val repetition: Int,
        val isWork: Boolean,
        val startMs: Long,
        val endMs: Long,
        val finished: Boolean,
    )

    private val work = workMs.coerceAtLeast(0L)
    private val rest = restMs.coerceAtLeast(0L)
    private val count = repeats.coerceAtLeast(0)

    val totalMs: Long = (work + rest) * count

    fun phaseAt(elapsedMs: Long): Phase {
        if (work <= 0L || count <= 0) {
            return Phase(count, false, totalMs, totalMs, true)
        }
        if (elapsedMs >= totalMs) {
            return Phase(count, false, totalMs, totalMs, true)
        }
        val cycle = work + rest
        val clamped = elapsedMs.coerceAtLeast(0L)
        val repIndex = (clamped / cycle).toInt().coerceAtMost(count - 1)
        val inCycle = clamped - repIndex * cycle
        val isWork = inCycle < work
        val start = repIndex * cycle + if (isWork) 0L else work
        val end = if (isWork) repIndex * cycle + work else (repIndex + 1) * cycle
        return Phase(repIndex + 1, isWork, start, end, false)
    }

    fun remainingMs(elapsedMs: Long): Long {
        val phase = phaseAt(elapsedMs)
        return if (phase.finished) 0L else (phase.endMs - elapsedMs).coerceAtLeast(0L)
    }
}
