package com.luncher.launcher.settings

import com.luncher.domain.appearance.adaptiveContrast
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DeviceChartColorsTest {
    @Test fun categoricalSwatchesRemainDistinctOnLightAndDarkCards() {
        for(background in listOf(0xff191b22.toInt(),0xfff2f1ee.toInt())) {
            val colors=(0..17).map { DeviceChartColors.category(background,it) }+DeviceChartColors.category(background,5,true)
            assertEquals(19,colors.distinct().size)
            for(color in colors) assertTrue(adaptiveContrast(color,background)>=3.0)
            val neutral=colors.last()
            assertEquals(neutral ushr 16 and 255,neutral ushr 8 and 255)
            assertEquals(neutral ushr 8 and 255,neutral and 255)
        }
    }

    @Test fun customCardColorsStillHaveReadableSwatches() {
        for(background in listOf(0xff8a713a.toInt(),0xff658a9a.toInt(),0xffa8a3a8.toInt())) {
            for(index in 0..5) assertTrue(adaptiveContrast(DeviceChartColors.category(background,index,index==5),background)>=3.0)
        }
    }

    @Test fun otherIsMarkedByTheGroupingModelNotByAnAppName() {
        val input=(1..6).map { DeviceBreakdown.Entry(if(it==6) "Other (app)" else "App "+it,it.toLong()) }
        val breakdown=DeviceBreakdown.calculate(input)!!
        assertTrue(!breakdown.entries.first().isOther)
        assertTrue(breakdown.entries.last().isOther)
    }
}
