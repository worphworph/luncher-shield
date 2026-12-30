package com.luncher.launcher.settings.smarthome

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Typeface
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import kotlin.math.roundToInt

/** A small inline TV settings control; native SeekBar retains D-pad and accessibility semantics. */
internal class CompactAppearanceSlider(
    val row: LinearLayout,
    val seekBar: SeekBar,
    private val valueView: TextView,
    private val current: () -> String
) {
    fun refreshLabel() {
        val value=current()
        if(valueView.text.toString()!=value) valueView.text=value
    }
}

internal fun compactAppearanceSlider(
    context: Context,label: String,current: () -> String,max: Int,progress: Int,increment: Int,
    onProgress: (Int,Boolean) -> Unit
): CompactAppearanceSlider {
    fun dp(n:Int)=(n*context.resources.displayMetrics.density).roundToInt()
    val orange=0xffff7043.toInt()
    val lightOrange=0xffffab91.toInt()
    val row=LinearLayout(context).apply {
        orientation=LinearLayout.HORIZONTAL
        gravity=Gravity.CENTER_VERTICAL
        minimumHeight=dp(36)
        isFocusable=false
        clipChildren=false
        clipToPadding=false
    }
    if(label.isNotBlank()) row.addView(TextView(context).apply {
        text=label
        textSize=14f
        maxLines=2
        gravity=Gravity.CENTER_VERTICAL
        isFocusable=false
        setPaddingRelative(0,0,dp(6),0)
    },LinearLayout.LayoutParams(dp(110),-2))
    val seek=SeekBar(context).apply {
        id=View.generateViewId()
        this.max=max.coerceAtLeast(0)
        this.progress=progress.coerceIn(0,this.max)
        keyProgressIncrement=increment.coerceAtLeast(1)
        isFocusable=true
        isFocusableInTouchMode=true
        contentDescription=label
        splitTrack=false
        setPaddingRelative(dp(8),0,dp(8),0)
        // Retain native progress/RTL clipping and native focus animation, changing only colors.
        progressTintList=ColorStateList.valueOf(orange)
        secondaryProgressTintList=ColorStateList.valueOf(0x55ff7043)
        progressBackgroundTintList=ColorStateList.valueOf(0x407f7f7f)
        thumbTintList=ColorStateList(arrayOf(
            intArrayOf(android.R.attr.state_focused),
            intArrayOf(android.R.attr.state_pressed),
            intArrayOf()
        ),intArrayOf(lightOrange,lightOrange,orange))
    }
    row.addView(seek,LinearLayout.LayoutParams(0,dp(36),1f))
    val value=TextView(context).apply {
        textSize=14f
        typeface=Typeface.DEFAULT
        gravity=Gravity.END or Gravity.CENTER_VERTICAL
        maxLines=1
        minWidth=dp(44)
        isFocusable=false
        setPaddingRelative(dp(4),0,0,0)
    }
    row.addView(value,LinearLayout.LayoutParams(-2,-2))
    val control=CompactAppearanceSlider(row,seek,value,current)
    control.refreshLabel()
    seek.setOnSeekBarChangeListener(object:SeekBar.OnSeekBarChangeListener {
        override fun onProgressChanged(bar:SeekBar,p:Int,fromUser:Boolean) {
            onProgress(p,fromUser)
            control.refreshLabel()
        }
        override fun onStartTrackingTouch(bar:SeekBar)=Unit
        override fun onStopTrackingTouch(bar:SeekBar)=Unit
    })
    return control
}
