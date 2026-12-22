package com.luncher.launcher.ui

import android.graphics.Typeface
import android.os.Build
import com.luncher.domain.appearance.ClockFont
import com.luncher.domain.appearance.ClockWeight

/** The Android system font, with weight independent of its family. */
fun clockTypeface(font: ClockFont, weight: ClockWeight): Typeface {
    val family = when (font) {
        ClockFont.SANS -> "sans-serif"
        ClockFont.CONDENSED -> "sans-serif-condensed"
        ClockFont.SERIF -> "serif"
        ClockFont.MONOSPACE -> "monospace"
    }
    if (Build.VERSION.SDK_INT >= 28) return Typeface.create(Typeface.create(family, Typeface.NORMAL), weight.weight, false)
    val alias = if (font == ClockFont.SANS || font == ClockFont.CONDENSED) when (weight) {
        ClockWeight.LIGHT -> "$family-light"
        ClockWeight.MEDIUM -> "$family-medium"
        else -> family
    } else family
    return Typeface.create(alias, if (weight == ClockWeight.BOLD) Typeface.BOLD else Typeface.NORMAL)
}
