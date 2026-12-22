package com.luncher.domain.appearance

import kotlin.math.roundToInt

/** Bound the decoded logo to its displayed size, keeping aspect and transparent pixels. */
fun headerLogoSize(sourceWidth: Int, sourceHeight: Int, widthPx: Int, heightPx: Int): Pair<Int, Int> {
    val w = sourceWidth.coerceAtLeast(1)
    val h = sourceHeight.coerceAtLeast(1)
    val scale = minOf(widthPx.coerceAtLeast(1).toDouble() / w, heightPx.coerceAtLeast(1).toDouble() / h, 1.0)
    return (w * scale).roundToInt().coerceAtLeast(1) to (h * scale).roundToInt().coerceAtLeast(1)
}
