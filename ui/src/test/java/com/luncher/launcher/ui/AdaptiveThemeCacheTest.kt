package com.luncher.launcher.ui

import android.graphics.Bitmap
import android.graphics.Color
import com.luncher.domain.pictures.PictureId
import com.luncher.domain.pictures.PictureImages
import com.luncher.domain.pictures.PictureStyle
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
@org.robolectric.annotation.GraphicsMode(org.robolectric.annotation.GraphicsMode.Mode.NATIVE)
class AdaptiveThemeCacheTest {
    @Test fun `an unblurred artwork palette is persisted and not rendered a second time`() {
        val c=RuntimeEnvironment.getApplication()
        val id=PictureId("adaptive-cache-test")
        var renders=0
        val source=object:PictureImages<Bitmap> {
            override fun cached(picture:PictureId,width:Int,height:Int,style:PictureStyle):Bitmap?=null
            override fun render(picture:PictureId,width:Int,height:Int,style:PictureStyle,stopped:()->Boolean):Bitmap {
                renders++
                assertEquals(200,width)
                assertEquals(200,height)
                return Bitmap.createBitmap(width,height,Bitmap.Config.ARGB_8888).apply { eraseColor(Color.GREEN) }
            }
        }
        assertTrue(AdaptiveTheme.prepare(c,id,source))
        assertNotNull(AdaptiveTheme.cached(c,id))
        assertTrue(AdaptiveTheme.prepare(c,id,source))
        assertEquals(1,renders)
    }
    @Test fun `tile palette ignores wallpaper and uses the custom graphic content ID`() {
        val c=RuntimeEnvironment.getApplication()
        val art=PictureId("chosen-tile-art")
        val wallpaper=PictureId("unrelated-wallpaper")
        val app=com.luncher.domain.apps.HomeApp(
            com.luncher.domain.apps.InstalledApp(com.luncher.domain.apps.LaunchableApp("test.app","TV"),"Test",true,1L),
            com.luncher.domain.apps.AppCustomization(
                image=com.luncher.domain.apps.TileImage(art), focusWallpaper=wallpaper)
        )
        val tile=tilePaletteSource(c,app).id
        assertNotEquals(art,tile)
        assertEquals(tile,tilePaletteSource(c,app.copy(customization=app.customization.copy(focusWallpaper=null))).id)
        assertNotEquals(tile,tilePaletteSource(c,app,400,200).id)
        assertNotEquals(tile,AdaptiveTheme.pictureKey(AdaptiveTheme.Source.WALLPAPER,art,200,200,PictureStyle()))
    }

    @Test fun `stock graphic sampled once and app version invalidates it`() {
        val c=RuntimeEnvironment.getApplication()
        val app=com.luncher.domain.apps.HomeApp(
            com.luncher.domain.apps.InstalledApp(com.luncher.domain.apps.LaunchableApp("test.palette.icon","TV"),"Test",false,1L)
        )
        var renders=0
        val images=object:com.luncher.domain.apps.AppImages<Bitmap> {
            override fun render(app:com.luncher.domain.apps.HomeApp,banner:com.luncher.domain.apps.Banner.Own,width:Int,height:Int):Bitmap {
                renders++
                assertEquals(com.luncher.domain.apps.Banner.AppIcon,banner)
                assertEquals(200,width)
                assertEquals(200,height)
                return Bitmap.createBitmap(width,height,Bitmap.Config.ARGB_8888).apply { eraseColor(Color.GREEN) }
            }
        }
        val source=tilePaletteSource(c,app)
        assertTrue(source.prepare(c,null,images){false})
        assertTrue(source.prepare(c,null,images){false})
        assertEquals(1,renders)
        val updated=tilePaletteSource(c,app.copy(installed=app.installed.copy(updated=2L)))
        assertNotEquals(source.id,updated.id)
        assertTrue(updated.prepare(c,null,images){false})
        assertEquals(2,renders)
    }
    @Test fun `source defaults to wallpaper and ignores prior algorithm cache`() {
        val c=RuntimeEnvironment.getApplication()
        val p=c.getSharedPreferences("adaptive_wallpaper_theme",android.content.Context.MODE_PRIVATE)
        p.edit().remove("source").putInt("palette.v1.old-palette",Color.GREEN).putInt("palette.nimbus.v2.old-palette",Color.MAGENTA).putInt("palette.nimbus.v3.old-palette",Color.MAGENTA).commit()
        val id=PictureId("old-palette")
        assertEquals(AdaptiveTheme.Source.WALLPAPER,AdaptiveTheme.source(c))
        assertFalse(AdaptiveTheme.hasPalette(c,id))
        AdaptiveTheme.setSource(c,AdaptiveTheme.Source.TILE)
        assertEquals(AdaptiveTheme.Source.TILE,AdaptiveTheme.source(c))
        AdaptiveTheme.setSource(c,AdaptiveTheme.Source.WALLPAPER)
    }
    @Test fun `displayed red black art cannot be overwritten by previous purple transition`() {
        val c=RuntimeEnvironment.getApplication()
        AdaptiveTheme.setSource(c,AdaptiveTheme.Source.WALLPAPER)
        AdaptiveTheme.setEnabled(c,true)
        val purple=PictureId("visible-purple")
        val red=PictureId("visible-red")
        try {
            val previous=Bitmap.createBitmap(200,112,Bitmap.Config.ARGB_8888).apply { eraseColor(Color.MAGENTA) }
            val current=Bitmap.createBitmap(200,112,Bitmap.Config.ARGB_8888).apply {
                eraseColor(Color.RED)
                for(y in 0 until 112) for(x in 0 until 40) setPixel(x,y,Color.BLACK)
            }
            try {
                assertTrue(AdaptiveTheme.prepareVisible(c,purple,previous))
                assertTrue(AdaptiveTheme.prepareVisible(c,red,current))
                assertFalse(current.isRecycled)
                val old=AdaptiveTheme.transition(c,AdaptiveTheme.Source.WALLPAPER,purple,Color.MAGENTA)!!
                old.apply(.5f)
                val next=AdaptiveTheme.transition(c,AdaptiveTheme.Source.WALLPAPER,red,Color.MAGENTA)!!
                next.apply(1f)
                old.apply(1f)
                val result=AdaptiveTheme.color()!!
                assertEquals(Color.green(result),Color.blue(result))
                assertTrue(Color.red(result)>Color.blue(result))
                assertEquals(AdaptiveTheme.cached(c,red),result)
            } finally { previous.recycle();current.recycle() }
        } finally { AdaptiveTheme.setEnabled(c,false) }
    }

