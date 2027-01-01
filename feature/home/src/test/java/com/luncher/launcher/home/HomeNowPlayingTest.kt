package com.luncher.launcher.home

import android.view.View
import android.view.ViewGroup
import com.luncher.domain.appearance.*
import com.luncher.domain.apps.FakeInstalledApps
import com.luncher.domain.apps.FakeInstalledApps.Companion.app
import com.luncher.launcher.testing.TV_1080P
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
    @Test fun visualizerDoesNotCaptureWithoutExplicitPermission(){
        val application=RuntimeEnvironment.getApplication()
        var called=false
        val meter=NowPlayingVisualizer(application){called=true}
        if(!meter.permitted()) {
            meter.update(true)
            assertFalse(called)
        }
        meter.stop()
    }
    @Test fun topIconsAndUpperWidgetConnectOnlyInSameHorizontalRow() {
        val controller=Robolectric.buildActivity(HomeActivity::class.java).setup()
        val activity=controller.get()
        val content=activity.findViewById<ViewGroup>(android.R.id.content)
        val overlay=(0 until content.childCount).map{content.getChildAt(it)}.filterIsInstance<NowPlayingOverlay>().single()
        val bar=activity.findViewById<TopBarView>(R.id.home_top_bar)
        val settings=activity.findViewById<View>(R.id.home_settings)
        val notifications=activity.findViewById<View>(R.id.home_notifications)
        val vpn=activity.findViewById<View>(R.id.home_vpn)
        fun layout(){
            content.measure(View.MeasureSpec.makeMeasureSpec(1920,View.MeasureSpec.EXACTLY),View.MeasureSpec.makeMeasureSpec(1080,View.MeasureSpec.EXACTLY))
            content.layout(0,0,1920,1080)
        }
        overlay.config=NowPlayingAppearance(enabled=true,y=30)
        overlay.track(PlayingTrack("Song","Artist",null,true,true,true,true,true))
        notifications.visibility=View.GONE
        layout()
        val card=overlay.card
        assertSame(card,bar.focusSearch(settings,View.FOCUS_LEFT))
        assertSame(settings,overlay.focusSearch(card,View.FOCUS_RIGHT))
        assertSame(vpn,bar.focusSearch(settings,View.FOCUS_RIGHT))
        notifications.visibility=View.VISIBLE
        layout()
        assertSame(notifications,bar.focusSearch(settings,View.FOCUS_LEFT))
        assertSame(card,bar.focusSearch(notifications,View.FOCUS_LEFT))
        assertSame(notifications,overlay.focusSearch(card,View.FOCUS_RIGHT))
        overlay.config=overlay.config.copy(y=250)
        layout()
        assertNotSame(card,bar.focusSearch(notifications,View.FOCUS_LEFT))
        overlay.config=overlay.config.copy(y=30)
        overlay.track(null)
        layout()
        assertNotSame(card,bar.focusSearch(notifications,View.FOCUS_LEFT))
        controller.pause().stop().destroy()
    }
    @Test fun overlayDoesNotMoveHomeAndPreviewUsesSameCard() {
        val controller=Robolectric.buildActivity(HomeActivity::class.java).setup()
        val activity=controller.get()
        val content=activity.findViewById<ViewGroup>(android.R.id.content)
        val overlay=(0 until content.childCount).map {content.getChildAt(it)}.filterIsInstance<NowPlayingOverlay>().single()
        val bar=activity.findViewById<View>(R.id.home_top_bar)
        val tiles=activity.findViewById<View>(R.id.home_apps)
        fun layout(){
            content.measure(View.MeasureSpec.makeMeasureSpec(1920,View.MeasureSpec.EXACTLY),View.MeasureSpec.makeMeasureSpec(1080,View.MeasureSpec.EXACTLY))
            content.layout(0,0,1920,1080)
        }
        layout()
        val headerHeight=bar.height
        val tilesTop=tiles.top
        assertEquals(View.GONE,overlay.visibility)
        overlay.config=NowPlayingAppearance(enabled=true)
        overlay.preview(true)
        layout()
        assertEquals(View.VISIBLE,overlay.visibility)
        assertEquals(headerHeight,bar.height);assertEquals(tilesTop,tiles.top)
        val card=overlay.card
        val original=card.width
        overlay.config=overlay.config.copy(x=400,y=400,width=200,opacity=0,mainOpacity=50)
        layout()
        assertTrue(card.width>original)
        assertEquals(overlay.width,card.right)
        assertEquals(overlay.height,card.bottom)
        assertEquals(headerHeight,bar.height);assertEquals(tilesTop,tiles.top)
        overlay.preview(false)
        assertEquals(View.GONE,overlay.visibility)
        overlay.track(PlayingTrack("Song","Artist",null,true,true,false,true,true))
        assertTrue(card.isFocusable)
        assertTrue(card.contentDescription.toString().contains("Song"))
        card.requestFocus()
        var toggles=0;var prev=0;var next=0
        card.actions({prev++},{toggles++},{next++})
        val k=android.view.KeyEvent.KEYCODE_DPAD_CENTER
        val down=android.view.KeyEvent.ACTION_DOWN;val up=android.view.KeyEvent.ACTION_UP
        val now=android.os.SystemClock.uptimeMillis()
        card.onKeyDown(k,android.view.KeyEvent(now,now,down,k,0))
        card.onKeyUp(k,android.view.KeyEvent(now,now+50,up,k,0))
        assertEquals(1,toggles)
        card.onKeyDown(k,android.view.KeyEvent(now+100,now+100,down,k,0))
        card.onKeyDown(k,android.view.KeyEvent(now+100,now+900,down,k,1))
        card.onKeyUp(k,android.view.KeyEvent(now+100,now+950,up,k,0))
        assertEquals(1,toggles)
        val modeBounds=listOf(card.left,card.top,card.right,card.bottom)
        assertTrue(card.contentDescription.toString().contains("Music controls"))
        // Previous is not offered by the active session; next is.
        card.onKeyDown(android.view.KeyEvent.KEYCODE_DPAD_LEFT,android.view.KeyEvent(down,android.view.KeyEvent.KEYCODE_DPAD_LEFT))
        card.onKeyDown(android.view.KeyEvent.KEYCODE_DPAD_RIGHT,android.view.KeyEvent(down,android.view.KeyEvent.KEYCODE_DPAD_RIGHT))
        assertEquals(0,prev);assertEquals(1,next)
        assertTrue(card.exitMode())
        assertEquals(modeBounds,listOf(card.left,card.top,card.right,card.bottom))
        assertFalse(card.contentDescription.toString().contains("Music controls"))
        overlay.track(PlayingTrack("No actions","Artist",null,false,false))
        assertFalse(card.isFocusable)
        overlay.track(null)
        assertEquals(View.GONE,overlay.visibility)
        controller.pause().stop().destroy()
    }
}
