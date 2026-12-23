package com.luncher.domain.appearance

import org.junit.Test
import org.junit.Assert.*

class AdaptivePaletteTest {
    @Test fun `Nimbus baseline preserves neutral black rather than choosing a colored accent`() {
        val sample=IntArray(200*112){0xff000000.toInt()}
        assertEquals(0xff727272.toInt(),nimbusAccent(sample,200,112))
        for(y in 55..70) for(x in 185..195) sample[y*200+x]=0xff2c903e.toInt()
        val color=nimbusAccent(sample,200,112)!!
        assertEquals(color ushr 16 and 255,color ushr 8 and 255)
        assertEquals(color ushr 8 and 255,color and 255)
    }
    @Test fun `Nimbus baseline samples chromatic red and yellow and ignores wholly transparent image`() {
        val red=nimbusAccent(IntArray(200*112){0xffd00000.toInt()},200,112)!!
        val yellow=nimbusAccent(IntArray(200*112){0xffd0d000.toInt()},200,112)!!
        assertTrue((red ushr 16 and 255) > (red ushr 8 and 255)+100)
        assertTrue((yellow ushr 16 and 255) > (yellow and 255)+100)
        assertTrue((yellow ushr 8 and 255) > (yellow and 255)+100)
        assertNull(nimbusAccent(IntArray(200*112),200,112))
    }
    @Test fun `neutral palettes make neutral menu surfaces and selection`() {
        val gray=0xff727272.toInt()
        val roles=adaptiveColorRoles(ThemeAppearance(),gray)
        assertEquals(gray,roles.homeAccent)
        for(color in listOf(roles.surface,roles.inverseSurface,adaptiveMenuSurface(gray,0xff202124.toInt()))) {
            assertEquals(color ushr 16 and 255,color ushr 8 and 255)
            assertEquals(color ushr 8 and 255,color and 255)
        }
    }
    @Test fun `transition endpoints are exact`() {
        val a=0xff00ff00.toInt(); val b=0xff0000ff.toInt()
        assertEquals(a,mixThemeColor(a,b,0f))
        assertEquals(b,mixThemeColor(a,b,1f))
        assertEquals(0xff008080.toInt(),mixThemeColor(a,b,.5f))
    }
    @Test fun `dark green menu and selection are both chromatic and readable`() {
        val green=0xff32ca45.toInt()
        val roles=adaptiveColorRoles(ThemeAppearance(),green)
        val focus=roles.inverseSurface
        assertTrue((focus ushr 8 and 255)-(focus ushr 16 and 255)>100)
        assertEquals(0xff061908.toInt(),roles.surface)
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
            val result=nimbusAccent(pixels,200,112)!!
            assertEquals(result ushr 8 and 255,result and 255)
            assertTrue((result ushr 16 and 255)>=(result and 255))
        }
    }
}
