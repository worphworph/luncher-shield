package com.luncher.domain.pictures

import org.junit.Assert.*
import org.junit.Test

class RecentImagesTest {
    @Test fun `five tiles using one picture retrieve the same image and old distinct images are bounded`() {
        val cache = RecentImages<String, Any>(2)
        val shared = Any()
        cache["wallpaper"] = shared
        repeat(5) { assertSame(shared, cache["wallpaper"]) }
        cache["second"] = Any()
        assertSame(shared, cache["wallpaper"])
        cache["third"] = Any()
        assertNull(cache["second"])
        assertSame(shared, cache["wallpaper"])
        cache.clear()
        assertNull(cache["wallpaper"])
    }
}
