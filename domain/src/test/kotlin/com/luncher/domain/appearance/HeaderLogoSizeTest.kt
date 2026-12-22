package com.luncher.domain.appearance
import org.junit.Assert.assertEquals
import org.junit.Test

class HeaderLogoSizeTest {
    @Test fun `large logo stays proportional and within header`() {
        assertEquals(640 to 160, headerLogoSize(4000, 1000, 640, 320))
        assertEquals(80 to 320, headerLogoSize(1000, 4000, 640, 320))
        assertEquals(80 to 40, headerLogoSize(80, 40, 640, 320))
    }
}
