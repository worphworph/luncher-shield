package com.luncher.launcher.settings

import android.os.Bundle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[30])
class DeviceShizukuClientTest {
    @Test fun `legacy preferences migrate without turning off existing always-on users`() {
        assertEquals(DeviceShizukuPreference.Mode.OFF,DeviceShizukuPreference.migrate(false,false))
        assertEquals(DeviceShizukuPreference.Mode.OFF,DeviceShizukuPreference.migrate(false,true))
        assertEquals(DeviceShizukuPreference.Mode.AUTO,DeviceShizukuPreference.migrate(true,false))
        assertEquals(DeviceShizukuPreference.Mode.ALWAYS,DeviceShizukuPreference.migrate(true,true))
    }

    @Test fun `mode survives new preference instance`() {
        val context=org.robolectric.RuntimeEnvironment.getApplication()
        val pref=DeviceShizukuPreference(context)
        for(mode in DeviceShizukuPreference.Mode.entries) {
            pref.mode=mode
            assertEquals(mode,DeviceShizukuPreference(context).mode)
            assertEquals(mode!=DeviceShizukuPreference.Mode.OFF,pref.enabled)
        }
    }

    @Test fun `typed reply preserves measured PSS and optional real sensors`() {
        val reply=Bundle().apply {
            putBoolean("ok",true)
            putStringArrayList("groups",arrayListOf("com.example.app","system"))
            putLongArray("pss",longArrayOf(1024,2048))
            putFloat("cpu",42.5f)
            putLong("fan",0L)
            putStringArrayList("cached",arrayListOf("com.example.app"))
        }
        val result=DeviceShizukuClient.decode(reply)!!
        assertTrue(result.viaShizuku)
        assertEquals(listOf(AdvancedDiagnostics.Row("com.example.app",1024),AdvancedDiagnostics.Row("system",2048)),result.processes)
        assertEquals(42.5f,result.temperatures!!.cpu!!,.01f)
        assertNull(result.temperatures.gpu)
        assertEquals(0L,result.temperatures.fanState!!)
        assertEquals(setOf("com.example.app"),result.cachedPackages)
    }
    @Test fun `missing or inconsistent data never becomes a measured process`() {
        assertNull(DeviceShizukuClient.decode(Bundle()))
        val broken=Bundle().apply {
            putBoolean("ok",true)
            putStringArrayList("groups",arrayListOf("com.example.app","system"))
            putLongArray("pss",longArrayOf(123))
            putFloat("cpu",Float.NaN)
            putLong("fan",-1)
        }
        val result=DeviceShizukuClient.decode(broken)!!
        assertNull(result.processes)
        assertNull(result.temperatures)
    }
}
