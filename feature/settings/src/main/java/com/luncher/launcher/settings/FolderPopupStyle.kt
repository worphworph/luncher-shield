package com.luncher.launcher.settings

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.graphics.Color
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Spinner
import android.widget.ArrayAdapter
import android.widget.AdapterView
import android.widget.ScrollView
import android.view.View
import com.luncher.domain.appearance.ClockFont
import com.luncher.domain.appearance.ClockWeight
import com.luncher.launcher.ui.clockTypeface
import kotlin.math.roundToInt

/** Single editor for all Luncher menus, app lists and dialogs. */
object FolderPopupStyle {
    fun read(context: Context) = com.luncher.launcher.ui.PopupAppearance.read(context)

    fun edit(activity: Activity, changed: () -> Unit = {}) {
        val value = read(activity)
        val hsv = FloatArray(3)
        Color.colorToHSV(value.color, hsv)
        var opacity = value.opacity
        var radius = value.radius
        var font = value.font
        var weight = value.weight
        val density = activity.resources.displayMetrics.density
        val panel = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            val pad = (20 * density).roundToInt()
            setPadding(pad, pad, pad, pad)
        }
        val sample = TextView(activity).apply {
            text = activity.getString(R.string.settings_menu_preview)
            gravity = android.view.Gravity.CENTER
            minimumHeight = (48 * density).roundToInt()
        }
        panel.addView(sample, LinearLayout.LayoutParams(-1, -2))
        fun redraw() {
            val current = com.luncher.launcher.ui.PopupAppearance.Values(Color.HSVToColor(hsv), opacity, font, weight, radius)
            sample.background = com.luncher.launcher.ui.roundRect(current.background, radius * density)
            sample.setTextColor(current.foreground)
            sample.typeface = clockTypeface(font, weight)
            sample.setShadowLayer(density, 0f, density, if (current.foreground == Color.WHITE) Color.BLACK else Color.WHITE)
        }
        val labels = intArrayOf(R.string.settings_accent_hue, R.string.settings_accent_saturation,
            R.string.settings_accent_brightness, R.string.settings_folder_opacity) +
            intArrayOf(R.string.settings_menu_corner)
        labels.forEachIndexed { i, resource ->
            val label = TextView(activity)
            panel.addView(label)
            val slider = SeekBar(activity).apply {
                max = when (i) { 0 -> 359; 4 -> 56; else -> 100 }
                progress = when (i) { 0 -> hsv[0].toInt(); 1, 2 -> (hsv[i] * 100).roundToInt(); 4 -> radius; else -> opacity }
                keyProgressIncrement = 1
                isFocusable = true
                contentDescription = activity.getString(resource)
            }
            fun labelValue() { label.text = when (i) { 3 -> "${activity.getString(resource)}: $opacity%"; 4 -> "${activity.getString(resource)}: $radius dp"; else -> activity.getString(resource) } }
            labelValue()
            slider.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onStartTrackingTouch(seekBar: SeekBar?) = Unit
                override fun onStopTrackingTouch(seekBar: SeekBar?) = Unit
                override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                    when (i) { 3 -> opacity = progress; 4 -> radius = progress; else -> hsv[i] = if (i == 0) progress.toFloat() else progress / 100f }
                    labelValue()
                    redraw()
                }
            })
            panel.addView(slider, LinearLayout.LayoutParams(-1, -2))
        }
        fun choice(title: Int, options: IntArray, selected: Int, changed: (Int) -> Unit) {
            panel.addView(TextView(activity).apply { setText(title) })
            panel.addView(Spinner(activity).apply {
                adapter = ArrayAdapter(activity, android.R.layout.simple_spinner_item, options.map { activity.getString(it) })
                    .also { it.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item) }
                setSelection(selected)
                isFocusable = true
                contentDescription = activity.getString(title)
                onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
                    override fun onNothingSelected(parent: AdapterView<*>?) = Unit
                    override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                        changed(position)
                        redraw()
                    }
                }
            }, LinearLayout.LayoutParams(-1, -2))
        }
        choice(R.string.settings_menu_font, intArrayOf(R.string.settings_clock_font_sans,
            R.string.settings_clock_font_condensed, R.string.settings_clock_font_serif, R.string.settings_clock_font_monospace),
            font.ordinal) { font = ClockFont.entries[it] }
        choice(R.string.settings_menu_weight, intArrayOf(R.string.settings_clock_weight_light, R.string.settings_clock_weight_regular,
            R.string.settings_clock_weight_medium, R.string.settings_clock_weight_bold),
            weight.ordinal) { weight = ClockWeight.entries[it] }
        redraw()
        com.luncher.launcher.ui.LuncherAlertDialogBuilder(activity).setTitle(R.string.settings_menu_appearance).setView(ScrollView(activity).apply { addView(panel) })
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(android.R.string.ok) { _, _ ->
                com.luncher.launcher.ui.PopupAppearance.save(activity, com.luncher.launcher.ui.PopupAppearance.Values(
                    Color.HSVToColor(hsv), opacity, font, weight, radius))
                changed()
            }.show()
        redraw()
    }
}
