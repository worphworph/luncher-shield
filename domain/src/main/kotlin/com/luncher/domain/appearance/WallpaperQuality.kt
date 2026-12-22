package com.luncher.domain.appearance

import kotlin.math.min
import kotlin.math.roundToInt

/** Size cap for decoded display copies. Originals and full color are always preserved. */
enum class WallpaperQuality(val maxWidth: Int, val maxHeight: Int) {
    FULL_HD(1920, 1080),
    HD(1280, 720),
    SD(960, 540),
    QHD(2560, 1440),
    NATIVE(16384, 16384);

    fun size(width: Int, height: Int): Pair<Int, Int> {
        val w = width.coerceAtLeast(1)
        val h = height.coerceAtLeast(1)
        val scale = min(1.0, min(maxWidth.toDouble() / w, maxHeight.toDouble() / h))
        return (w * scale).roundToInt().coerceAtLeast(1) to (h * scale).roundToInt().coerceAtLeast(1)
    }
}
