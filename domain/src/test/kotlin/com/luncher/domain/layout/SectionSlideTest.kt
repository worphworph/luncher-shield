package com.luncher.domain.layout

import org.junit.Assert.assertEquals
import org.junit.Test

class SectionSlideTest {
    @Test fun `equal scroll positions still slide a full page`() {
        assertEquals(900f, sectionSlideOffset(true, 0f, 900, 1, 0), 0f)
        assertEquals(450f, sectionSlideOffset(true, 0.5f, 900, 1, 0), 0f)
        assertEquals(-450f, sectionSlideOffset(false, 0.5f, 900, 1, 0), 0f)
        assertEquals(0f, sectionSlideOffset(true, 1f, 900, 1, 0), 0f)
    }
    @Test fun `upward slide preserves outgoing scroll offset`() {
        assertEquals(-900f, sectionSlideOffset(true, 0f, 900, -1, -250), 0f)
        assertEquals(-250f, sectionSlideOffset(false, 0f, 900, -1, -250), 0f)
        assertEquals(200f, sectionSlideOffset(false, 0.5f, 900, -1, -250), 0f)
    }
}
