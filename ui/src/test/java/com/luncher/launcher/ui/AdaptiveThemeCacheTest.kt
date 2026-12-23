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
class AdaptiveThemeCacheTest {
    @Test fun `a Nimbus wallpaper palette is persisted and not rendered a second time`() {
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
        assertEquals(art,tilePaletteSource(c,app).id)
        assertEquals(art,tilePaletteSource(c,app.copy(customization=app.customization.copy(focusWallpaper=null))).id)
    }

    @Test fun `stock icon sampled once from icon only and app version invalidates it`() {
        val c=RuntimeEnvironment.getApplication()
        val app=com.luncher.domain.apps.HomeApp(
            com.luncher.domain.apps.InstalledApp(com.luncher.domain.apps.LaunchableApp("test.palette.icon","TV"),"Test",false,1L)
        )
        var renders=0
        val images=object:com.luncher.domain.apps.AppImages<Bitmap> {
            override fun render(app:com.luncher.domain.apps.HomeApp,banner:com.luncher.domain.apps.Banner.Own,width:Int,height:Int):Bitmap {
                renders++
                assertEquals(com.luncher.domain.apps.Banner.IconOnly,banner)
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
        p.edit().remove("source").putInt("palette.v1.old-palette",Color.GREEN).commit()
        val id=PictureId("old-palette")
        assertEquals(AdaptiveTheme.Source.WALLPAPER,AdaptiveTheme.source(c))
        assertFalse(AdaptiveTheme.hasPalette(c,id))
        AdaptiveTheme.setSource(c,AdaptiveTheme.Source.TILE)
        assertEquals(AdaptiveTheme.Source.TILE,AdaptiveTheme.source(c))
        AdaptiveTheme.setSource(c,AdaptiveTheme.Source.WALLPAPER)
    }
}
