package com.luncher.launcher.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AdvancedDiagnosticsTest {
    @Test fun pssIgnoresRssAndGroupsPackageProcesses() {
        val output = """
            Applications Memory Usage (in Kilobytes):
            Total RSS by process:
                266,016K: com.luncher.launcher.shield (pid 11812 state 2 oom 0 / activities)
            Total PSS by process:
                221,020K: system (pid 3739 state 0 oom -900)
                211,730K: com.luncher.launcher.shield (pid 11812 state 2 oom 0 / activities)
                 35,100K: com.example.app (pid 11124 state 19 oom 915)
                 14,900K: com.example.app:background (pid 11294 state 19 oom 925)
            Total PSS by OOM adjustment:
                500,000K: system (pid 3739 state 0 oom -900)
        """.trimIndent()
        assertEquals(
            listOf(
                AdvancedDiagnostics.Row("system", 221020L * 1024),
                AdvancedDiagnostics.Row("com.luncher.launcher.shield", 211730L * 1024),
                AdvancedDiagnostics.Row("com.example.app", 50000L * 1024)
            ), AdvancedDiagnostics.parsePss(output)
        )
    }

    @Test fun playbackCandidatesRequireEveryObservedProcessToBeCached() {
        val output="""
            Total PSS by process:
                10,000K: com.example.cached (pid 1 state 19 oom 950)
                15,000K: com.example.cached:background (pid 2 state 16 oom 900)
                20,000K: com.example.active (pid 3 state 19 oom 950)
                25,000K: com.example.active:service (pid 4 state 4 oom 200)
                5,000K: com.example.missing (pid 5)
                3,000K: com.example.previous (pid 6 state 15 oom 900)
                7,000K: com.example.service (pid 7 state 19 oom 500)
            Total PSS by OOM adjustment:
        """.trimIndent()
        assertEquals(setOf("com.example.cached"),AdvancedDiagnostics.parseCachedPackages(output))
        assertEquals(emptySet<String>(),AdvancedDiagnostics.parseCachedPackages(output.substringBefore("Total PSS by OOM adjustment:")))
    }

    @Test fun permissionDenialAndRssOnlyAreUnavailable() {
        assertNull(AdvancedDiagnostics.parsePss("Permission Denial: can't dump meminfo"))
        assertNull(AdvancedDiagnostics.parsePss("Total RSS by process:\n123K: proc (pid 7)"))
        assertNull(AdvancedDiagnostics.parseTemperatures("Permission Denial"))
    }

    @Test fun temperaturePrefersActualHalAndHottestCpuCore() {
        val output = """
            Thermal Status: 0
            Cached temperatures:
                Temperature{mValue=99.0, mType=1, mName=GPU, mStatus=0}
            HAL Ready: true
            Current temperatures from HAL:
                Temperature{mValue=42.500004, mType=0, mName=CPU0, mStatus=0}
                Temperature{mValue=42.500004, mType=0, mName=CPU1, mStatus=0}
                Temperature{mValue=41.500004, mType=1, mName=GPU, mStatus=0}
                Temperature{mValue=-999.0, mType=0, mName=CPU2, mStatus=0}
            Current cooling devices from HAL:
                CoolingDevice{mValue=0, mType=0, mName=FAN}
        """.trimIndent()
        val temps = AdvancedDiagnostics.parseTemperatures(output)!!
        assertEquals(42.5f, temps.cpu!!, 0.001f)
        assertEquals(41.5f, temps.gpu!!, 0.001f)
        assertEquals(0L, temps.fanState!!)
    }

    @Test fun onlyExactNonnegativeHalFanStateIsReported() {
        val fanOnly=AdvancedDiagnostics.parseTemperatures("Current cooling devices from HAL:\nCoolingDevice{mValue=2, mType=0, mName=FAN}")!!
        assertEquals(2L,fanOnly.fanState!!)
        assertNull(fanOnly.cpu)
        assertNull(AdvancedDiagnostics.parseTemperatures("Current cooling devices from HAL:\nCoolingDevice{mValue=-1, mType=0, mName=FAN}"))
        assertNull(AdvancedDiagnostics.parseTemperatures("Current cooling devices from HAL:\nCoolingDevice{mValue=2, mType=1, mName=FAN}"))
        assertNull(AdvancedDiagnostics.parseTemperatures("CoolingDevice{mValue=2, mType=0, mName=FAN}"))
    }

    @Test fun malformedHalFieldsDoNotPoisonOtherSensorsOrPss() {
        val broken="Current temperatures from HAL:\nTemperature{mValue=bad, mType=0, mName=CPU0, mStatus=0}\nCurrent cooling devices from HAL:\nCoolingDevice{mValue=0, mType=0, mName=FAN}"
        val result=AdvancedDiagnostics.parseTemperatures(broken)!!
        assertNull(result.cpu)
        assertEquals(0L,result.fanState!!)
        assertEquals(listOf(AdvancedDiagnostics.Row("com.example.app",1024L)),
            AdvancedDiagnostics.parsePss("Total PSS by process:\n1K: com.example.app (pid 1 state 19 oom 950)\nTotal PSS by OOM adjustment:"))
    }

    @Test fun missingTemperatureTypeIsNotInvented() {
        val result = AdvancedDiagnostics.parseTemperatures("Cached temperatures:\nTemperature{mValue=41.0, mType=1, mName=GPU, mStatus=0}\nHAL Ready: true")!!
        assertNull(result.cpu)
        assertEquals(41f, result.gpu!!, 0.001f)
    }
}
