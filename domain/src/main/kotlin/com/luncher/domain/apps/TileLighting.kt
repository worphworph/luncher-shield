package com.luncher.domain.apps

/** Static light on a tile, independent of focus and its artwork. Angles are clockwise from above. */
data class TileLighting(
    val enabled: Boolean = false,
    val direction: Int = 315,
    val highlight: Int = 24,
    val shadow: Int = 40,
    val softness: Int = 55,
    val depth: Int = 35,
) {
    init {
        require(direction in 0..359)
        require(listOf(highlight, shadow, softness, depth).all { it in 0..100 })
    }

    /** A small bare icon starts more gently; user adjustments are never silently reset. */
    fun toggled(icon: Boolean): TileLighting =
        if (enabled) copy(enabled = false)
        else if (this == TileLighting() && icon) copy(enabled = true, highlight = 16, shadow = 28, depth = 24)
        else copy(enabled = true)

    companion object {
        /** Read untrusted or old stored values without dropping the tile. */
        fun restored(enabled: Boolean, direction: Int, highlight: Int, shadow: Int, softness: Int, depth: Int) =
            TileLighting(enabled, direction.coerceIn(0, 359), highlight.coerceIn(0, 100),
                shadow.coerceIn(0, 100), softness.coerceIn(0, 100), depth.coerceIn(0, 100))
    }
}
