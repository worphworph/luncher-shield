package com.luncher.launcher.settings

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ProcessManagementTest {
    @Test fun onlyOtherRealPackageNamesAreEligibleForAppInfo() {
        val own="com.luncher.launcher.shield"
        assertTrue(ProcessManagement.validPackage("com.worphworph.mleankeyboard",own))
        for(name in listOf(own,"system","1234","com.android.systemui","com.android.settings","com.example:service","com.example;rm"))
            assertFalse(name,ProcessManagement.validPackage(name,own))
    }

    @Test fun playbackReportExcludesKnownInfrastructureAndMedia() {
        for(name in listOf("com.stremio.one","com.termux","org.tvbridge.browser","org.vpnify","com.mleankeyboard","com.example.launcher","org.special.input","org.special.tunnel"))
            assertTrue(name,ProcessManagement.protectedForPlayback(name,"org.special.input","org.special.tunnel"))
        assertFalse(ProcessManagement.protectedForPlayback("com.example.game","org.special.input","org.special.tunnel"))
    }
}
