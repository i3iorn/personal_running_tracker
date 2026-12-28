package dev.schrammel.personal_running_tracker.domain.gps

import dev.schrammel.personal_running_tracker.data.GpsEntity
import java.util.concurrent.TimeUnit

/**
 * Post-run GPS track smoothing using a Gaussian-weighted moving average.
 * <p>
 * Removes high-frequency GPS jitter while preserving the overall route shape.
 * Raw track is preserved; smoothed points are returned alongside so callers can
 * recompute distance/pace if desired.
 * <p>
 * Algorithm: for each output point, weight nearby raw points by a Gaussian
 * kernel in time (deltaMs / stddevMs) and take the weighted average of
 * latitude/longitude.  The window is [center - windowMs/2, center +
 * windowMs/2].  Edge points near the start/end use a reduced window.
 * <p>
 * This is not a mathematical smoothing spline (which requires solving a
 * tridiagonal system), but it is extremely effective at removing the
 * stochastic GPS noise that inflates distance, and it is O(n) with a small
 * constant — suitable for runs of many thousands of points.
 * <p>
 * Usage: <code>GpxSmoother().smooth(raw, windowMs = 30_000L, stddevMs = 10_000L)</code>
 */
object GpxSmoother {

  /** Smooth a raw GPS track. */
  fun smooth(
    raw: List<GpsEntity>,
    windowMs: Long = 30_000L,
    stddevMs: Long = 10_000L,
  ): List<GpsEntity> {
    if (raw.isEmpty()) return emptyList()
    if (raw.size == 1) return raw

    val n = raw.size
    val smoothed = mutableListOf<GpsEntity>()

    // Precompute for speed: convert stddev to milliseconds squared
    val stddevD = stddevMs.coerceAtLeast(1L).toDouble()
    val stddevSq = stddevD * stddevD
    val windowHalf = windowMs / 2

    for (i in 0 until n) {
      val rawI = raw[i]
      val tCenter = rawI.timestamp

      // Determine effective window [iStart, iEnd] around index i
      var iStart = i
      var iEnd = i
      // Expand forward while within window
      var j = i + 1
      while (j < n) {
        val dt = (raw[j].timestamp - tCenter).coerceAtLeast(0L)
        if (dt > windowMs) break
        iEnd = j
        j++
      }
      // Expand backward
      j = i - 1
      while (j >= 0) {
        val dt = (tCenter - raw[j].timestamp).coerceAtLeast(0L)
        if (dt > windowMs) break
        iStart = j
        j--
      }

      // Weighted average of lat/lng over the window
      var sumW = 0.0
      var weightedLat = 0.0
      var weightedLng = 0.0

      for (k in iStart..iEnd) {
        val rawK = raw[k]
        val dt = (rawK.timestamp - tCenter).coerceAtLeast(0L)
        val w = Math.exp(-(dt * dt) / (2.0 * stddevSq)) // Gaussian kernel
        sumW += w
        weightedLat += w * rawK.latitude
        weightedLng += w * rawK.longitude
      }

      if (sumW > 0.0) {
        val smLat = weightedLat / sumW
        val smLng = weightedLng / sumW
        val smAcc = rawI.horizontalAccuracyMeters // keep original accuracy
        val smSpeed = rawI.speedMetersPerSecond
        val smBearing = rawI.bearingDegrees
        val smProvider = rawI.provider
        val smMeasurement = rawI.measurementQuality

        smoothed.add(
          GpsEntity(
            runId = rawI.runId,
            timestamp = rawI.timestamp,
            latitude = smLat,
            longitude = smLng,
            altitudeMeters = rawI.altitudeMeters,
            horizontalAccuracyMeters = smAcc,
            verticalAccuracyMeters = rawI.verticalAccuracyMeters,
            speedMetersPerSecond = smSpeed,
            bearingDegrees = smBearing,
            provider = smProvider,
            measurementQuality = smMeasurement,
          )
        )
      } else {
        // Fallback: copy the raw point
        smoothed.add(rawI)
      }
    }

    return smoothed
  }

  /** Recompute total Haversine distance from a list of smoothed GpsEntity points. */
  fun computeDistanceFromSmoothed(smoothed: List<GpsEntity>): Double {
    var total = 0.0
    var prevLat: Double? = null
    var prevLng: Double? = null
    for (p in smoothed) {
      if (prevLat != null && prevLng != null) {
        total += haversineMeters(prevLat, prevLng, p.latitude, p.longitude)
      }
      prevLat = p.latitude
      prevLng = p.longitude
    }
    return total
  }

  /** Recompute total distance from a list of raw GpsEntity points ( Haversine ). */
  fun computeDistanceFromRaw(raw: List<GpsEntity>): Double {
    var total = 0.0
    var prevLat: Double? = null
    var prevLng: Double? = null
    for (p in raw) {
      if (prevLat != null && prevLng != null) {
        total += haversineMeters(prevLat, prevLng, p.latitude, p.longitude)
      }
      prevLat = p.latitude
      prevLng = p.longitude
    }
    return total
  }

  private fun haversineMeters(lat1: Double, lng1: Double, lat2: Double, lng2: Double): Double {
    val R = 6378137.0
    val dLat = Math.toRadians(lat2 - lat1)
    val dLng = Math.toRadians(lng2 - lng1)
    val a = Math.sin(dLat / 2) * Math.sin(dLat / 2) +
      Math.cos(Math.toRadians(lat1)) * Math.cos(Math.toRadians(lat2)) *
        Math.sin(dLng / 2) * Math.sin(dLng / 2)
    val c = 2 * Math.atan2(Math.sqrt(a), Math.sqrt(1 - a))
    return (R * c).coerceAtLeast(0.0)
  }
}