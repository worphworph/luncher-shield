package com.luncher.domain.appearance

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FocusPulseTest {
    @Test fun `smooth cycle stays visible and never exceeds configured opacity`() {
        assertEquals(1f, focusPulseOpacity(0), 0.001f)
        assertEquals(0.6f, focusPulseOpacity(1200), 0.001f)
        assertEquals(1f, focusPulseOpacity(2400), 0.001f)
        assertTrue(focusPulseOpacity(600) > focusPulseOpacity(1000))
        assertTrue(focusPulseOpacity(1800) > focusPulseOpacity(1200))
    }
}
