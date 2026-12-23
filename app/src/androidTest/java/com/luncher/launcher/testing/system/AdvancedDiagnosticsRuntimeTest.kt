package com.luncher.launcher.testing.system

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test
import org.junit.runner.RunWith

/** Run on Android itself: host JVM regex behavior is not sufficient to verify Android ICU. */
@RunWith(AndroidJUnit4::class)
class AdvancedDiagnosticsRuntimeTest {
    @Test fun halAndPssParsersLoadOnAndroid() {
        val type=Class.forName("com.luncher.launcher.settings.AdvancedDiagnostics")
        val instance=type.getField("INSTANCE").get(null)
        val sensors=type.getMethod("parseTemperatures",String::class.java).invoke(instance,
            "Current temperatures from HAL:\nTemperature{mValue=42.0, mType=0, mName=CPU0, mStatus=0}\nCurrent cooling devices from HAL:\nCoolingDevice{mValue=0, mType=0, mName=FAN}")
        assertNotNull(sensors)
        assertEquals(0L,sensors!!.javaClass.getMethod("getFanState").invoke(sensors))
        val pss=type.getMethod("parsePss",String::class.java).invoke(instance,
            "Total PSS by process:\n1K: com.example.app (pid 1 state 19 oom 950)\nTotal PSS by OOM adjustment:") as List<*>
        assertEquals(1,pss.size)
    }
}
