package com.luncher.launcher.settings

import org.junit.Assert.assertFalse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ProcessManagementTest {
    @Test fun onlyOtherRealPackageNamesAreEligibleForAppInfo() {
        val own="com.luncher.launcher.shield"
        assertTrue(ProcessManagement.validPackage("com.worphworph.mleankeyboard",own))
        for(name in listOf(own,"system","1234","com.android.systemui","com.android.settings","com.example:service","com.example;rm"))
            assertFalse(name,ProcessManagement.validPackage(name,own))
    }

    @Test fun selectedRowDeterminesActionAndNeverRoutesOwnToAppInfo() {
        val own="com.luncher.launcher.shield"
        assertEquals(ProcessManagement.Route.OWN_RESTART,ProcessManagement.route(own,own))
        assertEquals(ProcessManagement.Route.APP_INFO,ProcessManagement.route("com.worphworph.mleankeyboard",own))
        assertEquals(ProcessManagement.Route.NONE,ProcessManagement.route("system",own))
        assertEquals(ProcessManagement.Route.NONE,ProcessManagement.route("com.android.systemui",own))
    }

    @Test fun cachedVisibilityAndEligibilityAreSeparate() {
        fun state(name:String,ordinary:Boolean=true,cached:Boolean=true)=ProcessManagement.playbackState(cached,ordinary,name,"com.luncher.launcher.shield","org.special.input","org.special.tunnel")
        assertTrue(state("com.stremio.one").visible)
        assertTrue(state("com.stremio.one").eligible)
        assertFalse(state("com.stremio.one",cached=false).visible)
        for(name in listOf("com.termux","org.tvbridge.browser","moe.shizuku.privileged.api","org.special.input","org.special.tunnel","com.luncher.launcher.shield")) {
            assertTrue(name,state(name).visible)
            assertFalse(name,state(name).eligible)
        }
        assertTrue(state("android",ordinary=false).visible)
        assertFalse(state("android",ordinary=false).eligible)
    }
    @Test fun actionableFirstRetainsChosenSortWithinBothGroupsAndFreshApproval() {
        val sorted=listOf("system","appB","bridge","appA")
        assertEquals(listOf("appB","appA","system","bridge"),ProcessManagement.actionableFirst(sorted) { it.startsWith("app") })
        assertEquals(setOf("appB"),ProcessManagement.eligibleSelection(setOf("appA","appB"),setOf("appB","newApp")))
    }
}
