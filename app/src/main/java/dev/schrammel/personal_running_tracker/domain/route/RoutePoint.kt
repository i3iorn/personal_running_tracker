package dev.schrammel.personal_running_tracker.domain.route

import dev.schrammel.personal_running_tracker.domain.sensor.GeoMath

/** A simple latitude/longitude point used by the pure route domain. */
data class RoutePoint(
    val latitude: Double,
    val longitude: Double,
) {
    val isValid: Boolean
        get() = latitude in -90.0..90.0 && longitude in -180.0..180.0

    fun distanceMetersTo(other: RoutePoint): Double =
        GeoMath.haversineMeters(latitude, longitude, other.latitude, other.longitude)
}
