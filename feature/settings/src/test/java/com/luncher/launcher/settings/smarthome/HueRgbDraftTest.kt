package com.luncher.launcher.settings.smarthome

import android.graphics.Color
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class HueRgbDraftTest {
    @Test fun exactInitialAndPresetRgbNeverRoundTripUnlessEdited() {
        val colors=intArrayOf(0xff18212b.toInt(),0xffb1e6e4.toInt(),0xff123456.toInt(),0xffabcdef.toInt(),0xff000000.toInt(),0xffffffff.toInt())
        for(color in colors) {
            val d=HueRgbDraft(color,0xff000000.toInt())
            assertEquals(color,d.selectedColor);assertEquals(color,d.rgb)
            val hsv=FloatArray(3);Color.colorToHSV(color,hsv);assertEquals(hsv[0].toInt(),d.hue)
        }
        val d=HueRgbDraft(null,0xffabcdef.toInt())
        assertNull(d.selectedColor);assertEquals(0xffabcdef.toInt(),d.rgb)
        d.setPreset(0xffa9d7ce.toInt());assertEquals(0xffa9d7ce.toInt(),d.selectedColor)
        d.setPreset(null);assertNull(d.selectedColor);assertEquals(0xffabcdef.toInt(),d.rgb)
    }

    @Test fun hueChangesPreserveUnroundedSaturationValueAndReturnToExactAnchor() {
        val original=0xff537ca9.toInt()
        val d=HueRgbDraft(original,Color.WHITE)
        val anchor=d.hue
        val hsv=FloatArray(3);Color.colorToHSV(original,hsv)
        repeat(10) {
            for(degree in listOf(0,5,83,120,217,310,359)) {
                d.setHue(degree)
                val expected=if(degree==anchor) original else Color.HSVToColor(floatArrayOf(degree.toFloat(),hsv[1],hsv[2]))
                assertEquals(degree,d.hue)
                assertEquals(expected,d.rgb)
            }
        }
        d.setHue(anchor);assertEquals(original,d.rgb)
    }

    @Test fun rgbEditsStayExactAndRefreshHueWithoutBackConversion() {
        val d=HueRgbDraft(0xff234567.toInt(),Color.WHITE)
        d.setChannel(0,1);assertEquals(0xff014567.toInt(),d.rgb)
        d.setChannel(1,254);assertEquals(0xff01fe67.toInt(),d.rgb)
        d.setChannel(2,123);assertEquals(0xff01fe7b.toInt(),d.rgb)
        val hsv=FloatArray(3);Color.colorToHSV(d.rgb,hsv);assertEquals(hsv[0].toInt(),d.hue)
        val exact=d.rgb;val anchor=d.hue
        d.setHue(50);assertEquals(Color.HSVToColor(floatArrayOf(50f,hsv[1],hsv[2])),d.rgb)
        d.setHue(anchor);assertEquals(exact,d.rgb)
    }

    @Test fun achromaticHueDoesNotInventSaturationAndOpacityIsIndependent() {
        val gray=0xff757575.toInt()
        val d=HueRgbDraft(gray,Color.WHITE)
        d.setHue(315);assertEquals(gray,d.rgb);assertEquals(315,d.hue)
        d.setChannel(2,150);val hsv=FloatArray(3);Color.colorToHSV(d.rgb,hsv)
        assertEquals(hsv[0].toInt(),d.hue)
        val original=ControlCenterAppearance(focusOpacity=30,textOpacity=45,frameFocusOpacity=20,
            movingItemOpacity=70,panelBorderOpacity=80,rightEdgeOpacity=15)
        val edited=original.copy(accent=d.rgb)
        assertEquals(original.copy(accent=edited.accent),edited)
        assertEquals(30,edited.focusOpacity);assertEquals(45,edited.textOpacity)
        assertEquals(20,edited.frameFocusOpacity);assertEquals(70,edited.movingItemOpacity)
        assertEquals(80,edited.panelBorderOpacity);assertEquals(15,edited.rightEdgeOpacity)
        val icon=HomeProfile("Shortcut",emptyList(),iconOpacity=25)
        assertEquals(25,icon.copy(iconColor=d.rgb).iconOpacity)
    }
}
