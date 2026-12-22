package com.luncher.domain.appearance
import com.luncher.domain.layout.TileSize
import kotlin.math.roundToInt

/** Display dimensions stay unchanged; this fraction is applied to decoded banner pixels. */
enum class BannerQuality(val percent: Int) {
    FULL(100), BALANCED(75), ECONOMY(50), MINIMUM(35);
    fun size(display: TileSize): TileSize = TileSize(
        (display.width * percent / 100f).roundToInt().coerceAtLeast(1),
        (display.height * percent / 100f).roundToInt().coerceAtLeast(1),
    )
}
