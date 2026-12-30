package com.luncher.launcher.settings.smarthome

import org.junit.Assert.*
import org.junit.Test

class AppearanceSampleTest {
    @Test fun sampleDraftOnlyChangesSelectedColorAndNeverMutatesBase() {
        val a=ControlCenterAppearance()
        val p=HomeProfile("Shortcut",emptyList(),iconColor=0xff456789.toInt(),iconOpacity=75)
        val color=0xff123456.toInt()
        assertEquals(a.copy(panel=color,opacity=40),SampleColorRole.PANEL.sample(a,color,40,null,p).appearance)
        assertEquals(a.copy(panelBorderColor=color,panelBorderOpacity=40,rightEdgeOpacity=25),
            SampleColorRole.BORDER.sample(a,color,40,25,p).appearance)
        assertEquals(a.copy(surface=color,surfaceOpacity=40),SampleColorRole.SURFACE.sample(a,color,40,null,p).appearance)
        val focus=SampleColorRole.FOCUS.sample(a,color,40,null,p)
        assertEquals(a.copy(accent=color,focusOpacity=40),focus.appearance);assertEquals(SampleState.FOCUS,focus.state)
        assertEquals(a.copy(frameFocusColor=color,moveFocusColor=color,frameFocusOpacity=40),
            SampleColorRole.FRAME.sample(a,color,40,null,p).appearance)
        val moving=SampleColorRole.MOVING.sample(a,color,40,null,p)
        assertEquals(a.copy(movingItemColor=color,movingItemOpacity=40),moving.appearance);assertEquals(SampleState.MOVING,moving.state)
        assertEquals(a.copy(textColor=color,textOpacity=40),SampleColorRole.TEXT.sample(a,color,40,null,p).appearance)
        val icon=SampleColorRole.ICON.sample(a,color,40,null,p)
        assertEquals(a,icon.appearance);assertEquals(p.copy(iconColor=color,iconOpacity=40),icon.profile)
        assertEquals(ControlCenterAppearance(),a)
        assertEquals(75,p.iconOpacity)
    }
    @Test fun legacyDefaultsAndOpacityOnlyFramePreviewMatchSaveSemantics() {
        val a=ControlCenterAppearance(frameFocusColor=0xff123456.toInt(),moveFocusColor=0xffcccccc.toInt())
        val p=HomeProfile("Shortcut",emptyList())
        val frame=SampleColorRole.FRAME.sample(a,a.frameFocusColor,20,null,p).appearance
        assertEquals(a.moveFocusColor,frame.moveFocusColor)
        assertEquals(20,frame.frameFocusOpacity)
        val legacy=SampleColorRole.BORDER.sample(a,null,27,0,p).appearance
        assertNull(legacy.panelBorderColor)
        assertEquals(0,legacy.rightBorderPaint() ushr 24)
        assertEquals(0x456a7b8d,legacy.separatorPaint())
    }
    @Test fun sharedMixKeepsExactOriginalGradientChannelTruncation() {
        val a=0xff242b36.toInt();val b=0xffb1e6e4.toInt()
        fun old(f:Float):Int {
            fun channel(shift:Int)=((((a ushr shift) and 255)*(1-f)+((b ushr shift) and 255)*f).toInt()) shl shift
            return 0xff000000.toInt() or channel(16) or channel(8) or channel(0)
        }
        for(f in listOf(0f,.12f,.17f,.24f,.25f,1f)) assertEquals(old(f),centerColorMix(a,b,f))
    }
}
