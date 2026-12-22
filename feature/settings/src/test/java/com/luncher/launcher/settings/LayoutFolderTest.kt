package com.luncher.launcher.settings

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LayoutFolderTest {
    @Test fun `shared folders survive uninstall but app directories are refused`() {
        val provider = "com.android.externalstorage.documents"
        assertTrue(LayoutFolder.allowed(provider, "primary:Documents/Luncher"))
        assertTrue(LayoutFolder.allowed(provider, "ABCD-1234:Layouts"))
        assertFalse(LayoutFolder.allowed(provider, "primary:Android/data/com.luncher.launcher.shield"))
        assertFalse(LayoutFolder.allowed(provider, "primary:Documents/../Android"))
        assertFalse(LayoutFolder.allowed(provider, "primary:"))
        assertFalse(LayoutFolder.allowed("other.provider", "primary:Documents"))
    }
}
