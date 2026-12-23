package com.luncher.domain.appearance

import org.junit.Test
import org.junit.Assert.*

class AdaptivePaletteTest {
    @Test fun `green cactus survives a black background and white pot`() {
        val sample = IntArray(64*64) { 0xff000000.toInt() }
        for (y in 12..49) for (x in 48..57) sample[y*64+x]=0xff2c903e.toInt()
        for (y in 50..59) for (x in 46..59) sample[y*64+x]=0xffeeeeee.toInt()
        val color = wallpaperAccent(sample)!!
        assertTrue((color ushr 8 and 255) > (color ushr 16 and 255))
        assertTrue((color ushr 8 and 255) > (color and 255))
    }
    @Test fun `neutral and tiny isolated noise have no accent`() {
        val neutral=IntArray(64*64){if(it%2==0) 0xff000000.toInt() else 0xffeeeeee.toInt()}
        neutral[0]=0xffff0000.toInt()
        assertNull(wallpaperAccent(neutral))
    }
    @Test fun `transition endpoints are exact`() {
        val a=0xff00ff00.toInt(); val b=0xff0000ff.toInt()
        assertEquals(a,mixThemeColor(a,b,0f))
        assertEquals(b,mixThemeColor(a,b,1f))
        assertEquals(0xff008080.toInt(),mixThemeColor(a,b,.5f))
    }
}
