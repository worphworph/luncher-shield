package com.luncher.domain.appearance

import org.junit.Assert.*
import org.junit.Test

class NowPlayingAppearanceTest {
    @Test fun disabledOrEmptyViewportHasNoBounds() {
        assertNull(nowPlayingBounds(1920,1080,2f,NowPlayingAppearance()))
        assertNull(nowPlayingBounds(0,1080,2f,NowPlayingAppearance(true)))
    }
    @Test fun allControlsClampedWithoutReflow() {
        for((w,h) in listOf(480 to 270,1920 to 1080,3840 to 2160))for(scale in listOf(75,100,150))for(width in listOf(75,100,175))for(x in listOf(0,50,100))for(y in listOf(0,50,100)){
            val b=nowPlayingBounds(w,h,2f,NowPlayingAppearance(true,x,y,scale,width))!!
            assertTrue(b.width>0&&b.height>0)
            assertTrue(b.left>=0&&b.top>=0&&b.left+b.width<=w&&b.top+b.height<=h)
            if(x==100)assertEquals(w,b.left+b.width)
            if(y==100)assertEquals(h,b.top+b.height)
        }
    }
    @Test fun defaultCompactUnderLogoIndependentWidthAndOpacity(){
        val c=NowPlayingAppearance(enabled=true)
        val b=nowPlayingBounds(3840,2160,4f,c)!!
        assertTrue(b.left/3 in 55..75)
        assertTrue(b.top/3 in 140..165)
        assertTrue(b.width/3 in 230..260)
        val wide=nowPlayingBounds(3840,2160,4f,c.copy(width=150))!!
        assertTrue(wide.width>b.width);assertEquals(b.height,wide.height)
        assertEquals(b,nowPlayingBounds(3840,2160,4f,c.copy(opacity=0)))
        assertFalse(c.visualizer)
    }
}
