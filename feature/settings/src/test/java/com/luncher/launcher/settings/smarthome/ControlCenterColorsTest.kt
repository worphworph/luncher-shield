package com.luncher.launcher.settings.smarthome

import org.junit.Assert.*
import org.junit.Test

class ControlCenterColorsTest {
    @Test fun normalFrameMovingFillAndTextAlphaAreIndependent() {
        val a=ControlCenterAppearance(accent=0xff123456.toInt(),focusOpacity=17,
            frameFocusColor=0xffabcdef.toInt(),moveFocusColor=0xfffefefe.toInt(),frameFocusOpacity=40,
            movingItemColor=0xff224466.toInt(),movingItemOpacity=60,textOpacity=30)
        assertEquals(0x66abcdef,a.framePaint(false))
        assertEquals(0x66fefefe,a.framePaint(true))
        assertEquals(0x99224466.toInt(),a.movingFillPaint())
        assertEquals(0x4c010203,a.textPaint(0xff010203.toInt()))
        val changed=a.copy(accent=0xff660000.toInt(),focusOpacity=0)
        assertEquals(a.framePaint(false),changed.framePaint(false))
        assertEquals(a.framePaint(true),changed.framePaint(true))
        assertEquals(a.movingFillPaint(),changed.movingFillPaint())
        val hidden=a.copy(frameFocusOpacity=0,movingItemOpacity=0,textOpacity=0)
        assertEquals(0,hidden.framePaint(false) ushr 24)
        assertEquals(0,hidden.framePaint(true) ushr 24)
        assertEquals(0,hidden.movingFillPaint() ushr 24)
        assertEquals(0,hidden.textPaint(0xffffffff.toInt()) ushr 24)
        assertEquals(17,hidden.focusOpacity)
    }
    @Test fun iconAlphaIsIndependentOfDynamicStatusAndHdrRgb() {
        val profile=HomeProfile("Toggle",emptyList(),iconColor=0xff123456.toInt(),iconOpacity=25)
        val on=profile.iconPaint(0xff123456.toInt())
        val off=profile.iconPaint(0xff9e9e9e.toInt())
        assertEquals(0x3f123456,on)
        assertEquals(0x3f9e9e9e,off)
        assertEquals(on ushr 24,scalePanelRgb(on,50) ushr 24)
        assertEquals(off ushr 24,scalePanelRgb(off,50) ushr 24)
        assertEquals(0,profile.copy(iconOpacity=0).iconPaint(0xffffffff.toInt()) ushr 24)
        assertEquals(0xff123456.toInt(),profile.copy(iconOpacity=100).iconPaint(0xff123456.toInt()))
    }
}
