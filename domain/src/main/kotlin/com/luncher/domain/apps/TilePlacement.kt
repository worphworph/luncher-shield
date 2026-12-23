package com.luncher.domain.apps

/** An explicit numbered home row and independently sized tile, in density-independent pixels. */
data class TilePlacement(
    val row: Int, val widthDp: Int, val heightDp: Int, val rowHeightDp: Int = heightDp,
    val beforeDp: Int = 0, val afterDp: Int = 0,
    val rowTopDp: Int = 0, val rowBottomDp: Int = 0, val rowLeftDp: Int = 0,
    /** Null inherits the global Tiles > App Name setting. */
    val rowAppName: com.luncher.domain.appearance.AppName? = null,
    val centerSection: Boolean = false,
    val sectionAlignment: com.luncher.domain.appearance.VerticalAlignment = com.luncher.domain.appearance.VerticalAlignment.CENTER,
) {
    init {
        require(row in 1..99 && widthDp in 48..800 && heightDp in 32..450 && rowHeightDp in 32..600)
        require(listOf(beforeDp, afterDp, rowTopDp, rowBottomDp, rowLeftDp).all { it in 0..400 })
    }
}

/** App icons use a square tile; its side can be edited with either normal size control. */
fun TilePlacement.squareIcon(sideDp: Int = heightDp): TilePlacement {
    val side = sideDp.coerceIn(48, 450)
    return copy(widthDp = side, heightDp = side)
}
