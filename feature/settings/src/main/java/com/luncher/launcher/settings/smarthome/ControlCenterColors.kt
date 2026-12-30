package com.luncher.launcher.settings.smarthome

/** Each adjustable color owns its alpha independently; no inherited alpha multiplication. */
internal fun uiColorOpacity(rgb:Int,percent:Int):Int =
    (rgb and 0x00ffffff) or ((percent.coerceIn(0,100)*255/100) shl 24)

internal fun ControlCenterAppearance.framePaint(moving:Boolean):Int =
    uiColorOpacity(if(moving) moveFocusColor else frameFocusColor,frameFocusOpacity)

internal fun ControlCenterAppearance.movingFillPaint():Int =
    uiColorOpacity(movingItemColor,movingItemOpacity)

internal fun ControlCenterAppearance.textPaint(color:Int):Int = uiColorOpacity(color,textOpacity)

internal fun HomeProfile.iconPaint(color:Int):Int = uiColorOpacity(color,iconOpacity)

/** Preserve the distinct historic colors until the common color is explicitly selected. */
internal fun ControlCenterAppearance.borderPaint():Int =
    panelBorderColor?.let {uiColorOpacity(it,panelBorderOpacity)}
        ?: (0x007f8b97 or ((0x50*opacity/87).coerceIn(0,0x50) shl 24))

internal fun ControlCenterAppearance.separatorPaint():Int =
    panelBorderColor?.let {uiColorOpacity(it,panelBorderOpacity)} ?: 0x456a7b8d

/** Only this edge is relative to the contour's alpha; 100 is the untouched contour. */
internal fun ControlCenterAppearance.rightBorderPaint():Int {
    val border=borderPaint()
    val alpha=(border ushr 24)*rightEdgeOpacity.coerceIn(0,100)/100
    return (border and 0x00ffffff) or (alpha shl 24)
}
