package com.luncher.launcher.settings.smarthome

import org.junit.Assert.*
import org.junit.Test

class PlaybackSessionPreflightTest {
    private fun reading(mode:PanelPlaybackMode,verified:Boolean=true)=LocalPlaybackBrightness.Reading(mode,verified)
    @Test fun stableUniqueSessionCanOpenWithoutAnotherSnapshot() {
        val cache=PlaybackModeCache(1000)
        assertNull(cache.stamp())
        assertTrue(cache.select("film"))
        val stamp=checkNotNull(cache.stamp())
        assertNull(cache.cached(100))
        cache.remember(stamp,reading(PanelPlaybackMode.DOLBY_VISION),100)
        assertEquals(PanelPlaybackMode.DOLBY_VISION,cache.cached(101))
        assertFalse(cache.select("film"))
        assertEquals(stamp,cache.stamp())
        assertEquals(PanelPlaybackMode.DOLBY_VISION,cache.cached(800))
        assertNull(cache.cached(1101))
        cache.remember(stamp,reading(PanelPlaybackMode.DOLBY_VISION),1102)
        assertEquals(PanelPlaybackMode.DOLBY_VISION,cache.cached(1103))
    }
    @Test fun metadataDisplayOrStateChangeRevokesOldResultEvenWhileOpening() {
        val cache=PlaybackModeCache()
        cache.select("film")
        val first=checkNotNull(cache.stamp())
        cache.remember(first,reading(PanelPlaybackMode.DOLBY_VISION),100)
        cache.invalidate()
        assertNull(cache.cached(101))
        cache.remember(first,reading(PanelPlaybackMode.DOLBY_VISION),102)
        assertNull(cache.cached(103))
        val second=checkNotNull(cache.stamp())
        assertNotEquals(first,second)
        cache.remember(second,reading(PanelPlaybackMode.HDR10),104)
        assertEquals(PanelPlaybackMode.HDR10,cache.cached(105))
        cache.select(null)
        assertNull(cache.stamp());assertNull(cache.cached(106))
        cache.remember(second,reading(PanelPlaybackMode.HDR10),107)
        assertNull(cache.cached(108))
        cache.select("replacement")
        val new=checkNotNull(cache.stamp())
        cache.remember(new,reading(PanelPlaybackMode.SDR),109)
        assertEquals(PanelPlaybackMode.SDR,cache.cached(110))
    }
    @Test fun ambiguousUnknownOrUnverifiedVideoNeverBecomesCachedProof() {
        val cache=PlaybackModeCache()
        cache.select("film")
        val stamp=checkNotNull(cache.stamp())
        cache.remember(stamp,reading(PanelPlaybackMode.HDR10,false),1)
        assertNull(cache.cached(2))
        cache.remember(stamp,reading(PanelPlaybackMode.UNKNOWN),3)
        assertNull(cache.cached(4))
        cache.remember(stamp,reading(PanelPlaybackMode.HDR10),5)
        assertEquals(PanelPlaybackMode.HDR10,cache.cached(6))
        cache.remember(stamp,reading(PanelPlaybackMode.UNKNOWN),7)
        assertNull(cache.cached(8))
    }
    @Test fun filmCadenceGetsMorePresentedFramesWithoutChangingTvRefresh() {
        for(rate in listOf(23.976f,24f,25f)) {
            val duration=panelSlideDuration(rate)
            assertEquals(360L,duration)
            assertTrue(duration*rate/1000f in 8f..10f)
        }
        for(rate in listOf(50f,59.94f,60f,0f,Float.NaN)) assertEquals(160L,panelSlideDuration(rate))
    }
}
