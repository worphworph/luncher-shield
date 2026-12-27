package com.luncher.launcher.ui

import android.widget.TextView
import android.widget.LinearLayout
import kotlin.math.roundToInt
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
    @Test fun `explicit menu size is absolute and supports small sizes with legacy settings`() {
        val c = RuntimeEnvironment.getApplication()
        val old = PopupAppearance.readStored(c)
        val label = TextView(c)
        label.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP,18f)
        assertEquals(14,PopupAppearance.Values(textScalePercent=80).displayedMenuTextSp)
        try {
            val size=PopupAppearance.Values(menuTextSizeSp=10,rowSpacingDp=-14)
            PopupAppearance.save(c,size)
            assertEquals(size,PopupAppearance.read(c))
            val expected=android.util.TypedValue.applyDimension(android.util.TypedValue.COMPLEX_UNIT_SP,10f,c.resources.displayMetrics)
            PopupAppearance.applyFonts(label,size)
            assertEquals(expected,label.textSize,.02f)
            PopupAppearance.applyFonts(label,size,nativeMenuRow=true)
            assertEquals(expected,label.textSize,.02f)
            PopupAppearance.applyFonts(label,size,nativeMenuRow=true)
            assertEquals(expected,label.textSize,.02f)
            assertEquals(8,PopupAppearance.Values(menuTextSizeSp=1).displayedMenuTextSp)
            assertEquals(32,PopupAppearance.Values(menuTextSizeSp=40).displayedMenuTextSp)
        } finally { PopupAppearance.save(c,old) }
    }
    @Test fun `explicit row height supports compact menus and restores previous dimensions`() {
        val c=RuntimeEnvironment.getApplication()
        val previous=PopupAppearance.readStored(c)
        val row=TextView(c).apply { minimumHeight=100; minHeight=100; setPadding(8,12,8,12) }
        val style=PopupAppearance.Values(menuRowHeightDp=20,menuTextSizeSp=10)
        try {
            PopupAppearance.save(c,style)
            assertEquals(style,PopupAppearance.read(c))
            PopupAppearance.applyRowSpacing(row,style,nativeListRow=true)
            val expected=(20*c.resources.displayMetrics.density).roundToInt()
            assertEquals(expected,row.minHeight)
            PopupAppearance.applyRowSpacing(row,style,nativeListRow=true)
            assertEquals(expected,row.minimumHeight)
            assertEquals(18,PopupAppearance.Values(menuRowHeightDp=1).displayedMenuRowHeightDp)
            assertEquals(80,PopupAppearance.Values(menuRowHeightDp=100).displayedMenuRowHeightDp)
        } finally { PopupAppearance.save(c,previous) }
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
            val new = before.copy(rowSpacingDp = -24, textScalePercent = 115)
            PopupAppearance.save(c, new)
            assertEquals(new, PopupAppearance.read(c))
        } finally { PopupAppearance.save(c, before) }
    }

    @Test
    @org.robolectric.annotation.Config(qualifiers = "w960dp-h540dp-xhdpi")
    @Suppress("DEPRECATION")
    fun `actual native dialogs keep menu density in all choice modes on Shield`() {
        val activity = org.robolectric.Robolectric.buildActivity(android.app.Activity::class.java).setup().get()
        val resources = activity.resources
        val config = android.content.res.Configuration(resources.configuration).apply { fontScale = 1.15f }
        resources.updateConfiguration(config, resources.displayMetrics)
        val scale = resources.displayMetrics.density
        fun dp(n: Int) = (n * scale).toInt()
        val previous = PopupAppearance.readStored(activity)
        val items = Array(15) { "Row and Size option ${it + 1}" }
        try {
            for (spacing in listOf(0, -16, -24)) {
                PopupAppearance.save(activity, previous.copy(rowSpacingDp = spacing, textScalePercent = 100))
                for (mode in 0..2) {
                    val builder = LuncherAlertDialogBuilder(activity).setTitle(when (mode) { 0 -> "Row and Size"; 1 -> "Choose size"; else -> "Apps in tile" })
                    val labels = if (mode == 2) Array(items.size) { "Installed app ${it + 1}" } else items
                    when (mode) {
                        0 -> builder.setItems(labels) { _, _ -> }
                        1 -> builder.setSingleChoiceItems(labels, 1) { _, _ -> }
                        else -> builder.setMultiChoiceItems(labels, BooleanArray(labels.size) { it == 1 }) { _, _, _ -> }
                    }
                    val dialog = builder.show()
                    val list = dialog.listView
                    val width = dp(420)
                    val height = dp(440)
                    fun layout() {
                        list.measure(android.view.View.MeasureSpec.makeMeasureSpec(width, android.view.View.MeasureSpec.EXACTLY),
                            android.view.View.MeasureSpec.makeMeasureSpec(height, android.view.View.MeasureSpec.EXACTLY))
                        list.layout(0, 0, width, height)
                    }
                    layout()
                    dialog.applyPopupAppearance()
                    layout()
                    assertTrue(list.childCount >= 2)
                    val first = list.getChildAt(0) as TextView
                    val expected = dp(56 + spacing)
                    assertEquals(expected, first.minHeight)
                    assertEquals(expected, first.measuredHeight)
                    assertEquals(expected + list.dividerHeight, list.getChildAt(1).top - first.top)
                    if (mode != 0) assertTrue(list.isItemChecked(1))
                    if (mode == 2) {
                        list.setItemChecked(2, true)
                        dialog.applyPopupAppearance()
                        assertTrue(list.isItemChecked(1))
                        assertTrue(list.isItemChecked(2))
                    }
                    dialog.dismiss()
                }
            }
        } finally { PopupAppearance.save(activity, previous); activity.finish() }
    }

    @Test
    fun `dialog input and focused rows use their actual dark and light surfaces`() {
        val activity = org.robolectric.Robolectric.buildActivity(android.app.Activity::class.java).setup().get()
        val previous = PopupAppearance.readStored(activity)
        try {
            for (color in listOf(android.graphics.Color.rgb(15, 24, 35), android.graphics.Color.rgb(245, 240, 230))) {
                PopupAppearance.save(activity, previous.copy(color = color, opacity = 100))
                val style = PopupAppearance.read(activity)
                val focus = AdaptiveTheme.focusColor(style.color) ?: if (style.foreground == android.graphics.Color.WHITE) android.graphics.Color.WHITE else android.graphics.Color.BLACK
                val input = android.widget.EditText(activity).apply { setText("Input text"); hint = "Hint" }
                val dialog = LuncherAlertDialogBuilder(activity).setTitle("Edit name").setView(input)
                    .setPositiveButton(android.R.string.ok, null).show()
                dialog.applyPopupAppearance()
                input.requestFocus()
                assertEquals(style.foreground, input.currentTextColor)
                assertTrue(com.luncher.domain.appearance.adaptiveContrast(input.currentTextColor, style.background) >= 4.5)
                val focused = intArrayOf(android.R.attr.state_focused, android.R.attr.state_window_focused)
                val button = dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE)
                assertTrue(com.luncher.domain.appearance.adaptiveContrast(button.textColors.getColorForState(focused, button.currentTextColor), focus) >= 4.5)
                dialog.dismiss()

                val choices = LuncherAlertDialogBuilder(activity).setSingleChoiceItems(arrayOf("One", "Two"), 0) { _, _ -> }.show()
                val list = choices.listView
                val exact = android.view.View.MeasureSpec.EXACTLY
                list.measure(android.view.View.MeasureSpec.makeMeasureSpec(500, exact), android.view.View.MeasureSpec.makeMeasureSpec(500, exact))
                list.layout(0, 0, 500, 500)
                choices.applyPopupAppearance()
                val row = list.getChildAt(0) as TextView
                assertTrue(com.luncher.domain.appearance.adaptiveContrast(row.textColors.defaultColor, style.background) >= 4.5)
                assertTrue(com.luncher.domain.appearance.adaptiveContrast(row.textColors.getColorForState(intArrayOf(android.R.attr.state_selected), row.currentTextColor), focus) >= 4.5)
                choices.dismiss()
            }
        } finally { PopupAppearance.save(activity, previous); activity.finish() }
    }
}
