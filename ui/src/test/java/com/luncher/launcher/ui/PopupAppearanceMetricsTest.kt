package com.luncher.launcher.ui

import android.widget.TextView
import android.widget.LinearLayout
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
class PopupAppearanceMetricsTest {
    @Test fun `compact rows and font scale remain stable when reapplying and reset`() {
        val context = RuntimeEnvironment.getApplication()
        val row = LinearLayout(context)
        val label = TextView(context)
        row.addView(label)
        row.minimumHeight = 100
        row.setPadding(8, 12, 8, 12)
        val base = label.textSize
        val compact = PopupAppearance.Values(rowSpacingDp = -10, textScalePercent = 85)
        PopupAppearance.applyRowSpacing(row, compact)
        PopupAppearance.applyFonts(row, compact)
        val height = row.minimumHeight
        assertTrue(height < 100)
        assertEquals(base * .85f, label.textSize, .02f)
        PopupAppearance.applyRowSpacing(row, compact)
        PopupAppearance.applyFonts(row, compact)
        assertEquals(height, row.minimumHeight)
        assertEquals(base * .85f, label.textSize, .02f)
        PopupAppearance.applyRowSpacing(row, PopupAppearance.Values())
        PopupAppearance.applyFonts(row, PopupAppearance.Values())
        assertEquals(100, row.minimumHeight)
        assertEquals(12, row.paddingTop)
        assertEquals(base, label.textSize, .02f)
    }
    @Test fun `raised menu surface follows selected hue and opacity`() {
        val color = android.graphics.Color.HSVToColor(floatArrayOf(210f, .65f, .35f))
        val dark = PopupAppearance.Values(color = color, opacity = 73)
        val raised = FloatArray(3)
        val base = FloatArray(3)
        android.graphics.Color.colorToHSV(dark.raisedSurface, raised)
        android.graphics.Color.colorToHSV(dark.background, base)
        assertEquals(base[0], raised[0], 2f)
        assertEquals(base[1], raised[1], .02f)
        assertTrue(raised[2] > base[2])
        assertEquals(android.graphics.Color.alpha(dark.background), android.graphics.Color.alpha(dark.raisedSurface))
        val light = PopupAppearance.Values(color = android.graphics.Color.WHITE)
        assertTrue(android.graphics.Color.red(light.raisedSurface) < android.graphics.Color.red(light.background))
    }

    @Test fun `menu spacing and typography persist together`() {
        val c = RuntimeEnvironment.getApplication()
        val before = PopupAppearance.read(c)
        try {
            val new = before.copy(rowSpacingDp = -12, textScalePercent = 115)
            PopupAppearance.save(c, new)
            assertEquals(new, PopupAppearance.read(c))
        } finally { PopupAppearance.save(c, before) }
    }
}
