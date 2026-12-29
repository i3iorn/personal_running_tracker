package dev.schrammel.personal_running_tracker.domain.gps

/**
 * Incremental Gaussian smoother for the live GPS track.
 *
 * Feeds each incoming fix (lat, lng, timestamp) into a time-based Gaussian-weighted moving
 * average. Tail points are provisional until a later fix lands outside their smoothing window,
 * at which point they become final (stable). The smoothed track is only ever used for
 * *display*; raw GPS data and accumulated distance stay untouched, so live smoothing cannot
 * corrupt distance statistics.
 *
 * @param windowMs time window in milliseconds for the Gaussian kernel (default: 30_000)
 * @param stddevMs standard deviation of the Gaussian kernel in milliseconds (default: 10_000)
 */
class LiveTrackSmoother(
    private val windowMs: Long = 30_000L,
    private val stddevMs: Long = 10_000L,
) {
    private val rawLat = ArrayList<Double>()
    private val rawLng = ArrayList<Double>()
    private val rawTs = ArrayList<Long>()
    private val smoothLat = ArrayList<Double>()
    private val smoothLng = ArrayList<Double>()
    private var stableCount = 0 // number of leading points whose smoothed value is final

    /** Add a new fix and recompute smoothed values for the unstable tail. */
    fun add(latitude: Double, longitude: Double, timestampMs: Long) {
        rawLat.add(latitude)
        rawLng.add(longitude)
        rawTs.add(timestampMs)
        smoothLat.add(latitude) // placeholder until smoothed
        smoothLng.add(longitude)
        recomputeTail()
    }

    fun clear() {
        rawLat.clear()
        rawLng.clear()
        rawTs.clear()
        smoothLat.clear()
        smoothLng.clear()
        stableCount = 0
    }

    fun restore(points: List<Triple<Double, Double, Long>>) {
        clear()
        points.forEach { (lat, lng, ts) -> add(lat, lng, ts) }
    }

    /** Returns the smoothed track, including provisional tail points (latest point last). */
    fun snapshot(): List<Pair<Double, Double>> {
        recomputeTail()
        return List(smoothLat.size) { i -> smoothLat[i] to smoothLng[i] }
    }

    /** Number of points whose smoothed values are final. */
    fun stableCount(): Int = stableCount

    private fun recomputeTail() {
        val n = rawLat.size
        if (n == 0) return

        // Out-of-order arrival invalidates the stability assumption; recompute everything.
        if (n >= 2 && rawTs[n - 1] < rawTs[n - 2]) {
            stableCount = 0
        }

        val newestTs = rawTs[n - 1]
        val horizon = newestTs - windowMs
        // Points at/behind the horizon will never see another fix inside their window -> final.
        var stableEnd = stableCount
        while (stableEnd < n && rawTs[stableEnd] <= horizon) {
            stableEnd++
        }
        for (i in stableCount until n) {
            smoothOne(i)
        }
        stableCount = stableEnd
    }

    private fun smoothOne(i: Int) {
        val ti = rawTs[i]
        val stddevSq = stddevMs.coerceAtLeast(1L).toDouble()
        val denom = 2.0 * stddevSq * stddevSq
        var sumW = 0.0
        var weightedLat = 0.0
        var weightedLng = 0.0

        // leftward neighbors within window
        var j = i
        while (j >= 0 && ti - rawTs[j] <= windowMs) {
            val dt = (ti - rawTs[j]).toDouble()
            val w = Math.exp(-(dt * dt) / denom)
            sumW += w
            weightedLat += w * rawLat[j]
            weightedLng += w * rawLng[j]
            j--
        }
        // rightward neighbors within window
        j = i + 1
        while (j < rawLat.size && rawTs[j] - ti <= windowMs) {
            val dt = (rawTs[j] - ti).toDouble()
            val w = Math.exp(-(dt * dt) / denom)
            sumW += w
            weightedLat += w * rawLat[j]
            weightedLng += w * rawLng[j]
            j++
        }

        if (sumW > 0.0) {
            smoothLat[i] = weightedLat / sumW
            smoothLng[i] = weightedLng / sumW
        }
    }
}
