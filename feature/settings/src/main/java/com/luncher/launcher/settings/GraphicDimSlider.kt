package com.luncher.launcher.settings

import android.content.Context
import android.util.AttributeSet
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView

/** A remote-friendly 0–100% control. Left/right adjusts in five-percentage-point steps. */
class GraphicDimSlider(context: Context, attrs: AttributeSet? = null) : LinearLayout(context, attrs) {
    private val label = TextView(context)
    private val slider = SeekBar(context).apply {
        max = 100
        keyProgressIncrement = 5
        isFocusable = true
        isFocusableInTouchMode = true
        contentDescription = context.getString(R.string.settings_graphic_dim_title)
    }
    var changed: (Int) -> Unit = {}
    val value: Int get() = slider.progress

    init {
        orientation = VERTICAL
        addView(label, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        addView(slider, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        slider.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar, progress: Int, fromUser: Boolean) {
                showLabel()
                if (fromUser) changed(progress)
            }
            override fun onStartTrackingTouch(seekBar: SeekBar) = Unit
            override fun onStopTrackingTouch(seekBar: SeekBar) = Unit
        })
        showLabel()
    }

    fun show(percent: Int) {
        val safe = percent.coerceIn(0, 100)
        if (slider.progress != safe) slider.progress = safe
        showLabel()
    }

    private fun showLabel() { label.text = context.getString(R.string.settings_graphic_dim_percent, slider.progress) }
}
