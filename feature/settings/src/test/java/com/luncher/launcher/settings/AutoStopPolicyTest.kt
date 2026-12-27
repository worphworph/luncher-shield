package com.luncher.launcher.settings

import org.junit.Assert.*
import org.junit.Test

class AutoStopPolicyTest {
    @Test fun onlyApprovedAppKinds() {
        val own="com.luncher.launcher.shield"
        assertTrue(AutoStopPolicy.isAllowed("com.android.vending",own,false))
        assertTrue(AutoStopPolicy.isAllowed("com.google.android.apps.mediashell",own,false))
        assertTrue(AutoStopPolicy.isAllowed("com.google.android.tvrecommendations",own,false))
        assertTrue(AutoStopPolicy.isAllowed("com.vendor.player",own,false,launchableSystem=true))
        assertFalse(AutoStopPolicy.isAllowed("com.google.android.katniss",own,false,launchableSystem=true))
        assertTrue(AutoStopPolicy.isAllowed("com.example.player",own,true))
        assertFalse(AutoStopPolicy.isAllowed("com.android.vending; echo bad",own,true))
        for(name in listOf(own,"com.android.systemui","com.android.tv.settings","com.google.android.gms","com.termux","org.tvbridge.browser.gecko.dev","moe.shizuku.privileged.api"))
            assertFalse(AutoStopPolicy.isAllowed(name,own,true))
        assertFalse(AutoStopPolicy.isAllowed("com.vendor.system",own,false))
    }
    @Test fun onlyActualHome() {
        val own="com.luncher.launcher.shield"
        assertTrue(AutoStopPolicy.homeInForeground("mResumedActivity: ActivityRecord{ff u0 "+own+"/com.luncher.launcher.home.HomeActivity t6}",own))
        assertFalse(AutoStopPolicy.homeInForeground("mResumedActivity: ActivityRecord{ff u0 "+own+"/com.luncher.launcher.settings.SettingsActivity t6}",own))
        assertFalse(AutoStopPolicy.homeInForeground("mResumedActivity: ActivityRecord{ff u0 com.android.vending/.Main t6}",own))
    }
    @Test fun triggersOnlySelectedTargets() {
        val selected=setOf("com.android.vending","com.example.player")
        assertEquals(selected,AutoStopPolicy.targets(selected,true,null))
        assertEquals(setOf("com.android.vending"),AutoStopPolicy.targets(selected,false,"com.android.vending"))
        assertTrue(AutoStopPolicy.targets(selected,false,"com.example.other").isEmpty())
        assertTrue(AutoStopPolicy.targets(selected,false,null).isEmpty())
    }
}
