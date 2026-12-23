package com.luncher.domain.settings

/** The settings Luncher offers, in the order the panel lists them: the device settings first, then Luncher's own. */
fun settingsMenu(): List<SettingsEntry> =
    listOf(SettingsEntry.SystemSettings, SettingsEntry.DeviceStatus, SettingsEntry.RestartShield, SettingsEntry.FindRemote, SettingsEntry.Appearance, SettingsEntry.HideApps, SettingsEntry.Folders, SettingsEntry.Layouts, SettingsEntry.OptimizeWallpapers, SettingsEntry.Vpn, SettingsEntry.Notifications)
