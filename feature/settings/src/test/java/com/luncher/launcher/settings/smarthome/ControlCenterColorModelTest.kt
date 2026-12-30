package com.luncher.launcher.settings.smarthome

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class ControlCenterColorModelTest {
    @Test fun oldColorsPreserveEffectiveNormalAndHeldStroke() {
        val old=JSONObject().put("accent",0xff113355.toInt()).put("focusOpacity",50).put("moveFocusColor",0xff336699.toInt())
        val a=ControlCenterAppearance.decode(old)
        assertEquals(0xff72879d.toInt(),a.frameFocusColor)
        assertEquals(0xff336699.toInt(),a.moveFocusColor)
        assertEquals(0xff113355.toInt(),a.movingItemColor)
        assertEquals(100,a.frameFocusOpacity);assertEquals(100,a.movingItemOpacity);assertEquals(100,a.textOpacity)
        assertEquals(ControlCenterAppearance(),ControlCenterAppearance.decode(JSONObject()))
    }
    @Test fun independentColorsAndAlphaRoundTrip() {
        val chosen=ControlCenterAppearance().copy(accent=0xff123456.toInt(),focusOpacity=25,
            frameFocusColor=0xff223344.toInt(),moveFocusColor=0xff223344.toInt(),frameFocusOpacity=0,
            movingItemColor=0xff556677.toInt(),movingItemOpacity=40,textColor=null,textOpacity=15)
        assertEquals(chosen,ControlCenterAppearance.decode(chosen.encode()))
        val clamped=ControlCenterAppearance.decode(JSONObject().put("frameFocusOpacity",999).put("movingItemOpacity",-3).put("textOpacity",17))
        assertEquals(100,clamped.frameFocusOpacity);assertEquals(0,clamped.movingItemOpacity);assertEquals(17,clamped.textOpacity)
    }
    @Test fun shortcutIconOpacityMigratesAndPersistsWithoutChangingRgb() {
        val p=HomeProfile("Example",listOf(HomeAction(ActionKind.TV_SCREEN_ON)),iconColor=0xff112233.toInt())
        val old=p.encode().apply { remove("iconOpacity") }
        assertEquals(100,HomeProfile.decode(old).iconOpacity)
        assertEquals(p.copy(iconOpacity=0),HomeProfile.decode(p.copy(iconOpacity=0).encode()))
        val adaptive=p.copy(iconColor=null,iconOpacity=40)
        assertEquals(adaptive,HomeProfile.decode(adaptive.encode()))
        assertEquals(100,HomeProfile.decode(p.encode().put("iconOpacity",101)).iconOpacity)
    }

    @Test fun commonBorderStyleMigratesLegacyAndRoundTripsRightEdge() {
        val legacy=ControlCenterAppearance.decode(JSONObject().put("opacity",55))
        assertNull(legacy.panelBorderColor)
        assertEquals(0,legacy.rightEdgeOpacity)
        assertEquals(27,legacy.panelBorderOpacity)
        val customized=legacy.copy(panelBorderColor=0xff13579b.toInt(),panelBorderOpacity=73,rightEdgeOpacity=42)
        assertEquals(customized,ControlCenterAppearance.decode(customized.encode()))
        val clamped=ControlCenterAppearance.decode(JSONObject().put("panelBorderColor",0x0013579b)
            .put("panelBorderOpacity",-5).put("rightEdgeOpacity",150))
        assertEquals(0xff13579b.toInt(),clamped.panelBorderColor)
        assertEquals(0,clamped.panelBorderOpacity);assertEquals(100,clamped.rightEdgeOpacity)
        assertNull(ControlCenterAppearance().panelBorderColor)
        assertEquals(0,ControlCenterAppearance().rightEdgeOpacity)
    }
}
