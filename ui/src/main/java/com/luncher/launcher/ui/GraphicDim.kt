package com.luncher.launcher.ui

import android.graphics.Color
import android.graphics.LightingColorFilter

/** Multiply RGB, not alpha; no bitmap copy, no changes to the source image. */
fun graphicDim(percent: Int): LightingColorFilter? {
    val value = percent.coerceIn(0, 100)
    if (value == 0) return null
    val channel = (255 * (100 - value) + 50) / 100
    return LightingColorFilter(Color.rgb(channel, channel, channel), 0)
}
