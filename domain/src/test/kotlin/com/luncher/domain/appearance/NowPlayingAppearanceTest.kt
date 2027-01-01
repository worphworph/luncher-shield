package com.luncher.domain.appearance

import org.junit.Assert.*
import org.junit.Test

class NowPlayingAppearanceTest {
    @Test fun disabledOrTooNarrowHasNoSlot() {
        assertNull(nowPlayingSlot(700,1f,NowPlayingAppearance()))
        assertNull(nowPlayingSlot(100,1f,NowPlayingAppearance(enabled=true)))
    }
    @Test fun allSlidersBoundedAtAllSizes() {
        for (available in listOf(130,220,300,700)) for (scale in listOf(75,100,150)) for (x in listOf(0,50,100)) for (y in listOf(0,50,100)) {
            val slot=nowPlayingSlot(available,1f,NowPlayingAppearance(true,x,y,scale))!!
            assertTrue(slot.width<=available)
            assertTrue(slot.left+slot.contentWidth==slot.width)
            assertTrue(slot.top in 0..16)
            if (x==0) assertEquals(0,slot.left)
            if (x==100) assertEquals(available,slot.width)
        }
        assertEquals(NowPlayingAppearance(true,0,100,150),NowPlayingAppearance(true,-9,999,1000).normalized())
    }
}
