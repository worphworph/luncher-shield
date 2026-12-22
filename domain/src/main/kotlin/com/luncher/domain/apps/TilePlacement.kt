package com.luncher.domain.apps

/** An explicit numbered home row and independently sized tile, in density-independent pixels. */
data class TilePlacement(val row: Int, val widthDp: Int, val heightDp: Int, val rowHeightDp: Int = heightDp) {
    init {
        require(row in 1..99 && widthDp in 48..800 && heightDp in 32..450 && rowHeightDp in 32..600)
    }
}
