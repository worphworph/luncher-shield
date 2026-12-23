package com.luncher.domain.settings

import org.junit.Assert.*
import org.junit.Test

class NotificationFiltersTest {
    @Test fun `defaults retain existing behavior`() {
        val f = NotificationFilters()
        for (kind in NotificationKind.entries) {
            assertTrue(f.allows("pkg",kind,false,false))
            assertTrue(f.allows("pkg",kind,true,false))
            assertTrue(f.allows("pkg",kind,false,true))
            assertFalse(f.allows("pkg",kind,true,true))
        }
    }
    @Test fun `type app and persistent filters are independent`() {
        val f = NotificationFilters(kinds = setOf(NotificationKind.SYSTEM), showServiceStatus = true, blockedPackages = setOf("blocked"))
        assertTrue(f.allows("system",NotificationKind.SYSTEM,true,true))
        assertFalse(f.allows("blocked",NotificationKind.SYSTEM,false,false))
        assertFalse(f.allows("media",NotificationKind.MEDIA,false,false))
        assertFalse(f.copy(showOngoing = false).allows("system",NotificationKind.SYSTEM,true,false))
        assertEquals(NotificationKind.MEDIA, notificationKind("transport",true))
        assertEquals(NotificationKind.SYSTEM, notificationKind(null,true))
    }
}
