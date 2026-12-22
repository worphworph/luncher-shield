package com.luncher.launcher.pictures

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ExternalOriginalSourcesTest {
    @Test fun `only documents within the selected ordinary folder are sources`() {
        val folder = "primary:Pictures/Luncher"
        assertTrue(ExternalOriginalSources.belongsToTree(folder, "$folder/wallpaper.jpg"))
        assertTrue(ExternalOriginalSources.belongsToTree(folder, "$folder/Sub/banner.png"))
        assertFalse(ExternalOriginalSources.belongsToTree(folder, "primary:Pictures/Luncher2/other.jpg"))
        assertFalse(ExternalOriginalSources.belongsToTree(folder, "$folder/../other.jpg"))
        assertFalse(ExternalOriginalSources.belongsToTree(folder, folder))
        assertFalse(ExternalOriginalSources.belongsToTree("", "primary:Pictures/other.jpg"))
    }
}
