package com.luncher.launcher.home

import android.widget.TextView
import com.luncher.domain.apps.FakeInstalledApps
import com.luncher.domain.apps.FakeInstalledApps.Companion.app
import com.luncher.domain.clock.FakeClock
import com.luncher.domain.clock.FakeClock.Companion.at
import com.luncher.launcher.testing.TV_1080P
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config

/** The clock on the home screen, in US English, where it runs. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "en-rUS-$TV_1080P")
class ClockViewTest {

    private val clock = FakeClock(at(2026, 9, 27, 14, 5))

    private fun start(): ActivityController<HomeActivity> {
        val application = RuntimeEnvironment.getApplication() as HomeTestApplication
        application.graph = object : TestHomeGraph(application) {
            override val installedApps = FakeInstalledApps(app("movies"))
            override val clock = this@ClockViewTest.clock
        }
        return Robolectric.buildActivity(HomeActivity::class.java).setup()
    }

    private fun ActivityController<HomeActivity>.time() = get().findViewById<TextView>(R.id.home_time).text.toString()

    private fun ActivityController<HomeActivity>.date() = get().findViewById<TextView>(R.id.home_date).text.toString()

    @Test
    fun `shows the time and the date`() {
        val home = start()

        assertEquals("14:05", home.time())
        assertEquals("Sunday, September 27", home.date())
    }

    @Test
    fun `shows 12-hour time when the device uses it`() {
        clock.set(at(2026, 9, 27, 14, 5, uses24Hour = false))

        val time = start().time()

        // Between the time and "PM", newer Android versions put a narrow space instead of a space.
        assertTrue(time, time.matches(Regex("""2:05\sPM""")))
    }

    @Test
    fun `shows the time and the date in the device's time zone`() {
        // 23:30 in UTC, the next day in Kiribati (UTC+14): not a zone a host running the test uses.
        clock.set(at(2026, 9, 28, 13, 30, timeZone = "Pacific/Kiritimati"))

        val home = start()

        assertEquals("13:30", home.time())
        assertEquals("Monday, September 28", home.date())
    }

    @Test
    fun `follows the clock while the home screen shows`() {
        val home = start()

        clock.set(at(2026, 9, 27, 23, 59))
        clock.set(at(2026, 9, 28, 0, 0))

        assertEquals("00:00", home.time())
        assertEquals("Monday, September 28", home.date())
    }

    @Test
    fun `stops listening to the clock while the home screen is hidden`() {
        val home = start()
        assertEquals(1, clock.listenerCount)

        home.pause().stop()   // an app was opened

        assertEquals(0, clock.listenerCount)
    }

    @Test
    fun `shows the current time when the home screen comes back`() {
        val home = start()

        home.pause().stop()
        clock.set(at(2026, 9, 27, 16, 40))
        home.restart().start().resume()

        assertEquals("16:40", home.time())
        assertEquals(1, clock.listenerCount)
    }

    @Test
    fun `stops listening to the clock when the home screen closes`() {
        start().pause().stop().destroy()

        assertEquals(0, clock.listenerCount)
    }
    @Test
    @org.robolectric.annotation.GraphicsMode(org.robolectric.annotation.GraphicsMode.Mode.NATIVE)
    fun `weather is centered below time and date at different clock sizes`() {
        val controller = start()
        val home = controller.get()
        val view = home.findViewById<ClockView>(R.id.home_clock)
        val time = home.findViewById<TextView>(R.id.home_time)
        val date = home.findViewById<TextView>(R.id.home_date)
        val weather = view.getChildAt(2)
        view.showWeather(com.luncher.launcher.settings.WeatherLocation("Glasgow", 55.86, -4.25),
            com.luncher.launcher.settings.WeatherForecast(7, com.luncher.domain.weather.WeatherKind.CLOUD))
        for (scale in listOf(80, 150, 200)) {
            for (placement in listOf(com.luncher.domain.appearance.DatePlacement.ABOVE,
                com.luncher.domain.appearance.DatePlacement.BELOW)) {
                val items = if (placement == com.luncher.domain.appearance.DatePlacement.ABOVE)
                    listOf(com.luncher.domain.layout.TopBarItem.DATE, com.luncher.domain.layout.TopBarItem.TIME)
                    else listOf(com.luncher.domain.layout.TopBarItem.TIME, com.luncher.domain.layout.TopBarItem.DATE)
                view.arrange(items,
                    atRight = false, centered = true,
                    appearance = com.luncher.domain.appearance.TopBarAppearance(timeScale = scale, datePlacement = placement))
                date.text = "A deliberately much wider date below or above the clock"
                view.measure(android.view.View.MeasureSpec.makeMeasureSpec(1600, android.view.View.MeasureSpec.EXACTLY),
                    android.view.View.MeasureSpec.makeMeasureSpec(0, android.view.View.MeasureSpec.UNSPECIFIED))
                view.layout(0, 0, 1600, view.measuredHeight)
                val bounds = android.graphics.Rect()
                time.paint.getTextBounds(time.text.toString(), 0, time.text.length, bounds)
                assertTrue(bounds.height() > 0)
                val upper = if (placement == com.luncher.domain.appearance.DatePlacement.ABOVE) date else time
                val lower = if (upper == date) time else date
                assertTrue(weather.width > weather.height)
                assertEquals(lower.top - upper.bottom, weather.top - lower.bottom)
                assertTrue(weather.top > lower.bottom)
                assertTrue(kotlin.math.abs(weather.left + weather.width / 2 - (time.left + time.width / 2)) <= 1)
                assertTrue(weather.right <= view.width)
            }
        }
    }
    @Test
    @org.robolectric.annotation.GraphicsMode(org.robolectric.annotation.GraphicsMode.Mode.NATIVE)
    fun `side logo is top aligned without limiting size and controls center on digits`() {
        val home = start().get()
        val bar = home.findViewById<TopBarView>(R.id.home_top_bar)
        val clock = home.findViewById<ClockView>(R.id.home_clock)
        val time = home.findViewById<TextView>(R.id.home_time)
        val logo = home.findViewById<android.widget.ImageView>(R.id.home_logo)
        val actions = home.findViewById<android.view.View>(R.id.home_actions)
        val bitmap = android.graphics.Bitmap.createBitmap(400, 200, android.graphics.Bitmap.Config.ARGB_8888)
        for (placement in listOf(com.luncher.domain.appearance.DatePlacement.ABOVE,
            com.luncher.domain.appearance.DatePlacement.BELOW)) {
            bar.appearance = com.luncher.domain.appearance.TopBarAppearance(
                clockSide = com.luncher.domain.appearance.Side.CENTER,
                timeScale = 160, iconScale = 110, datePlacement = placement)
            for (size in listOf(100, 200)) {
                bar.showLogo(bitmap, size * 2, size)
            bar.measure(android.view.View.MeasureSpec.makeMeasureSpec(1600, android.view.View.MeasureSpec.EXACTLY),
                android.view.View.MeasureSpec.makeMeasureSpec(0, android.view.View.MeasureSpec.UNSPECIFIED))
            bar.layout(0, 0, 1600, bar.measuredHeight)
            val bounds = android.graphics.Rect()
            time.paint.getTextBounds(time.text.toString(), 0, time.text.length, bounds)
            val digitMid = clock.top + time.top + time.baseline + bounds.top + bounds.height() / 2
            assertTrue(bounds.height() > 0)
            assertEquals(digitMid, actions.top + actions.height / 2)
            assertEquals(digitMid - bounds.height() / 2, logo.top)
            assertEquals(size, logo.height)
            assertEquals(size * 2, logo.width)
            assertTrue(logo.top >= bar.paddingTop && actions.top >= bar.paddingTop)
            assertTrue(logo.bottom <= bar.height && actions.bottom <= bar.height)
            }
        }
    }
}
