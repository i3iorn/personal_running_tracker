package dev.schrammel.personal_running_tracker.domain.stats

/** Returns lifetime distance milestones crossed by one newly completed run. */
object MilestoneChecker {
    val distanceMilestonesMeters = listOf(5_000.0, 10_000.0, 21_100.0, 42_200.0, 100_000.0)

    fun newlyReached(previousMeters: Double, runMeters: Double, isFirstRun: Boolean): List<Double> {
        if (runMeters <= 0.0) return emptyList()
        val results = mutableListOf<Double>()
        if (isFirstRun) results.add(0.0)
        val previous = previousMeters.coerceAtLeast(0.0)
        val current = previous + runMeters
        results.addAll(distanceMilestonesMeters.filter { it > previous && it <= current })
        return results
    }
}
