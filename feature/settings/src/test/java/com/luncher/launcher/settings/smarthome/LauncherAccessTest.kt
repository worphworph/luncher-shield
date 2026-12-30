package com.luncher.launcher.settings.smarthome

import org.junit.Assert.*
import org.junit.Test

class LauncherAccessTest {
    @Test fun allSettingsRemainReachableWithAnyQuickList() {
        for(quick in listOf(emptyList(),QuickAction.defaults,listOf(QuickAction.APPEARANCE),
            listOf(QuickAction.DEVICE_CONTROLS,QuickAction.LAYOUTS))) {
            for(enabled in listOf(false,true)) {
                val root=launcherQuickActions(quick,enabled)
                val nested=launcherSetupEntries(quick,true)
                assertTrue(QuickAction.LAUNCHER_SETUP in root)
                assertTrue((root+nested).containsAll(launcherPrimaryActions+launcherSetupActions))
                assertEquals(root.distinct(),root)
                if(!enabled) assertFalse(QuickAction.DEVICE_CONTROLS in root)
            }
        }
    }
    @Test fun hotkeySetupRemainsUnchanged() {
        assertEquals(launcherSetupActions,launcherSetupEntries(emptyList(),false))
    }
}
