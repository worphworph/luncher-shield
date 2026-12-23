package com.luncher.launcher.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DeviceBreakdownTest {
    @Test fun topFiveAndOtherCoverAllMeasuredBytes() {
        val input=(1L..7L).map { DeviceBreakdown.Entry("App "+it,it*1024) }
        val result=DeviceBreakdown.calculate(input)!!
        assertEquals(28*1024L,result.total)
        assertEquals(6,result.entries.size)
        assertEquals(listOf("App 7","App 6","App 5","App 4","App 3","Other (2)"),result.entries.map { it.title })
        assertEquals(3*1024L,result.entries.last().bytes)
        assertEquals(1.0,result.entries.sumOf(result::fraction),.000001)
        assertEquals(.25,result.fraction(result.entries.first()),.000001)
    }

    @Test fun smallerDataSetDoesNotInventOtherOrZeroSlices() {
        val result=DeviceBreakdown.calculate(listOf(DeviceBreakdown.Entry("Measured",300),DeviceBreakdown.Entry("Missing",0)))!!
        assertEquals(listOf(DeviceBreakdown.Entry("Measured",300)),result.entries)
        assertEquals(1.0,result.fraction(result.entries.first()),.000001)
    }

    @Test fun unavailableAndOverflowDoNotMakeMisleadingDenominator() {
        assertNull(DeviceBreakdown.calculate(emptyList()))
        assertNull(DeviceBreakdown.calculate(listOf(DeviceBreakdown.Entry("Missing",-1))))
        assertNull(DeviceBreakdown.calculate(listOf(DeviceBreakdown.Entry("A",Long.MAX_VALUE),DeviceBreakdown.Entry("B",1))))
    }
    @Test fun dynamicVisibleRowsCoverAllBytesAndOtherCounts() {
        val input=(1L..20L).map { DeviceBreakdown.Entry("App $it",it*1024) }
        val result=DeviceBreakdown.fit(input,12)!!
        assertEquals(12,result.entries.size)
        assertEquals("Other (9)",result.entries.last().title)
        assertEquals(45*1024L,result.entries.last().bytes)
        assertEquals(210*1024L,result.total)
        assertEquals(1.0,result.entries.sumOf(result::fraction),.000001)
        assertEquals(20,DeviceBreakdown.fit(input,24)!!.entries.size)
        assertEquals(1,DeviceBreakdown.fit(input,1)!!.entries.size)
    }
}
