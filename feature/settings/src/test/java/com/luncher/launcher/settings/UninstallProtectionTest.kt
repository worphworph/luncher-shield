package com.luncher.launcher.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UninstallProtectionTest {
    @Test fun ownAppAlwaysProtected() {
        assertTrue(UninstallProtection.isProtected("own","own",emptySet()))
        assertTrue(UninstallProtection.isProtected("other","own",setOf("other")))
        assertFalse(UninstallProtection.isProtected("other","own",emptySet()))
    }

    @Test fun editedSelectionRetainsUnavailableApps() {
        assertEquals(setOf("hidden","new"),UninstallProtection.updatedSelection(
            setOf("old","hidden"),listOf("old","new"),setOf("new","own","unlisted"),"own"))
    }

    @Test fun protectionIsStablePartition() {
        assertEquals(listOf("b","c","p","own","q"),UninstallProtection.protectedLast(
            listOf("p","b","own","c","q"),"own",setOf("p","q")) { it })
    }
}
