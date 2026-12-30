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
