package com.luncher.launcher.apps

import android.graphics.Bitmap
import android.graphics.Canvas
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode
import java.util.Calendar

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class DynamicCalendarIconTest {
    @Test fun `native calendar artwork changes with the day and remains transparent outside the icon`() {
        val first = Bitmap.createBitmap(200, 120, Bitmap.Config.ARGB_8888)
        val second = Bitmap.createBitmap(200, 120, Bitmap.Config.ARGB_8888)
        val date = Calendar.getInstance().apply { set(2026, Calendar.DECEMBER, 23) }
        drawDynamicCalendar(Canvas(first), 200, 120, date)
        date.add(Calendar.DAY_OF_MONTH, 1)
        drawDynamicCalendar(Canvas(second), 200, 120, date)
        assertTrue(first.getPixel(0, 0) == 0)
        assertFalse(first.sameAs(second))
    }
}
