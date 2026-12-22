package com.luncher.launcher.pictures

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream

class ExternalOriginalsBackupTest {
    @Test fun `ordinary local subfolders only and never app-managed folders`() {
        val local = "com.android.externalstorage.documents"
        assertTrue(ExternalOriginalsBackup.allowedLocalTree(local, "primary:Pictures/Luncher"))
        assertTrue(ExternalOriginalsBackup.allowedLocalTree(local, "F031-1AAA:Graphics"))
        assertFalse(ExternalOriginalsBackup.allowedLocalTree(local, "primary:"))
        assertFalse(ExternalOriginalsBackup.allowedLocalTree(local, "primary:Android/media/com.luncher.launcher.shield"))
        assertFalse(ExternalOriginalsBackup.allowedLocalTree(local, "primary:Pictures/../Android/data"))
        assertFalse(ExternalOriginalsBackup.allowedLocalTree("com.google.android.apps.docs.storage", "primary:Pictures"))
    }

    @Test fun `backup name includes content identity and removes path separators`() {
        val id = "aa".repeat(16)
        val stem = ExternalOriginalsBackup.backupStem("Some/banner\\logo.png", id)
        assertEquals("Some_banner_logo--$id", stem)
        assertEquals("picture--$id", ExternalOriginalsBackup.backupStem("", id))
    }

    @Test fun `verified fingerprint requires exact length and no cancellation`() {
        val bytes = "abc".toByteArray()
        fun hash(expected: Long, cancelled: Boolean = false) =
            ExternalOriginalsBackup.fingerprint(ByteArrayInputStream(bytes), expected) { cancelled }
        assertEquals("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad", hash(3))
        assertNull(hash(2))
        assertNull(hash(4))
        assertNull(hash(3, true))
    }
}
