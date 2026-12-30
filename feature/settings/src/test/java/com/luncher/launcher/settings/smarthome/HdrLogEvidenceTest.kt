package com.luncher.launcher.settings.smarthome

import org.junit.Assert.assertEquals
import org.junit.Test

class HdrLogEvidenceTest {
    private val now=1798588800000L
    private fun e(age:Long,pid:Int,tag:String,event:String):String {
        val at=now-age
        return "${at/1000}.${(at%1000).toString().padStart(3,'0')} $pid 100 I $tag: $event"
    }
    private fun flip(age:Long,pid:Int=3389)=e(age,pid,"hwcomposer","HDR: Flip new SMPTE 2086 metadata")
    private fun clear(age:Long,pid:Int=3389)=e(age,pid,"hwcomposer","HDR: Clear cached SMPTE 2086 metadata")
    private fun dv(age:Long)=listOf(
        e(age+108,3597,"OMXMaster","makeComponentInstance(OMX.Nvidia.DOVI.decode) in android.hardwar process"),
        e(age+8,8463,"MediaCodec","[OMX.Nvidia.DOVI.decode] setting surface generation to 8666129"),
        e(age,8463,"ACodec","Setting Dolby Vision Specific attributes to Video Decoder"))
    private fun classify(vararg entries:String)=HdrLogEvidence.classify(entries.asSequence(),now)
    @Test fun hdrFlipThenClearDoesNotClaimSdrOrDv() {
        assertEquals(HdrEvidence.HDR10_METADATA_RECENT,classify(clear(100),flip(99)))
        assertEquals(HdrEvidence.HDR10_METADATA_CLEARED,classify(clear(100),flip(99),e(98,3389,"hwcomposer","HDR: Flip new Luminance Level metadata"),clear(93)))
    }
    @Test fun staleRotatedMissingAndFutureEventsStayUnknown() {
        assertEquals(HdrEvidence.UNKNOWN,classify())
        assertEquals(HdrEvidence.UNKNOWN,classify(flip(31_000)))
        assertEquals(HdrEvidence.UNKNOWN,classify(flip(-100)))
        assertEquals(HdrEvidence.UNKNOWN,classify(e(100,1,"other","HDR: Flip new SMPTE 2086 metadata")))
        assertEquals(HdrEvidence.UNKNOWN,classify(*dv(31_000).toTypedArray()))
        assertEquals(HdrEvidence.UNKNOWN,classify(dv(100).last()))
    }
    @Test fun dvTripletIsDecoderEvidenceOnlyAndRemovalInvalidates() {
        assertEquals(HdrEvidence.DOLBY_DECODER_RECENT,classify(*dv(100).toTypedArray()))
        assertEquals(HdrEvidence.UNKNOWN,classify(*(dv(100)+e(50,1000,"ResourceManagerService","removeResource(pid 8463, clientId 167494042192)")).toTypedArray()))
        assertEquals(HdrEvidence.DOLBY_DECODER_RECENT,classify(*(dv(100)+e(50,1000,"ResourceManagerService","removeResource(pid 1002, clientId 167494042192)")).toTypedArray()))
        assertEquals(HdrEvidence.UNKNOWN,classify(*(dv(100).dropLast(1)+e(100,9001,"ACodec","Setting Dolby Vision Specific attributes to Video Decoder")).toTypedArray()))
    }
    @Test fun contradictoryOrOutOfOrderEvidenceRemainsUnknown() {
        assertEquals(HdrEvidence.UNKNOWN,classify(*(dv(100)+flip(50)).toTypedArray()))
        assertEquals(HdrEvidence.UNKNOWN,classify(*(dv(100)+clear(50)).toTypedArray()))
        assertEquals(HdrEvidence.UNKNOWN,classify(flip(200),clear(100,4000)))
        assertEquals(HdrEvidence.UNKNOWN,classify(clear(100),flip(200)))
    }
    @Test fun activeResourceMustMatchExactRetainedDolbyClient() {
        val start=now-100
        val date=java.text.SimpleDateFormat("MM-dd HH:mm:ss",java.util.Locale.US).format(java.util.Date(start))
        fun dump(id:Long=167494004560,extra:String="",eventId:Long=167494004560):ActiveVideoSnapshot? =
            ActivePlaybackEvidence.parseResources("""
                ResourceManagerService: 0x1
                 Policies:
                 Processes:
                  Pid: 8463
                   Client:
                    Id: $id
                    Name: video
                    Resources:
                     non-secure-codec/video-codec:[]:1
                     battery/video-codec:[]:1
                $extra
                 Events logs (most recent at top):
                  $date addResource(pid 8463, clientId $eventId, resources non-secure-codec/video-codec:[]:1 )
            """.trimIndent().lineSequence(),now)
        val snapshot=HdrLogEvidence.inspect(dv(100).asSequence(),now,6L*60*60*1000)
        val active=checkNotNull(dump())
        assertEquals(1,active.clients.size)
        assertEquals(true,ActivePlaybackEvidence.corroboratesDolby(snapshot,active))
        assertEquals(PanelPlaybackMode.DOLBY_VISION,corroboratedPlaybackMode(snapshot,true,active,false))
        assertEquals(false,ActivePlaybackEvidence.corroboratesDolby(snapshot,checkNotNull(dump(eventId=123))))
        val second="Pid: 1111\\nClient:\\nId: 888\\nResources:\\nsecure-codec/video-codec:[]:1".replace("\\n","\n")
        assertEquals(false,ActivePlaybackEvidence.corroboratesDolby(snapshot,checkNotNull(dump(extra=second))))
        assertEquals(PanelPlaybackMode.UNKNOWN,corroboratedPlaybackMode(snapshot,true,null,false))
        assertEquals(null,ActivePlaybackEvidence.parseResources(sequenceOf("Permission Denial"),now))
    }
    @Test fun ownHomeWithNoVideoCanUseSdrButNotOtherAppsOrConflict() {
        val inactive=checkNotNull(ActivePlaybackEvidence.parseResources(sequenceOf("ResourceManagerService: 0x1","Processes:","Pid: 8463","Events logs (most recent at top):"),now))
        val own="mResumedActivity: ActivityRecord{abc u0 com.luncher.launcher.shield/com.luncher.launcher.home.HomeActivity t1}"
        val other="mResumedActivity: ActivityRecord{def u0 com.other/.MainActivity t2}"
        assertEquals(true,ActivePlaybackEvidence.knownOwnHome(sequenceOf(own),"com.luncher.launcher.shield"))
        assertEquals(false,ActivePlaybackEvidence.knownOwnHome(sequenceOf(other),"com.luncher.launcher.shield"))
        assertEquals(PanelPlaybackMode.SDR,corroboratedPlaybackMode(HdrSnapshot(HdrEvidence.HDR10_METADATA_CLEARED),true,inactive,true))
        assertEquals(PanelPlaybackMode.UNKNOWN,corroboratedPlaybackMode(HdrSnapshot(HdrEvidence.HDR10_METADATA_CLEARED),true,inactive,false))
        assertEquals(PanelPlaybackMode.UNKNOWN,corroboratedPlaybackMode(HdrSnapshot(HdrEvidence.HDR10_METADATA_RECENT,composerAgeMs=200),true,inactive,true))
        assertEquals(PanelPlaybackMode.UNKNOWN,corroboratedPlaybackMode(HdrSnapshot(HdrEvidence.UNKNOWN,contradictory=true),true,inactive,true))
    }
    @Test fun retainedHdrFlipMatchesCurrentClientWithoutArbitraryThirtySecondExpiry() {
        val current=ActiveVideoClient(9001,42,1)
        val allocation=VideoResourceEvent(9001,42,now-125_000)
        val active=ActiveVideoSnapshot(listOf(current),false,listOf(allocation))
        val snapshot=HdrLogEvidence.inspect(sequenceOf(flip(120_000)),now,6L*60*60*1000)
        assertEquals(HdrEvidence.HDR10_METADATA_RECENT,snapshot.composerEvidence)
        assertEquals(120_000L,snapshot.composerAgeMs)
        assertEquals(PanelPlaybackMode.HDR10,corroboratedPlaybackMode(snapshot,true,active,false))
        val later=HdrLogEvidence.inspect(sequenceOf(flip(120_000),clear(100)),now,6L*60*60*1000)
        assertEquals(PanelPlaybackMode.UNKNOWN,corroboratedPlaybackMode(later,true,active,false))
        assertEquals(PanelPlaybackMode.UNKNOWN,corroboratedPlaybackMode(snapshot,true,null,false))
        assertEquals(PanelPlaybackMode.UNKNOWN,corroboratedPlaybackMode(snapshot,true,active.copy(events=emptyList()),false))
        assertEquals(PanelPlaybackMode.UNKNOWN,corroboratedPlaybackMode(snapshot,true,
            active.copy(events=listOf(VideoResourceEvent(9001,42,now-110_000))),false))
        assertEquals(PanelPlaybackMode.UNKNOWN,corroboratedPlaybackMode(snapshot,true,
            active.copy(events=active.events+VideoResourceEvent(9999,11,now-110_000)),false))
        assertEquals(PanelPlaybackMode.UNKNOWN,corroboratedPlaybackMode(snapshot,true,
            active.copy(clients=active.clients+ActiveVideoClient(9999,11,1)),false))
        val rotated=HdrLogEvidence.inspect(emptySequence(),now,6L*60*60*1000)
        assertEquals(PanelPlaybackMode.UNKNOWN,corroboratedPlaybackMode(rotated,true,active,false))
    }
    @Test fun staleDecoderConflictResolvedOnlyByUniqueCurrentAllocation() {
        val oldDv=dv(180_000)
        val currentHdr=ActiveVideoSnapshot(listOf(ActiveVideoClient(9001,42,1)),false,
            listOf(VideoResourceEvent(8463,11,now-180_000),VideoResourceEvent(9001,42,now-125_000)))
        val hdr=HdrLogEvidence.inspect((oldDv+flip(120_000)).asSequence(),now,6L*60*60*1000)
        assertEquals(true,hdr.contradictory);assertEquals(false,hdr.invalidLog)
        assertEquals(PanelPlaybackMode.HDR10,corroboratedPlaybackMode(hdr,true,currentHdr,false))
        val currentDv=ActiveVideoSnapshot(listOf(ActiveVideoClient(8463,11,1)),false,
            listOf(VideoResourceEvent(9001,42,now-125_000),VideoResourceEvent(8463,11,now-50_000)))
        val dvAfterHdr=HdrLogEvidence.inspect((listOf(flip(120_000))+dv(50_000)).asSequence(),now,6L*60*60*1000)
        assertEquals(PanelPlaybackMode.DOLBY_VISION,corroboratedPlaybackMode(dvAfterHdr,true,currentDv,false))
        val genuineConflict=HdrLogEvidence.inspect((dv(50_000)+flip(40_000)).asSequence(),now,6L*60*60*1000)
        assertEquals(PanelPlaybackMode.UNKNOWN,corroboratedPlaybackMode(genuineConflict,true,currentDv,false))
        val cleared=HdrLogEvidence.inspect((oldDv+flip(120_000)+clear(100)).asSequence(),now,6L*60*60*1000)
        assertEquals(PanelPlaybackMode.UNKNOWN,corroboratedPlaybackMode(cleared,true,currentHdr,false))
    }
    @Test fun observedLuminanceOnlyStartRequiresActiveClientAndDefersToMatchedDolbyDecoder() {
        // Real Shield observation: client allocation precedes sole luminance Flip by ~3.3s.
        val luminance=e(20_000,3385,"hwcomposer","HDR: Flip new Luminance Level metadata")
        val active=ActiveVideoSnapshot(listOf(ActiveVideoClient(5836,156869127008,1)),false,
            listOf(VideoResourceEvent(5836,156869127008,now-23_319)))
        val snapshot=HdrLogEvidence.inspect(sequenceOf(luminance),now,6L*60*60*1000)
        assertEquals(HdrComposerMarker.LUMINANCE,snapshot.composerMarker)
        assertEquals(PanelPlaybackMode.HDR10,corroboratedPlaybackMode(snapshot,true,active,false))
        assertEquals(PanelPlaybackMode.UNKNOWN,corroboratedPlaybackMode(snapshot,true,active.copy(events=emptyList()),false))
        assertEquals(PanelPlaybackMode.UNKNOWN,corroboratedPlaybackMode(snapshot,true,null,false))
        val stopped=HdrLogEvidence.inspect(sequenceOf(luminance,clear(100,3385),flip(98,3385),
            e(97,3385,"hwcomposer","HDR: Flip new Luminance Level metadata"),clear(90,3385)),now,6L*60*60*1000)
        assertEquals(PanelPlaybackMode.UNKNOWN,corroboratedPlaybackMode(stopped,true,active,false))
        val activeDv=ActiveVideoSnapshot(listOf(ActiveVideoClient(8463,11,1)),false,
            listOf(VideoResourceEvent(8463,11,now-25_000)))
        val dvWithLuminance=HdrLogEvidence.inspect((dv(25_000)+luminance).asSequence(),now,6L*60*60*1000)
        assertEquals(PanelPlaybackMode.DOLBY_VISION,corroboratedPlaybackMode(dvWithLuminance,true,activeDv,false))
    }
}
