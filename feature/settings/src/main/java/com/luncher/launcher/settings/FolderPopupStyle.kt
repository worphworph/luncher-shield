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

/** Shared appearance of opened app lists; the tile's own artwork is independent. */
object FolderPopupStyle {
    data class Values(val color: Int, val opacity: Int, val font: ClockFont = ClockFont.SANS, val weight: ClockWeight = ClockWeight.REGULAR) {
        val background: Int get() = Color.argb((opacity * 255f / 100).roundToInt(), Color.red(color), Color.green(color), Color.blue(color))
        val foreground: Int get() = if (opacity >= 65 && (Color.red(color) * 0.299f + Color.green(color) * 0.587f + Color.blue(color) * 0.114f) > 155f) Color.BLACK else Color.WHITE
    }

    private fun prefs(context: Context) = context.getSharedPreferences("folder_popup", Context.MODE_PRIVATE)

    fun read(context: Context): Values = Values(prefs(context).getInt("color", 0xff202124.toInt()),
        prefs(context).getInt("opacity", 95).coerceIn(0, 100),
        ClockFont.entries.firstOrNull { it.name == prefs(context).getString("font", null) } ?: ClockFont.SANS,
        ClockWeight.entries.firstOrNull { it.name == prefs(context).getString("weight", null) } ?: ClockWeight.REGULAR)

    fun edit(activity: Activity) {
        val value = read(activity)
        val hsv = FloatArray(3)
        Color.colorToHSV(value.color, hsv)
        var opacity = value.opacity
        var font = value.font
        var weight = value.weight
        val density = activity.resources.displayMetrics.density
        val panel = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            val pad = (20 * density).roundToInt()
            setPadding(pad, pad, pad, pad)
        }
        val sample = TextView(activity).apply {
            text = activity.getString(R.string.settings_folder_preview)
            gravity = android.view.Gravity.CENTER
            minimumHeight = (48 * density).roundToInt()
        }
        panel.addView(sample, LinearLayout.LayoutParams(-1, -2))
        fun redraw() {
            val current = Values(Color.HSVToColor(hsv), opacity)
            sample.setBackgroundColor(current.background)
            sample.setTextColor(current.foreground)
            sample.typeface = clockTypeface(font, weight)
            sample.setShadowLayer(density, 0f, density, if (current.foreground == Color.WHITE) Color.BLACK else Color.WHITE)
        }
        val labels = intArrayOf(R.string.settings_accent_hue, R.string.settings_accent_saturation,
            R.string.settings_accent_brightness, R.string.settings_folder_opacity)
        labels.forEachIndexed { i, resource ->
            val label = TextView(activity)
            panel.addView(label)
            val slider = SeekBar(activity).apply {
                max = if (i == 0) 359 else 100
                progress = when (i) { 0 -> hsv[0].toInt(); 1, 2 -> (hsv[i] * 100).roundToInt(); else -> opacity }
                keyProgressIncrement = 1
                isFocusable = true
                contentDescription = activity.getString(resource)
            }
            fun labelValue() { label.text = if (i == 3) "${activity.getString(resource)}: $opacity%" else activity.getString(resource) }
            labelValue()
            slider.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onStartTrackingTouch(seekBar: SeekBar?) = Unit
                override fun onStopTrackingTouch(seekBar: SeekBar?) = Unit
                override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                    if (i == 3) opacity = progress else hsv[i] = if (i == 0) progress.toFloat() else progress / 100f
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
        choice(R.string.settings_folder_font, intArrayOf(R.string.settings_clock_font_sans,
            R.string.settings_clock_font_condensed, R.string.settings_clock_font_serif, R.string.settings_clock_font_monospace),
            font.ordinal) { font = ClockFont.entries[it] }
        choice(R.string.settings_folder_weight, intArrayOf(R.string.settings_clock_weight_light, R.string.settings_clock_weight_regular,
            R.string.settings_clock_weight_medium, R.string.settings_clock_weight_bold),
            weight.ordinal) { weight = ClockWeight.entries[it] }
        redraw()
        AlertDialog.Builder(activity).setTitle(R.string.settings_folder_popup).setView(ScrollView(activity).apply { addView(panel) })
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(android.R.string.ok) { _, _ ->
                prefs(activity).edit().putInt("color", Color.HSVToColor(hsv)).putInt("opacity", opacity).putString("font", font.name).putString("weight", weight.name).apply()
            }.show()
    }
}
