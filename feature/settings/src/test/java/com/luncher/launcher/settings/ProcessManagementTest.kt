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
    @Test fun configuredVpnOnlyBecomesEligibleAfterConfirmedInactiveState() {
        val vpn="com.vpn.free.hotspot.secure.vpnify"
        fun state(observation:DeviceVpnStatus.Observation?)=ProcessManagement.playbackState(
            true,true,vpn,"com.luncher.launcher.shield",null,DeviceVpnStatus.protectedConfiguredVpn(vpn,observation))
        assertTrue(state(DeviceVpnStatus.Observation(DeviceVpnStatus.State.INACTIVE)).visible)
        assertTrue(state(DeviceVpnStatus.Observation(DeviceVpnStatus.State.INACTIVE)).eligible)
        for(observation in listOf(null,DeviceVpnStatus.Observation(DeviceVpnStatus.State.ACTIVE),DeviceVpnStatus.Observation(DeviceVpnStatus.State.SPLIT))) {
            assertTrue(state(observation).visible)
            assertFalse(state(observation).eligible)
        }
        assertFalse(ProcessManagement.playbackState(false,true,vpn,"com.luncher.launcher.shield",null,null).eligible)
    }
    @Test fun actionableFirstRetainsChosenSortWithinBothGroupsAndFreshApproval() {
        val sorted=listOf("system","appB","bridge","appA")
        assertEquals(listOf("appB","appA","system","bridge"),ProcessManagement.actionableFirst(sorted) { it.startsWith("app") })
        assertEquals(setOf("appB"),ProcessManagement.eligibleSelection(setOf("appA","appB"),setOf("appB","newApp")))
    }
    @Test fun moveTargetsOnlyMountedPrivateVolumes() {
        val uuid="0a7e6449-9e19-499e-8e8f-0948d5f03850"
        val volumes=DeviceMove.mountedPrivateVolumes("private mounted null\nprivate:8,3 mounted $uuid\npublic:8,1 mounted 38E5-C1B4\nprivate:8,4 unmounted 00112233-4455-6677-8899-aabbccddeeff")
        assertEquals(setOf("internal",uuid),volumes)
        assertTrue(DeviceMove.allowedTarget(uuid,volumes,"internal"))
        assertFalse(DeviceMove.allowedTarget("38E5-C1B4",volumes,"internal"))
        assertFalse(DeviceMove.allowedTarget(uuid,volumes,uuid))
        assertEquals(uuid,DeviceMove.volumeFromPmPath("package:/mnt/expand/$uuid/app/com.example/base.apk"))
    }
}
