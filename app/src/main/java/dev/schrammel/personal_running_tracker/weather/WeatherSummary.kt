package dev.schrammel.personal_running_tracker.weather

import dev.schrammel.personal_running_tracker.domain.units.Units
import org.json.JSONObject

data class WeatherSummary(
    val temperatureCelsius: Double,
    val apparentTemperatureCelsius: Double,
    val windSpeedKmh: Double,
    val precipitationMm: Double,
    val weatherCode: Int,
) {
    fun displayText(): String = Units.formatLocale(
        "%.1f°C, %s, feels like %.1f°C, wind %.0f km/h, precip. %.1f mm",
        temperatureCelsius, WeatherSummaryParser.weatherDescription(weatherCode), apparentTemperatureCelsius,
        windSpeedKmh, precipitationMm,
    )
}

/** Small parser for Open-Meteo's `/v1/forecast` current response object. */
object WeatherSummaryParser {
    fun parse(json: String): WeatherSummary? = runCatching {
        val current = JSONObject(json).getJSONObject("current")
        WeatherSummary(
            temperatureCelsius = current.getDouble("temperature_2m"),
            apparentTemperatureCelsius = current.optDouble("apparent_temperature", current.getDouble("temperature_2m")),
            windSpeedKmh = current.optDouble("wind_speed_10m", 0.0),
            precipitationMm = current.optDouble("precipitation", 0.0),
            weatherCode = current.getInt("weather_code"),
        ).takeIf {
            it.temperatureCelsius.isFinite() && it.apparentTemperatureCelsius.isFinite() &&
                it.windSpeedKmh.isFinite() && it.precipitationMm.isFinite()
        }
    }.getOrNull()

    fun weatherDescription(code: Int): String = when (code) {
        0 -> "Clear"
        1 -> "Mostly clear"
        2 -> "Partly cloudy"
        3 -> "Overcast"
        45, 48 -> "Fog"
        in 51..57 -> "Drizzle"
        in 61..67 -> "Rain"
        in 71..77 -> "Snow"
        in 80..82 -> "Rain showers"
        in 85..86 -> "Snow showers"
        in 95..99 -> "Thunderstorm"
        else -> "Unknown conditions"
    }
}
