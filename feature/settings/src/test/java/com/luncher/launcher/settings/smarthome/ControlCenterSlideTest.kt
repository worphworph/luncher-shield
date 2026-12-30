package com.luncher.launcher.settings.smarthome

import org.junit.Assert.*
import org.junit.Test

class ControlCenterSlideTest {
    @Test fun adaptiveDurationIsTheSameForBothDirectionsAndPartialTravel() {
        for(hz in listOf(23.976f,24f,25f,25.5f)) {
            assertEquals(334L,panelSlideTravelDuration(hz,0f,1f))
            assertEquals(334L,panelSlideTravelDuration(hz,1f,0f))
            assertEquals(84L,panelSlideTravelDuration(hz,.25f,0f))
            assertEquals(251L,panelSlideTravelDuration(hz,.25f,1f))
        }
        assertEquals(160L,panelSlideTravelDuration(60f,0f,1f))
        assertEquals(160L,panelSlideTravelDuration(60f,1f,0f))
        assertEquals(40L,panelSlideTravelDuration(60f,.25f,0f))
        assertEquals(120L,panelSlideTravelDuration(60f,.25f,1f))
    }

    @Test fun curveIsContinuousMonotonicAndExactlyReversible() {
        val width=387f
        assertEquals(width,panelSlideOffset(width,0f),0f)
        assertEquals(0f,panelSlideOffset(width,1f),0f)
        assertEquals(width/2f,panelSlideOffset(width,.5f),.001f)
        var previous=width
        for(step in 0..100) {
            val progress=step/100f
            val current=panelSlideOffset(width,progress)
            assertTrue(current<=previous+.001f)
            assertEquals(width,current+panelSlideOffset(width,1f-progress),.001f)
            previous=current
        }
    }
}
