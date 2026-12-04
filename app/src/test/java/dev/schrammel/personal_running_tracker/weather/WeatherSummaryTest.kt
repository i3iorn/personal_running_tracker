package dev.schrammel.personal_running_tracker.weather

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class WeatherSummaryTest {
    @Test fun parsesCurrentOpenMeteoConditions() {
        val parsed = WeatherSummaryParser.parse(
            """{"current":{"temperature_2m":12.4,"apparent_temperature":10.2,"precipitation":0.1,"weather_code":61,"wind_speed_10m":18.0}}"""
        )
        assertNotNull(parsed)
        assertEquals(12.4, parsed!!.temperatureCelsius, 0.001)
        assertEquals(10.2, parsed.apparentTemperatureCelsius, 0.001)
        assertEquals(18.0, parsed.windSpeedKmh, 0.001)
        assertTrue(parsed.displayText().contains("Rain"))
    }

    @Test fun invalidOrMissingWeatherPayloadIsIgnored() {
        assertNull(WeatherSummaryParser.parse("not json"))
        assertNull(WeatherSummaryParser.parse("{}"))
    }

    @Test fun mapsCommonWmoCodesToReadableConditions() {
        assertEquals("Clear", WeatherSummaryParser.weatherDescription(0))
        assertEquals("Fog", WeatherSummaryParser.weatherDescription(45))
        assertEquals("Thunderstorm", WeatherSummaryParser.weatherDescription(95))
    }
}
