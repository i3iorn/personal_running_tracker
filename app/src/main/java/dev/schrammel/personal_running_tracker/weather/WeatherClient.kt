package dev.schrammel.personal_running_tracker.weather

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.net.HttpURLConnection
import java.net.URL
import javax.net.ssl.HttpsURLConnection
import java.util.Locale

/** Opt-in weather lookup. Coordinates are sent to Open-Meteo only when the user enabled weather. */
object WeatherClient {
    suspend fun current(latitude: Double, longitude: Double): WeatherSummary? = withContext(Dispatchers.IO) {
        if (!latitude.isFinite() || !longitude.isFinite() || latitude !in -90.0..90.0 || longitude !in -180.0..180.0) {
            return@withContext null
        }
        val url = URL(String.format(
            Locale.US,
            "https://api.open-meteo.com/v1/forecast?latitude=%.6f&longitude=%.6f&current=temperature_2m,apparent_temperature,precipitation,weather_code,wind_speed_10m&wind_speed_unit=kmh&timezone=auto",
            latitude, longitude,
        ))
        val connection = url.openConnection()
        if (connection is HttpsURLConnection) {
            CertificatePinner.installOn(connection)
        }
        runCatching {
            (connection as HttpURLConnection).run {
                connectTimeout = 5_000
                readTimeout = 5_000
                requestMethod = "GET"
                try {
                    if (responseCode !in 200..299) return@run null
                    inputStream.bufferedReader().use { WeatherSummaryParser.parse(it.readText()) }
                } finally {
                    disconnect()
                }
            }
        }.getOrNull()
    }
}
