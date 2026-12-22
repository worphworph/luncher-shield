package com.luncher.domain.weather

/** Open-Meteo uses WMO weather interpretation codes. No icon assets or network data are needed here. */
enum class WeatherKind { SUN, MOON, CLOUD, PARTLY_CLOUDY, FOG, RAIN, SNOW, THUNDER, UNKNOWN }

fun weatherKind(code: Int, day: Boolean): WeatherKind = when (code) {
    0 -> if (day) WeatherKind.SUN else WeatherKind.MOON
    1, 2 -> if (day) WeatherKind.PARTLY_CLOUDY else WeatherKind.CLOUD
    3 -> WeatherKind.CLOUD
    45, 48 -> WeatherKind.FOG
    51, 53, 55, 56, 57, 61, 63, 65, 66, 67, 80, 81, 82 -> WeatherKind.RAIN
    71, 73, 75, 77, 85, 86 -> WeatherKind.SNOW
    95, 96, 99 -> WeatherKind.THUNDER
    else -> WeatherKind.UNKNOWN
}