    @Test fun `refresh replaces one cached entry only after successful render`() {
        val c=RuntimeEnvironment.getApplication()
        val id=PictureId("refresh-this")
        val other=PictureId("refresh-not-this")
        fun sample(color:Int)=Bitmap.createBitmap(40,40,Bitmap.Config.ARGB_8888).apply { eraseColor(color) }
        assertTrue(AdaptiveTheme.prepareSample(c,id){sample(Color.MAGENTA)})
        assertTrue(AdaptiveTheme.prepareSample(c,other){sample(Color.BLUE)})
        val old=AdaptiveTheme.cached(c,id)
        val unaffected=AdaptiveTheme.cached(c,other)
        assertFalse(AdaptiveTheme.prepareSample(c,id,stopped={true},force=true){sample(Color.RED)})
        assertEquals(old,AdaptiveTheme.cached(c,id))
        assertTrue(AdaptiveTheme.prepareSample(c,id,force=true){sample(Color.RED)})
        assertNotEquals(old,AdaptiveTheme.cached(c,id))
        assertEquals(unaffected,AdaptiveTheme.cached(c,other))
    }
    @Test fun `adaptive palette changes focus but never configured popup background or alpha`() {
        val c=RuntimeEnvironment.getApplication()
        val previous=PopupAppearance.readStored(c)
        val configured=previous.copy(color=0xff465a70.toInt(),opacity=73)
        val base=com.luncher.domain.appearance.colorRoles(com.luncher.domain.appearance.ThemeAppearance())
        val red=PictureId("menu-fixed-red")
        val blue=PictureId("menu-fixed-blue")
        fun sample(color:Int)=Bitmap.createBitmap(40,40,Bitmap.Config.ARGB_8888).apply { eraseColor(color) }
        try {
            PopupAppearance.save(c,configured)
            AdaptiveTheme.setSource(c,AdaptiveTheme.Source.WALLPAPER)
            AdaptiveTheme.setEnabled(c,true)
            assertTrue(AdaptiveTheme.prepareSample(c,red){sample(Color.RED)})
            assertTrue(AdaptiveTheme.prepareSample(c,blue){sample(Color.BLUE)})
            val fixed=PopupAppearance.read(c).background
            assertEquals(configured.background,fixed)
            assertEquals(186,Color.alpha(fixed))
            for((id,accent) in listOf(red to Color.RED,blue to Color.BLUE)) {
                AdaptiveTheme.transition(c,AdaptiveTheme.Source.WALLPAPER,id,Color.WHITE)?.apply(1f)
                val popup=PopupAppearance.read(c)
                val roles=popup.roles(base)
                assertEquals(configured,popup)
                assertEquals(fixed,popup.background)
                assertEquals(fixed,roles.surface)
                assertEquals(popup.raisedSurface,roles.surfaceHigh)
                assertEquals(accent,roles.inverseSurface)
                assertTrue(com.luncher.domain.appearance.adaptiveContrast(roles.inverseSurface,roles.inverseOnSurface)>=4.5)
            }
        } finally {
            AdaptiveTheme.setEnabled(c,false)
            PopupAppearance.save(c,previous)
        }
    }
}
