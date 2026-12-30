package com.luncher.launcher.settings.smarthome

import org.junit.Assert.*
import org.junit.Test

class PlaybackSessionPreflightTest {
    private fun reading(mode:PanelPlaybackMode,verified:Boolean=true)=LocalPlaybackBrightness.Reading(mode,verified)
    @Test fun stableUniqueSessionStillOpensWithoutSnapshotAfterManyMinutes() {
        val cache=PlaybackModeCache()
        assertNull(cache.stamp())
        assertTrue(cache.select("film"))
        val stamp=checkNotNull(cache.stamp())
        assertNull(cache.cached(1))
        cache.remember(stamp,reading(PanelPlaybackMode.DOLBY_VISION),1)
        repeat(10000) {assertEquals(PanelPlaybackMode.DOLBY_VISION,cache.cached(1))}
        assertFalse(cache.select("film"))
        assertEquals(stamp,cache.stamp())
        assertNull(cache.cached(2)) // atomic event before callback
        assertNull(cache.cached(null)) // pipe exited even without callback
    }
    @Test fun samePlayerSdrToDolbyAndHdrChangesRevokeOldProof() {
        val cache=PlaybackModeCache()
        cache.select("film")
        val first=checkNotNull(cache.stamp())
        cache.remember(first,reading(PanelPlaybackMode.SDR),1)
        assertEquals(PanelPlaybackMode.SDR,cache.cached(1))
        assertNull(cache.cached(2))
        cache.invalidate()
        cache.remember(first,reading(PanelPlaybackMode.SDR),2)
        assertNull(cache.cached(2))
        val second=checkNotNull(cache.stamp())
        assertNotEquals(first,second)
        cache.remember(second,reading(PanelPlaybackMode.DOLBY_VISION),2)
        assertEquals(PanelPlaybackMode.DOLBY_VISION,cache.cached(2))
        cache.invalidate()
        cache.remember(checkNotNull(cache.stamp()),reading(PanelPlaybackMode.HDR10),3)
        assertEquals(PanelPlaybackMode.HDR10,cache.cached(3))
        cache.select(null)
        assertNull(cache.stamp());assertNull(cache.cached(3))
        cache.remember(second,reading(PanelPlaybackMode.DOLBY_VISION),2)
        assertNull(cache.cached(2))
    }
    @Test fun ambiguousUnknownOrUnverifiedVideoNeverBecomesCachedProof() {
        val cache=PlaybackModeCache()
        cache.select("film")
        val stamp=checkNotNull(cache.stamp())
        cache.remember(stamp,reading(PanelPlaybackMode.HDR10,false),1)
        assertNull(cache.cached(1))
        cache.remember(stamp,reading(PanelPlaybackMode.UNKNOWN),2)
        assertNull(cache.cached(2))
        cache.remember(stamp,reading(PanelPlaybackMode.HDR10),3)
        assertEquals(PanelPlaybackMode.HDR10,cache.cached(3))
        cache.remember(stamp,reading(PanelPlaybackMode.UNKNOWN),4)
        assertNull(cache.cached(4))
    }
    @Test fun interactiveCacheRetainsNeutralUnknownAndCorroboratedKnownModeWithoutMediaSession() {
        val cache=PlaybackModeCache()
        cache.select("interactive")
        val start=checkNotNull(cache.stamp())
        cache.rememberSnapshot(start,reading(PanelPlaybackMode.UNKNOWN,false),1)
        repeat(10000) {assertEquals(PanelPlaybackMode.UNKNOWN,cache.cached(1))}
        assertNull(cache.cached(2))
        cache.invalidate() // foreground, display, decoder, or session transition
        cache.rememberSnapshot(start,reading(PanelPlaybackMode.DOLBY_VISION,false),2)
        assertNull(cache.cached(2))
        cache.rememberSnapshot(checkNotNull(cache.stamp()),reading(PanelPlaybackMode.DOLBY_VISION,false),2)
        assertEquals(PanelPlaybackMode.DOLBY_VISION,cache.cached(2))
        cache.invalidate()
        cache.rememberSnapshot(checkNotNull(cache.stamp()),reading(PanelPlaybackMode.HDR10,false),3)
        assertEquals(PanelPlaybackMode.HDR10,cache.cached(3))
        assertNull(cache.cached(null)) // stream disconnected
        cache.select(null) // screen off/disabled
        assertNull(cache.cached(3))
        cache.select("new interactive")
        assertNull(cache.cached(3))
    }
    @Test fun panelOpeningOnlySamplesCacheAndNeutralSettingsBypassIt() {
        var reads=0
        val neutral=ControlCenterAppearance()
        assertEquals(PanelPlaybackMode.UNKNOWN,neutral.openingPlaybackMode {reads++;error("neutral must not sample cache")})
        assertEquals(0,reads)
        val settings=ControlCenterAppearance(sdrBrightness=90,hdr10Brightness=40,dolbyBrightness=50)
        assertEquals(PanelPlaybackMode.UNKNOWN,settings.openingPlaybackMode {reads++;null})
        assertEquals(1,reads)
        val opened=settings.openingPlaybackMode {reads++;PanelPlaybackMode.DOLBY_VISION}
        assertEquals(50,settings.brightnessFor(opened))
        assertEquals(2,reads)
        val next=settings.openingPlaybackMode {reads++;PanelPlaybackMode.HDR10}
        assertEquals(40,settings.brightnessFor(next))
        assertEquals(50,settings.brightnessFor(opened)) // previous instance's value frozen
        assertEquals(100,settings.brightnessFor(settings.openingPlaybackMode {reads++;PanelPlaybackMode.UNKNOWN}))
        assertEquals(4,reads)
    }
    @Test fun onlyRelevantShieldLifecycleLinesInvalidate() {
        fun line(tag:String,message:String)="1798580000.123 3385 3385 I $tag: $message"
        for(message in listOf("HDR: Flip new SMPTE 2086 metadata","HDR: Flip new Luminance Level metadata","HDR: Clear cached SMPTE 2086 metadata"))
            assertTrue(PlaybackEventFilter.invalidates(line("hwcomposer",message),5836))
        assertTrue(PlaybackEventFilter.invalidates(line("OMXMaster","makeComponentInstance(OMX.Nvidia.DOVI.decode) in android.hardwar process"),5836))
        assertTrue(PlaybackEventFilter.invalidates(line("MediaCodec","[OMX.Nvidia.h264.decode] setting surface generation to 8666129"),5836))
        assertTrue(PlaybackEventFilter.invalidates(line("ACodec","Setting Dolby Vision Specific attributes to Video Decoder"),5836))
        assertTrue(PlaybackEventFilter.invalidates(line("ResourceManagerService","removeResource(pid 5836, clientId 123)"),5836))
        assertFalse(PlaybackEventFilter.invalidates(line("ResourceManagerService","removeResource(pid 12, clientId 123)"),5836))
        assertFalse(PlaybackEventFilter.invalidates(line("ResourceManagerService","removeResource(pid 12, clientId 123)"),null))
        assertTrue(PlaybackEventFilter.invalidates(line("ResourceManagerService","removeResource(pid 12, clientId 123)"),null,true))
        assertTrue(PlaybackEventFilter.invalidates(line("ResourceManagerService","addResource(pid 12, clientId 123, resources non-secure-codec/video-codec:[]:1)"),null))
        assertFalse(PlaybackEventFilter.invalidates(line("ResourceManagerService","addResource(pid 12, clientId 123, resources non-secure-codec/audio-codec:[]:1)"),null,true))
        assertFalse(PlaybackEventFilter.invalidates(line("hwcomposer","generic composition event"),5836))
        assertFalse(PlaybackEventFilter.invalidates(line("Other","HDR: Clear cached SMPTE 2086 metadata"),5836))
    }
    @Test fun onlyUniqueActivePlayingSessionOwnerMatchesVideo() {
        fun session(pid:Int,name:String,active:Boolean,state:Int)=sequenceOf(
            "    ownerPid=$pid, ownerUid=10000, userId=0","    package=$name",
            "    active=$active","    state=PlaybackState {state=$state, position=0}",
            "    metadata: never retain")
        val a=session(5836,"com.stremio.one",true,3)
        assertEquals(5836,playingSessionOwner(a,"com.stremio.one"))
        assertNull(playingSessionOwner(a,"com.other.app"))
        assertNull(playingSessionOwner(a+session(1234,"com.other.app",true,3),"com.stremio.one"))
        assertEquals(5836,playingSessionOwner(a+session(1234,"com.other.app",true,2),"com.stremio.one"))
        assertNull(playingSessionOwner(session(5836,"com.stremio.one",false,3),"com.stremio.one"))
    }
    @Test fun filmCadenceGetsMorePresentedFramesWithoutChangingTvRefresh() {
        for(rate in listOf(23.976f,24f,25f)) {
            val duration=panelSlideDuration(rate)
            assertEquals(360L,duration)
            assertTrue(duration*rate/1000f in 8.5f..9.1f)
        }
        for(rate in listOf(50f,59.94f,60f,0f,Float.NaN)) assertEquals(160L,panelSlideDuration(rate))
    }
}
