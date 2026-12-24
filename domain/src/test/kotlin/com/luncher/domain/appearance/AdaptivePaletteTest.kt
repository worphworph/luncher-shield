package com.luncher.domain.appearance

import org.junit.Test
import org.junit.Assert.*

class AdaptivePaletteTest {
    private fun rgb(r:Int,g:Int,b:Int)=0xff000000.toInt() or (r shl 16) or (g shl 8) or b
    private fun stripe(vararg bands:Pair<Int,Int>):IntArray =
        bands.flatMap { (count,color) -> List(count){color} }.toIntArray()
    private fun assertNear(expected:Int,actual:Int?,tolerance:Int=2) {
        assertNotNull(actual)
        for(shift in intArrayOf(16,8,0)) {
            assertTrue("expected ${expected.toUInt().toString(16)}, got ${actual!!.toUInt().toString(16)}",
                kotlin.math.abs((expected ushr shift and 255)-(actual ushr shift and 255))<=tolerance)
        }
    }

    @Test fun `unblurred red area defeats narrow blue RGB bins on TizenTube-like sample`() {
        val sample=stripe(524 to rgb(112,45,48),335 to rgb(28,36,66),141 to rgb(20,20,20))
        assertNear(0xffa64347.toInt(),artworkAccent(sample,100,10))
    }

    @Test fun `cactus-like image below fifteen percent chromatic support is light gray`() {
        val sample=stripe(850 to rgb(0,0,0),65 to rgb(240,240,240),85 to rgb(30,145,60))
        assertEquals(NEUTRAL_ARTWORK_ACCENT,artworkAccent(sample,100,10))
        assertEquals(NEUTRAL_ARTWORK_ACCENT,artworkAccent(IntArray(1000){rgb(8,0,8)},100,10))
        assertEquals(NEUTRAL_ARTWORK_ACCENT,artworkAccent(IntArray(1000){rgb(110,108,112)},100,10))
        assertEquals(NEUTRAL_ARTWORK_ACCENT,artworkAccent(IntArray(1000){rgb(255,255,255)},100,10))
        assertEquals(NEUTRAL_ARTWORK_ACCENT,artworkAccent(IntArray(1000){rgb(0,0,0)},100,10))
        assertNull(artworkAccent(IntArray(1000),100,10))
    }

    @Test fun `bulbs and collage retain meaningful visible hues despite neutral majority`() {
        val bulbs=stripe(615 to rgb(20,20,20),196 to rgb(100,54,34),189 to rgb(30,45,80))
        assertNear(0xffa65a38.toInt(),artworkAccent(bulbs,100,10))
        val collage=stripe(571 to rgb(20,20,20),287 to rgb(110,72,54),142 to rgb(20,130,50))
        assertNear(0xffa66d52.toInt(),artworkAccent(collage,100,10))
    }

    @Test fun `chromatic cutoff is measured by weighted area not a forced neutral majority`() {
        val black=rgb(0,0,0);val red=rgb(200,0,0)
        assertEquals(NEUTRAL_ARTWORK_ACCENT,artworkAccent(stripe(86 to black,14 to red),100,1))
        assertEquals(red,artworkAccent(stripe(85 to black,15 to red),100,1))
        assertEquals(red,artworkAccent(stripe(75 to rgb(8,0,8),25 to red),100,1))
    }

    @Test fun `visible deep red retains hue and value floor without additive saturation`() {
        for(value in intArrayOf(32,40,55)) {
            val sample=stripe(200 to rgb(0,0,0),800 to rgb(value,0,0))
            assertEquals(rgb(166,0,0),artworkAccent(sample,100,10))
        }
        assertEquals(rgb(200,0,0),artworkAccent(stripe(200 to rgb(0,0,0),800 to rgb(200,0,0)),100,10))
        assertEquals(rgb(225,160,0),artworkAccent(stripe(675 to rgb(225,160,0),325 to rgb(20,10,200)),100,10))
    }

    @Test fun `circular hue window joins reds across zero and ties prefer lowest center`() {
        val aroundRed=stripe(30 to rgb(200,0,30),30 to rgb(200,30,0),40 to rgb(0,0,200))
        assertEquals(rgb(200,15,15),artworkAccent(aroundRed,100,1))
        val tie=stripe(50 to rgb(200,0,0),50 to rgb(0,0,200))
        assertEquals(rgb(200,0,0),artworkAccent(tie,100,1))
    }

    @Test fun `neutral and chromatic palettes preserve fixed screen and menu surfaces`() {
        val manual=0xa0455268.toInt()
        for(mode in ThemeMode.entries) {
            val theme=ThemeAppearance(mode=mode)
            val base=colorRoles(theme)
            for(accent in listOf(NEUTRAL_ARTWORK_ACCENT,0xff32ca45.toInt(),0xffa64347.toInt())) {
                val roles=adaptiveColorRoles(theme,accent)
                assertEquals(base.screen,roles.screen)
                assertEquals(base.surface,roles.surface)
                assertEquals(base.surfaceHigh,roles.surfaceHigh)
                assertEquals(base.surfaceHighest,roles.surfaceHighest)
                assertEquals(manual,adaptiveMenuSurface(accent,manual))
                assertEquals(accent,roles.homeAccent)
                assertEquals(accent,roles.inverseSurface)
            }
        }
    }
    @Test fun `transition endpoints are exact`() {
        val a=0xff00ff00.toInt(); val b=0xff0000ff.toInt()
        assertEquals(a,mixThemeColor(a,b,0f))
        assertEquals(b,mixThemeColor(a,b,1f))
        assertEquals(0xff008080.toInt(),mixThemeColor(a,b,.5f))
    }
    @Test fun `dark green selection is chromatic and readable on fixed menu`() {
        val green=0xff32ca45.toInt()
        val roles=adaptiveColorRoles(ThemeAppearance(),green)
        val focus=roles.inverseSurface
        assertTrue((focus ushr 8 and 255)-(focus ushr 16 and 255)>100)
        assertEquals(colorRoles(ThemeAppearance()).surface,roles.surface)
        assertEquals(green,focus)
        assertTrue(adaptiveContrast(focus,roles.inverseOnSurface)>=4.5)
    }
    @Test fun `selection remains legible in dark and light menus for red blue and yellow`() {
        for(mode in ThemeMode.entries) for(accent in listOf(0xffec3020.toInt(),0xff0020ff.toInt(),0xffffee00.toInt(),0xff50df72.toInt())) {
            val roles=adaptiveColorRoles(ThemeAppearance(mode=mode),accent)
            assertTrue(adaptiveContrast(roles.inverseOnSurface,roles.inverseSurface)>=4.5)
            assertTrue(adaptiveContrast(roles.inverseOnSurface,roles.inverseSurfacePressed)>=4.5)
            assertEquals(accent,roles.inverseSurface)
            val manual=if(mode==ThemeMode.DARK) 0xff202124.toInt() else 0xffeeeeee.toInt()
            val menu=adaptiveMenuSurface(accent,manual)
            val focus=adaptiveFocus(accent,menu)
            assertEquals(accent,focus)
            assertTrue(adaptiveContrast(focus,adaptiveForeground(focus))>=4.5)
        }
    }
    @Test fun `red black image never invents purple at any red coverage`() {
        for(columns in intArrayOf(10,50,100,150,190)) {
            val pixels=IntArray(200*112){ index -> if(index%200<columns) 0xffff0000.toInt() else 0xff000000.toInt() }
            val result=artworkAccent(pixels,200,112)!!
            assertEquals(result ushr 8 and 255,result and 255)
            assertTrue((result ushr 16 and 255)>=(result and 255))
        }
    }
}
