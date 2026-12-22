package com.luncher.domain.appearance
import com.luncher.domain.layout.TileSize
import org.junit.Assert.assertEquals
import org.junit.Test

class BannerQualityTest {
    @Test fun `quality profiles shrink pixels rather than the tile`() {
        val display = TileSize(640,384)
        assertEquals(display, BannerQuality.FULL.size(display))
        assertEquals(TileSize(480,288), BannerQuality.BALANCED.size(display))
        assertEquals(TileSize(320,192), BannerQuality.ECONOMY.size(display))
        assertEquals(TileSize(224,134), BannerQuality.MINIMUM.size(display))
    }
}
