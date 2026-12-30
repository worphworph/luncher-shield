package com.luncher.launcher.settings.smarthome

import org.junit.Assert.*
import org.junit.Test

class PanelBrightnessDraftTest {
    @Test fun existingRangesAndDefaultsAreUnchanged() {
        val a=ControlCenterAppearance()
        val draft=PanelBrightnessDraft(a)
        assertEquals(10,PanelBrightnessDraft.MIN)
        assertEquals(200,PanelBrightnessDraft.MAX)
        assertEquals(5,PanelBrightnessDraft.STEP)
        assertEquals(38,PanelBrightnessDraft.STEPS)
        repeat(3) {assertEquals(100,draft[it]);assertEquals(18,draft.progress(it))}
        assertEquals(a,draft.applyTo(a))
    }
    @Test fun independentSlidersCommitOnceAndKeepOtherAppearance() {
        val a=ControlCenterAppearance(sdrBrightness=45,hdr10Brightness=115,dolbyBrightness=65,focusOpacity=33)
        val draft=PanelBrightnessDraft(a)
        draft.setProgress(0,0);draft.setProgress(1,38);draft.setProgress(2,11)
        assertEquals(45,a.sdrBrightness);assertEquals(115,a.hdr10Brightness);assertEquals(65,a.dolbyBrightness)
        val applied=draft.applyTo(a)
        assertEquals(10,applied.sdrBrightness);assertEquals(200,applied.hdr10Brightness);assertEquals(65,applied.dolbyBrightness)
        assertEquals(33,applied.focusOpacity)
        assertEquals(10,applied.brightnessFor(PanelPlaybackMode.SDR))
        assertEquals(200,applied.brightnessFor(PanelPlaybackMode.HDR10))
        assertEquals(65,applied.brightnessFor(PanelPlaybackMode.DOLBY_VISION))
        assertEquals(100,applied.brightnessFor(PanelPlaybackMode.UNKNOWN))
    }
    @Test fun unopenedOrUntouchedValuesStayExactEvenOffGridAndLatestStateWins() {
        val a=ControlCenterAppearance(sdrBrightness=91,hdr10Brightness=103,dolbyBrightness=70)
        val draft=PanelBrightnessDraft(a)
        assertEquals(a,draft.applyTo(a))
        draft.setProgress(2,99)
        val latest=a.copy(sdrBrightness=97,opacity=44)
        val result=draft.applyTo(latest)
        assertEquals(97,result.sdrBrightness);assertEquals(103,result.hdr10Brightness);assertEquals(200,result.dolbyBrightness)
        assertEquals(44,result.opacity)
    }
}
