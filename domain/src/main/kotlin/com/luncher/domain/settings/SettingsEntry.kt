package com.luncher.domain.settings

/**
 * One entry of the settings panel. Each kind of entry is a type of its own, so :feature:settings
 * handles every one of them (its label, what OK on it does) in an exhaustive `when`: a new entry
 * that it doesn't handle yet doesn't compile.
 */
sealed interface SettingsEntry {

    /** Lists every app, to hide it from the home screen or show it again. */
    data object HideApps : SettingsEntry

    /** Opens the editor of the home screen's appearance. */
    data object Appearance : SettingsEntry

    /** Selects the VPN application shortcut. */
    data object Vpn : SettingsEntry

    /** Save, restore or import a home screen layout. */
    data object Layouts : SettingsEntry

    data object Folders : SettingsEntry

    /** Prepare bounded, lossless wallpaper display copies. */
    data object OptimizeWallpapers : SettingsEntry

    /** Choose which active Android notifications Luncher shows. */
    data object Notifications : SettingsEntry

    /** On-demand device memory and storage information. */
    data object DeviceStatus : SettingsEntry

    /** Optional local smart home side panel. */
    data object SmartHome : SettingsEntry

    /** User-selected applications stopped on boot or after returning Home. */

    /** User-confirmed device restart via optional privileged service. */
    data object RestartShield : SettingsEntry

    /** Opens NVIDIA's remote-locator feature. */
    data object FindRemote : SettingsEntry

    /** Opens the device's own settings app. */
    data object SystemSettings : SettingsEntry
}
