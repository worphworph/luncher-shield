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
    @Test fun `a wallpaper palette is persisted and not rendered a second time`() {
        val c=RuntimeEnvironment.getApplication()
        val id=PictureId("adaptive-cache-test")
        var renders=0
        val source=object:PictureImages<Bitmap> {
            override fun cached(picture:PictureId,width:Int,height:Int,style:PictureStyle):Bitmap?=null
            override fun render(picture:PictureId,width:Int,height:Int,style:PictureStyle,stopped:()->Boolean):Bitmap {
                renders++
                assertEquals(64,width)
                assertEquals(64,height)
                return Bitmap.createBitmap(width,height,Bitmap.Config.ARGB_8888).apply { eraseColor(Color.GREEN) }
            }
        }
        assertTrue(AdaptiveTheme.prepare(c,id,source))
        assertNotNull(AdaptiveTheme.cached(c,id))
        assertTrue(AdaptiveTheme.prepare(c,id,source))
        assertEquals(1,renders)
    }
}
