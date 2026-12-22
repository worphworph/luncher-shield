package com.luncher.launcher.home

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class IconFocusPulseTest {
    @Test fun `unanimated icon obeys accent color and configured opacity`() {
        val drawable = IconFocusPulse(Color.rgb(44, 160, 88), 50, false)
        drawable.setBounds(0,0,100,100)
        val image = Bitmap.createBitmap(100,100,Bitmap.Config.ARGB_8888)
        drawable.draw(Canvas(image))
        assertEquals(0, Color.alpha(image.getPixel(50,50)))
        drawable.setState(intArrayOf(android.R.attr.state_focused))
        drawable.draw(Canvas(image))
        val pixel = image.getPixel(50,50)
        assertEquals(127, Color.alpha(pixel))
        assertEquals(44f, Color.red(pixel).toFloat(), 2f)
        assertEquals(160f, Color.green(pixel).toFloat(), 2f)
        assertEquals(88f, Color.blue(pixel).toFloat(), 2f)
        image.recycle()
    }
}
