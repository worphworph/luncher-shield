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
}
