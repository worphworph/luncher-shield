package com.luncher.launcher.settings

import org.junit.Assert.*
import org.junit.Test

class AutoStopPolicyTest {
    @Test fun onlyCoreAndCurrentLauncherAreBlocked() {
        val own="com.luncher.launcher.shield"
        for(name in listOf("com.android.vending","com.google.android.apps.mediashell","com.google.android.tvrecommendations","com.google.android.katniss","com.termux","org.tvbridge.browser.gecko.dev","com.google.android.gms","com.vendor.vpn","com.vendor.system")) {
            assertTrue(AutoStopPolicy.isAllowed(name,own))
            assertNull(AutoStopPolicy.blockedReason(name,own,own,true,10123,false))
        }
        assertFalse(AutoStopPolicy.isAllowed("com.android.vending; echo bad",own))
        assertFalse(AutoStopPolicy.isAllowed(own,own))
        assertEquals(AutoStopPolicy.BlockReason.PROTECTED,AutoStopPolicy.blockedReason(own,own,own,true,10123,false))
        assertEquals(AutoStopPolicy.BlockReason.PROTECTED,AutoStopPolicy.blockedReason("com.other.home",own,"com.other.home",true,10123,false))
        assertEquals(AutoStopPolicy.BlockReason.CRITICAL,AutoStopPolicy.blockedReason("com.android.systemui",own,own,true,10123,false))
        assertEquals(AutoStopPolicy.BlockReason.CRITICAL,AutoStopPolicy.blockedReason("com.android.core",own,own,true,1000,false))
        assertEquals(AutoStopPolicy.BlockReason.CRITICAL,AutoStopPolicy.blockedReason("com.vendor.persistent",own,own,true,10123,true))
        assertEquals(AutoStopPolicy.BlockReason.DISABLED,AutoStopPolicy.blockedReason("com.vendor.disabled",own,own,false,10123,false))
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
