package com.luncher.launcher.settings.smarthome

import android.graphics.Color

/** One RGB value, plus an unrounded hue-drag anchor. Opacity belongs to the caller. */
internal class HueRgbDraft(current:Int?,fallback:Int) {
    private val fallbackColor=fallback or 0xff000000.toInt()
    var selectedColor:Int?=current?.or(0xff000000.toInt())
        private set
    val rgb:Int get()=selectedColor ?: fallbackColor
    private val hsv=FloatArray(3)
    var hue:Int=0
        private set
    private var anchorHue=0
    private var anchorRgb=rgb

    init { refreshAnchor(false) }

    private fun refreshAnchor(preserveGrayHue:Boolean) {
        Color.colorToHSV(rgb,hsv)
        if(!preserveGrayHue || hsv[1]>0f) hue=hsv[0].toInt().coerceIn(0,359)
        anchorHue=hue;anchorRgb=rgb
    }
    fun setPreset(color:Int?) {
        selectedColor=color?.or(0xff000000.toInt())
        refreshAnchor(false)
    }
    fun setHue(degrees:Int) {
        hue=degrees.coerceIn(0,359)
        // Returning to the anchor hue restores its exact RGB. Repeated changes never
        // rederive saturation/value from quantized intermediate channel values.
        selectedColor=if(hue==anchorHue) anchorRgb else Color.HSVToColor(floatArrayOf(hue.toFloat(),hsv[1],hsv[2]))
    }
    fun setChannel(channel:Int,value:Int) {
        require(channel in 0..2)
        val shift=(2-channel)*8
        val exact=(rgb and (0xff shl shift).inv()) or (value.coerceIn(0,255) shl shift)
        selectedColor=exact
        refreshAnchor(true)
    }
}
