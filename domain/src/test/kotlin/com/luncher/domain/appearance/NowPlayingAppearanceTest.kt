package com.luncher.domain.appearance

import org.junit.Assert.*
import org.junit.Test

class NowPlayingAppearanceTest {
    @Test fun disabledOrEmptyViewportHasNoBounds() {
        assertNull(nowPlayingBounds(1920,1080,2f,NowPlayingAppearance()))
        assertNull(nowPlayingBounds(0,1080,2f,NowPlayingAppearance(true)))
    }
    @Test fun allControlsClampedWithoutReflow() {
        for((w,h) in listOf(480 to 270,1920 to 1080,3840 to 2160))for(scale in listOf(75,100,150))for(width in listOf(85,100,200))for(x in listOf(0,200,400))for(y in listOf(0,200,400)){
            val b=nowPlayingBounds(w,h,2f,NowPlayingAppearance(true,x,y,scale,width))!!
            assertTrue(b.width>0&&b.height>0)
            assertTrue(b.left>=0&&b.top>=0&&b.left+b.width<=w&&b.top+b.height<=h)
            if(x==400)assertEquals(w,b.left+b.width)
            if(y==400)assertEquals(h,b.top+b.height)
        }
    }
    @Test fun approvedReferenceAndQuarterPercentTravel(){
        val c=NowPlayingAppearance(enabled=true)
        val b=nowPlayingBounds(1280,720,1f,c)!!
        assertEquals(288,b.width);assertEquals(134,b.height)
        assertEquals(64,b.left);assertEquals(149,b.top)
        val wide=nowPlayingBounds(1280,720,1f,c.copy(width=200))!!
        assertEquals(2*b.width,wide.width);assertEquals(b.height,wide.height)
        // Renderer derives art/control unit only from height: independent width extends only the middle.
        assertEquals(b.height/134f,wide.height/134f)
        assertEquals(b,nowPlayingBounds(1280,720,1f,c.copy(opacity=0,mainOpacity=50)))
        val a=nowPlayingBounds(3840,2160,4f,c)!!
        val step=nowPlayingBounds(3840,2160,4f,c.copy(x=c.x+1,y=c.y+1))!!
        assertTrue(step.left-a.left in 7..8)
        assertTrue(step.top-a.top in 4..5)
        assertFalse(c.visualizer)
        assertEquals(14,c.focusOpacity)
        assertEquals(19,c.cornerRadius)
        assertEquals(0xffb0b0b0.toInt(),c.focusColor)
        val changed=c.copy(focusOpacity=100,focusColor=0x123456,cornerRadius=30).normalized()
        assertEquals(0xff123456.toInt(),changed.focusColor)
        assertEquals(b,nowPlayingBounds(1280,720,1f,changed))
        assertEquals(0,c.copy(cornerRadius=-2).normalized().cornerRadius)
        assertEquals(30,c.copy(cornerRadius=99).normalized().cornerRadius)
        assertEquals(0,c.copy(focusOpacity=-1).normalized().focusOpacity)
        assertEquals(85,c.copy(width=1).normalized().width)
        assertEquals(200,c.copy(width=999).normalized().width)
    }
}
