package com.luncher.domain.appearance

/** Off by default. Relative travel inside the safe header space, not absolute screen pixels. */
data class NowPlayingAppearance(
    val enabled: Boolean = false,
    val x: Int = 0,
    val y: Int = 50,
    val scale: Int = 100,
) {
    fun normalized() = copy(x = x.coerceIn(0, 100), y = y.coerceIn(0, 100), scale = scale.coerceIn(75, 150))
}

/** Pixel geometry shared with the settings preview. Return no slot if the minimum does not fit. */
data class NowPlayingSlot(val width: Int, val contentWidth: Int, val left: Int, val height: Int, val top: Int)

fun nowPlayingSlot(available: Int, density: Float, appearance: NowPlayingAppearance): NowPlayingSlot? {
    if (!appearance.enabled || available <= 0) return null
    val a = appearance.normalized()
    val desired = (220 * density * a.scale / 100).toInt()
    val minimum = (130 * density).toInt()
    val content = minOf(desired, available)
    if (content < minimum) return null
    val left = (available - content) * a.x / 100
    val height = (44 * density * a.scale / 100).toInt()
    val travel = (16 * density).toInt()
    return NowPlayingSlot(content + left, content, left, height + travel, travel * a.y / 100)
}
