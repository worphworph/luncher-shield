package com.luncher.launcher.apps

import com.luncher.domain.apps.LaunchableApp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
class PreferencesVpnShortcutTest {
    @Test fun `selection persists and changing it notifies the home screen`() {
        val context = RuntimeEnvironment.getApplication()
        val shortcut = PreferencesVpnShortcut(context)
        val app = LaunchableApp("example.vpn", ".Main")
        var updates = 0; shortcut.addListener { updates++ }
        shortcut.save(app)
        assertEquals(app, PreferencesVpnShortcut(context).read())
        shortcut.save(null)
        assertNull(PreferencesVpnShortcut(context).read())
        assertEquals(2, updates)
    }
}
