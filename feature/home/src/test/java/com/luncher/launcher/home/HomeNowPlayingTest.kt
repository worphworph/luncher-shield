package com.luncher.launcher.home

import android.graphics.Bitmap
import android.view.View
import android.view.ViewGroup
import com.luncher.domain.appearance.*
import com.luncher.domain.apps.FakeInstalledApps
import com.luncher.domain.apps.FakeInstalledApps.Companion.app
import com.luncher.launcher.testing.TV_1080P
import com.luncher.launcher.ui.NowPlayingCard
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers="en-rUS-$TV_1080P")
class HomeNowPlayingTest {
    private val appearance=FakeAppearanceSettings()
    @Before fun useFakes() {
        val application=RuntimeEnvironment.getApplication() as HomeTestApplication
        application.graph=object:TestHomeGraph(application) {
            override val installedApps=FakeInstalledApps(listOf("a","b","c").map(::app))
            override val appearanceSettings=this@HomeNowPlayingTest.appearance
        }
    }
    @Test fun hiddenAndVisibleHeaderNeverOverlapsClockAndActions() {
        val controller=Robolectric.buildActivity(HomeActivity::class.java).setup()
        val bar=controller.get().findViewById<TopBarView>(R.id.home_top_bar)
        val logo=bar.findViewById<View>(R.id.home_logo)
        val clock=bar.findViewById<View>(R.id.home_clock)
        val actions=bar.findViewById<View>(R.id.home_actions)
        val slot=bar.mediaNormalBar() as ViewGroup
        val card=slot.getChildAt(0) as NowPlayingCard
        fun layout() {
            bar.measure(View.MeasureSpec.makeMeasureSpec(1920,View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(0,View.MeasureSpec.UNSPECIFIED))
            bar.layout(0,0,1920,bar.measuredHeight)
        }
        bar.showLogo(Bitmap.createBitmap(150,40,Bitmap.Config.ARGB_8888),150,40)
        bar.appearance=TopBarAppearance(nowPlaying=NowPlayingAppearance(enabled=true))
        layout()
        val emptyHeight=bar.height
        assertEquals(View.GONE,slot.visibility)
        bar.mediaTrack(PlayingTrack("Title","Artist",null,true,true))
        for(side in Side.entries) for(x in listOf(0,100)) {
            bar.appearance=TopBarAppearance(logoSide=side,nowPlaying=NowPlayingAppearance(true,x,100,150))
            layout()
            assertEquals(View.VISIBLE,slot.visibility)
            assertTrue(card.width>0)
            assertTrue(slot.left>=bar.paddingLeft && slot.right<=bar.width-bar.paddingRight)
            assertTrue(slot.left>=clock.right || slot.right<=clock.left)
            assertTrue(slot.left>=actions.right || slot.right<=actions.left)
            if(side==Side.LEFT) assertTrue(slot.left>=logo.right)
        }
        bar.appearance=TopBarAppearance(nowPlaying=NowPlayingAppearance(enabled=true))
        bar.mediaTrack(null)
        layout()
        assertEquals(View.GONE,slot.visibility)
        assertEquals(emptyHeight,bar.height)
        controller.pause().stop().destroy()
    }
}
