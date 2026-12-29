package com.luncher.launcher.settings

import android.content.Context
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import com.luncher.domain.apps.TileLighting

/** All five existing controls share one compact dialog and one live preview. */
internal class TileLightingControls(context: Context) : LinearLayout(context) {
    private val parameters = intArrayOf(R.string.settings_tile_light_direction, R.string.settings_tile_light_highlight,
        R.string.settings_tile_light_shadow, R.string.settings_tile_light_softness, R.string.settings_tile_light_depth)
    private var value = TileLighting()
    private var icon = false
    var changed: (TileLighting) -> Unit = {}

    private val toggle = Button(context).apply {
        tag = "tile_lighting_toggle"
        id = View.generateViewId()
        isFocusable = true
        setOnClickListener { changed(value.toggled(icon)) }
    }
    private val rows = mutableListOf<LinearLayout>()
    private val labels = mutableListOf<TextView>()
    private val sliders = mutableListOf<SeekBar>()

    init {
        orientation = VERTICAL
        addView(toggle, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        for (index in parameters.indices) {
            val row = LinearLayout(context).apply {
                orientation = HORIZONTAL
                gravity = android.view.Gravity.CENTER_VERTICAL
                minimumHeight = (42 * resources.displayMetrics.density + .5f).toInt()
            }
            val label = TextView(context).apply { tag = "tile_lighting_value_$index" }
            val slider = SeekBar(context).apply {
                tag = "tile_lighting_slider_$index"
                id = View.generateViewId()
                isFocusable = true
                isFocusableInTouchMode = true
                contentDescription = context.getString(parameters[index])
                max = if (index == 0) 359 else 100
                keyProgressIncrement = if (index == 0) 15 else 5
                setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                    override fun onProgressChanged(bar: SeekBar, progress: Int, fromUser: Boolean) {
                        if (!fromUser) return
                        val next = when (index) {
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
            row.addView(label, LayoutParams(0, LayoutParams.WRAP_CONTENT, .44f))
            row.addView(slider, LayoutParams(0, LayoutParams.WRAP_CONTENT, .56f))
            addView(row, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
            rows.add(row); labels.add(label); sliders.add(slider)
        }
        toggle.nextFocusDownId = sliders.first().id
        for (index in sliders.indices) {
            sliders[index].nextFocusUpId = if (index == 0) toggle.id else sliders[index - 1].id
            if (index < sliders.lastIndex) sliders[index].nextFocusDownId = sliders[index + 1].id
        }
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
        val progress = listOf(value.direction, value.highlight, value.shadow, value.softness, value.depth)
        for (index in sliders.indices) {
            rows[index].visibility = visibility
            val slider = sliders[index]
            if (slider.progress != progress[index]) slider.progress = progress[index]
            val formatted = context.getString(
                if (index == 0) R.string.settings_tile_light_degrees else R.string.settings_tile_light_percent, progress[index])
            labels[index].text = context.getString(parameters[index]) + ": " + formatted
        }
    }
}
