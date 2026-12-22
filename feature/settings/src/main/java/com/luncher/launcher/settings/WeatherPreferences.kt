package com.luncher.launcher.settings

import android.content.Context
import com.luncher.domain.weather.WeatherKind
import com.luncher.domain.weather.weatherKind
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.Locale
import kotlin.math.roundToInt

data class WeatherLocation(val label: String, val latitude: Double, val longitude: Double)

/** Only the explicitly selected city is saved or transmitted; no device location is read. */
object WeatherPreferences {
    private fun prefs(context: Context) = context.getSharedPreferences("weather", Context.MODE_PRIVATE)
    fun read(context: Context): WeatherLocation? {
        val p = prefs(context)
        val label = p.getString("label", null) ?: return null
        val latitude = p.getString("latitude", null)?.toDoubleOrNull() ?: return null
        val longitude = p.getString("longitude", null)?.toDoubleOrNull() ?: return null
        return WeatherLocation(label, latitude, longitude).takeIf {
            latitude in -90.0..90.0 && longitude in -180.0..180.0
        }
    }
    fun write(context: Context, location: WeatherLocation?) {
        val p = prefs(context).edit().clear()
        if (location != null) p.putString("label", location.label)
            .putString("latitude", location.latitude.toString())
            .putString("longitude", location.longitude.toString())
        p.apply()
    }
    fun saveReading(context: Context, location: WeatherLocation, forecast: WeatherForecast) {
        if (read(context) != location) return
        prefs(context).edit().putInt("temperature", forecast.temperature)
            .putString("kind", forecast.kind.name).putLong("updated", System.currentTimeMillis()).apply()
    }
    fun readReading(context: Context, location: WeatherLocation): Pair<WeatherForecast, Long>? {
        if (read(context) != location) return null
        val p = prefs(context)
        val stamp = p.getLong("updated", 0L)
        if (stamp <= 0 || System.currentTimeMillis() - stamp !in 0..(3 * 60 * 60 * 1000L)) return null
        val kind = WeatherKind.entries.firstOrNull { it.name == p.getString("kind", null) } ?: return null
        return WeatherForecast(p.getInt("temperature", 0), kind) to stamp
    }
}

data class WeatherForecast(val temperature: Int, val kind: WeatherKind)

/** Open-Meteo's no-key public APIs for this personal, non-commercial launcher.
 * Both functions are synchronous and must be called on a short-lived background thread.
 */
object WeatherApi {
    fun search(name: String): List<WeatherLocation> {
        val encoded = URLEncoder.encode(name, "UTF-8")
        val language = Locale.getDefault().language
        val json = readJson("https://geocoding-api.open-meteo.com/v1/search?name=$encoded&count=8&language=$language&format=json")
        val results = json.optJSONArray("results") ?: return emptyList()
        return (0 until results.length()).mapNotNull { i ->
            val result = results.optJSONObject(i) ?: return@mapNotNull null
            val latitude = result.optDouble("latitude", Double.NaN)
            val longitude = result.optDouble("longitude", Double.NaN)
            val cityName = result.optString("name")
            if (cityName.isBlank() || latitude !in -90.0..90.0 || longitude !in -180.0..180.0) return@mapNotNull null
            val label = listOf(cityName, result.optString("admin1"), result.optString("country"))
                .filter { it.isNotBlank() }.distinct().joinToString(", ")
            WeatherLocation(label, latitude, longitude)
        }
    }
    fun forecast(location: WeatherLocation): WeatherForecast {
        val json = readJson("https://api.open-meteo.com/v1/forecast?latitude=${location.latitude}&longitude=${location.longitude}&current=temperature_2m,weather_code,is_day&temperature_unit=celsius")
        val current = json.getJSONObject("current")
        val temperature = current.getDouble("temperature_2m")
        check(temperature.isFinite())
        return WeatherForecast(temperature.roundToInt(), weatherKind(current.getInt("weather_code"), current.optInt("is_day", 1) != 0))
    }
    private fun readJson(address: String): JSONObject {
        val connection = URL(address).openConnection() as HttpURLConnection
        try {
            connection.connectTimeout = 5000
            connection.readTimeout = 5000
            connection.instanceFollowRedirects = false
            connection.setRequestProperty("Accept", "application/json")
            check(connection.responseCode == HttpURLConnection.HTTP_OK)
            return connection.inputStream.bufferedReader().use { JSONObject(it.readText()) }
        } finally {
            connection.disconnect()
        }
    }
}
