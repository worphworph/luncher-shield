package com.luncher.domain.weather

import org.junit.Assert.assertEquals
import org.junit.Test

class WeatherTest {
    @Test fun `WMO code chooses a daylight or nighttime clear icon`() {
        assertEquals(WeatherKind.SUN, weatherKind(0, true))
        assertEquals(WeatherKind.MOON, weatherKind(0, false))
        assertEquals(WeatherKind.PARTLY_CLOUDY, weatherKind(2, true))
        assertEquals(WeatherKind.CLOUD, weatherKind(2, false))
    }
    @Test fun `weather phenomena and unknown codes are distinct`() {
        assertEquals(WeatherKind.FOG, weatherKind(48, true))
        assertEquals(WeatherKind.RAIN, weatherKind(63, true))
        assertEquals(WeatherKind.SNOW, weatherKind(86, false))
        assertEquals(WeatherKind.THUNDER, weatherKind(99, true))
        assertEquals(WeatherKind.UNKNOWN, weatherKind(-1, false))
    }
}
