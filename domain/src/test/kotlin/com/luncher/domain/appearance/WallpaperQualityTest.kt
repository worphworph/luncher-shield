package com.luncher.domain.appearance

import org.junit.Assert.assertEquals
import org.junit.Test

class WallpaperQualityTest {
    @Test fun `limits decoded pixels while keeping aspect and never upscaling`() {
        assertEquals(1920 to 1080, WallpaperQuality.FULL_HD.size(3840,2160))
        assertEquals(1280 to 720, WallpaperQuality.HD.size(3840,2160))
        assertEquals(3840 to 2160, WallpaperQuality.NATIVE.size(3840,2160))
        assertEquals(960 to 540, WallpaperQuality.FULL_HD.size(960,540))
        assertEquals(540 to 1080, WallpaperQuality.FULL_HD.size(1080,2160))
    }
}
