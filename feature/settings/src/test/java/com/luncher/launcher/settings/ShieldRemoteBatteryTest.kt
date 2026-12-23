package com.luncher.launcher.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ShieldRemoteBatteryTest {
    @Test fun `requires a matching connected input and one bonded remote`() {
        assertEquals(1,ShieldRemoteBattery.uniqueCandidate(
            listOf("NVIDIA SHIELD Remote","NVIDIA SHIELD Remote"),
            listOf("Headphones","SHIELD Remote","Controller")))
        assertNull(ShieldRemoteBattery.uniqueCandidate(listOf("Virtual keyboard"),listOf("NVIDIA SHIELD Remote")))
        assertNull(ShieldRemoteBattery.uniqueCandidate(listOf("NVIDIA SHIELD Remote"),listOf("SHIELD Remote","NVIDIA SHIELD Remote")))
        assertNull(ShieldRemoteBattery.uniqueCandidate(listOf("NVIDIA SHIELD Remote"),listOf("SHIELD Remote clone","SHIELD Controller")))
    }

    @Test fun `reports only real percentage range including empty battery`() {
        assertEquals(0,ShieldRemoteBattery.validPercent(0))
        assertEquals(100,ShieldRemoteBattery.validPercent(100))
        assertEquals(67,ShieldRemoteBattery.validPercent(67))
        for(value in listOf(null,-1,-100,101,"75")) assertNull(ShieldRemoteBattery.validPercent(value))
    }
}
