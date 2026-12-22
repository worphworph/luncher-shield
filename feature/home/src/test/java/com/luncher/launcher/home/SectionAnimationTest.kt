package com.luncher.launcher.home

import android.os.Looper
import com.luncher.domain.apps.AppCustomization
import com.luncher.domain.apps.FakeAppCustomizations
import com.luncher.domain.apps.FakeInstalledApps
import com.luncher.domain.apps.FakeInstalledApps.Companion.app
import com.luncher.domain.apps.TilePlacement
import com.luncher.launcher.testing.TV_1080P
import java.time.Duration
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(org.robolectric.RobolectricTestRunner::class)
@Config(qualifiers = "en-rUS-$TV_1080P")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SectionAnimationTest {
    @Test fun `switching sections translates actual tile views and settles in both directions`() {
        val first = app("first")
        val second = app("second")
        val application = RuntimeEnvironment.getApplication() as HomeTestApplication
        application.graph = object : TestHomeGraph(application) {
            override val installedApps = FakeInstalledApps(first, second)
            override val appCustomizations = FakeAppCustomizations(mapOf(
                first.launchable to AppCustomization(placement = TilePlacement(1, 320, 192)),
                second.launchable to AppCustomization(placement = TilePlacement(2, 320, 192, centerSection = true)),
            ))
        }
        val home = Robolectric.buildActivity(HomeActivity::class.java).setup().get()
        val tiles = home.findViewById<AppTilesView>(R.id.home_apps)
        val a = tiles.getChildAt(0)
        val b = tiles.getChildAt(1)
        assertTrue(a.requestFocus())
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(700))
        assertTrue(b.requestFocus())
        assertTrue("Incoming page starts below viewport", b.translationY > 0)
        val initial = b.translationY
        assertTrue(tiles.advanceSectionFrame(200L))
        assertTrue("Incoming page is still moving at 200ms: ${b.translationY} of $initial", b.translationY > 0 && b.translationY < initial)
        assertTrue(!tiles.advanceSectionFrame(540L))
        assertEquals(0f, a.translationY, 0.01f)
        assertEquals(0f, b.translationY, 0.01f)
        assertTrue(a.requestFocus())
        assertTrue("Returning page starts above viewport", a.translationY < 0)
        val returnInitial = a.translationY
        assertTrue(tiles.advanceSectionFrame(200L))
        assertTrue(a.translationY < 0 && a.translationY > returnInitial)
        assertTrue(!tiles.advanceSectionFrame(540L))
        assertEquals(0f, a.translationY, 0.01f)
        assertEquals(0f, b.translationY, 0.01f)
    }
}
