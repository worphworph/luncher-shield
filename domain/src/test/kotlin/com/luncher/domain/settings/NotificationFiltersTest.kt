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
            assertEquals(kind == NotificationKind.RECEIVED_FILES, f.allows("pkg",kind,true,true))
        }
    }
    @Test fun `received files use their own category not system other downloads or service flags`() {
        val received = NotificationKind.RECEIVED_FILES
        val f = NotificationFilters(kinds = setOf(received), showOngoing = false, showServiceStatus = false)
        assertTrue(f.allows("com.android.shell", received, true, true))
        assertFalse(f.copy(kinds = emptySet()).allows("com.android.shell", received, false, false))
        assertFalse(f.copy(blockedPackages = setOf("com.android.shell")).allows("com.android.shell", received, false, false))
        assertEquals(received, notificationKind("progress", true, trustedReceivedFile = true))
        assertEquals(NotificationKind.SYSTEM, notificationKind(null, true))
        assertEquals(NotificationKind.OTHER, notificationKind(null, false))
        assertTrue(NotificationFilters().allows("com.android.shell", received, false, false))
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
