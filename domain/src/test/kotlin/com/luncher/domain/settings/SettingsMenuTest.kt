package com.luncher.domain.settings

import org.junit.Assert.assertEquals
import org.junit.Test

class SettingsMenuTest {

    @Test
    fun `lists system settings first, then Luncher's own`() {
        assertEquals(
            listOf(SettingsEntry.SystemSettings, SettingsEntry.Appearance, SettingsEntry.HideApps, SettingsEntry.Folders, SettingsEntry.Layouts, SettingsEntry.OptimizeWallpapers, SettingsEntry.Vpn, SettingsEntry.Notifications, SettingsEntry.DeviceStatus),
            settingsMenu(),
        )
    }

    @Test
    fun `lists each entry once`() {
        assertEquals(settingsMenu().distinct(), settingsMenu())
    }
}
