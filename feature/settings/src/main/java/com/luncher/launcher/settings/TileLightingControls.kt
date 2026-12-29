package com.luncher.launcher.settings

import android.content.Context
import android.widget.Button
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import com.luncher.domain.apps.TileLighting
import com.luncher.launcher.ui.LuncherAlertDialogBuilder

/** One compact, remote-friendly adjustable field at a time, leaving room for the real tile preview. */
internal class TileLightingControls(context: Context) : LinearLayout(context) {
    private val parameters = intArrayOf(R.string.settings_tile_light_direction, R.string.settings_tile_light_highlight,
        R.string.settings_tile_light_shadow, R.string.settings_tile_light_softness, R.string.settings_tile_light_depth)
    private var selected = 0
    private var value = TileLighting()
    private var icon = false
    var changed: (TileLighting) -> Unit = {}

    private val toggle = Button(context).apply {
        tag = "tile_lighting_toggle"
        isFocusable = true
        setOnClickListener { changed(value.toggled(icon)) }
    }
    private val parameter = Button(context).apply {
        tag = "tile_lighting_parameter"
        isFocusable = true
        setOnClickListener {
            val labels = parameters.map { context.getString(it) }.toTypedArray()
            LuncherAlertDialogBuilder(context).setTitle(R.string.settings_tile_lighting_title)
                .setItems(labels) { _, index ->
                    selected = index
                    redraw()
                }.setNegativeButton(android.R.string.cancel, null).show()
        }
    }
    private val label = TextView(context)
    private val slider = SeekBar(context).apply {
        tag = "tile_lighting_slider"
        isFocusable = true
        isFocusableInTouchMode = true
        setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(bar: SeekBar, progress: Int, fromUser: Boolean) {
                if (!fromUser) return
                val next = when (selected) {
                    0 -> value.copy(direction = progress)
                    1 -> value.copy(highlight = progress)
                    2 -> value.copy(shadow = progress)
                    3 -> value.copy(softness = progress)
                    else -> value.copy(depth = progress)
                }
                changed(next)
            }
            override fun onStartTrackingTouch(bar: SeekBar) = Unit
            override fun onStopTrackingTouch(bar: SeekBar) = Unit
        })
    }

    init {
        orientation = VERTICAL
        addView(toggle, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        addView(parameter, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        addView(label, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        addView(slider, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        redraw()
    }

    fun show(style: TileLighting, icon: Boolean) {
        value = style
        this.icon = icon
        redraw()
    }

    private fun redraw() {
        toggle.setText(if (value.enabled) R.string.settings_tile_lighting_on else R.string.settings_tile_lighting_off)
        val visibility = if (value.enabled) VISIBLE else GONE
        parameter.visibility = visibility
        label.visibility = visibility
        slider.visibility = visibility
        parameter.setText(parameters[selected])
        slider.contentDescription = context.getString(parameters[selected])
        val progress = when (selected) {
            0 -> value.direction
            1 -> value.highlight
            2 -> value.shadow
            3 -> value.softness
            else -> value.depth
        }
        val max = if (selected == 0) 359 else 100
        if (slider.max != max) slider.max = max
        slider.keyProgressIncrement = if (selected == 0) 15 else 5
        if (slider.progress != progress) slider.progress = progress
        label.text = context.getString(
            if (selected == 0) R.string.settings_tile_light_degrees else R.string.settings_tile_light_percent, progress)
    }
}
