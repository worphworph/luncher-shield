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

    @Test fun missingTemperatureTypeIsNotInvented() {
        val result = AdvancedDiagnostics.parseTemperatures("Cached temperatures:\nTemperature{mValue=41.0, mType=1, mName=GPU, mStatus=0}\nHAL Ready: true")!!
        assertNull(result.cpu)
        assertEquals(41f, result.gpu!!, 0.001f)
    }

    @Test fun separatePidDetailsAndCpuMatchOnlyExactProcess() {
        val raw="""Total PSS by process:
            8,192K: com.example (pid 10 state 16 oom 900)
            1,024K: com.example:worker (pid 11 state 18 oom 900)
            Total PSS by OOM adjustment:"""
        val cpu="""12.5% 10/com.example: 10% user + 2.5% kernel
            1.0% 11/com.other: 1% user"""
        val samples=AdvancedDiagnostics.parseSamples(raw,cpu)
        assertEquals(2,samples.size)
        assertEquals(8192L*1024,samples[0].bytes)
        assertEquals(12.5f,samples[0].cpu!!,0.001f)
        assertNull(samples[1].cpu)
    }
    @Test fun memoryAccountingKeepsMeasuredComponentsSeparate() {
        val item=AdvancedDiagnostics.parseAccounting("Free RAM: 1,000K (100K cached pss + 200K cached kernel + 700K free)\nUsed RAM: 2,000K (1,500K used pss + 500K kernel)\nLost RAM: 20K")!!
        assertEquals(1000L*1024,item.free!!)
        assertEquals(100L*1024,item.cachedPss!!)
        assertEquals(200L*1024,item.cachedKernel!!)
        assertEquals(500L*1024,item.kernelUsed!!)
        assertEquals(20L*1024,item.lost!!)
        assertNull(AdvancedDiagnostics.parseAccounting("unavailable"))
    }
}
