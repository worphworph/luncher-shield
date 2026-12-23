package com.luncher.launcher.settings

import android.graphics.drawable.GradientDrawable
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.luncher.launcher.testing.TV_1080P
import com.luncher.launcher.ui.ListEntry
import com.luncher.launcher.ui.PopupAppearance
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "en-rUS-$TV_1080P")
class DeviceStatusDashboardTest {
    @Test fun `dashboard shares popup radius but uses independent typography and directional navigation`() {
        val context=RuntimeEnvironment.getApplication()
        val old=PopupAppearance.readStored(context)
        try {
            PopupAppearance.save(context,old.copy(radius=21,textScalePercent=120,rowSpacingDp=8))
            // Construct the screen without starting it: no actual device sampling or worker.
            val controller=Robolectric.buildActivity(DeviceStatusActivity::class.java).create()
            val activity=controller.get()
            val content=activity.findViewById<ViewGroup>(android.R.id.content)
            val root=content.getChildAt(0) as LinearLayout
            val navigation=root.getChildAt(1) as LinearLayout
            val scroll=root.getChildAt(3) as ScrollView
            val entries=(0 until navigation.childCount).map { navigation.getChildAt(it) as ListEntry }
            assertEquals(listOf("Internal Storage","RAM","USB"),
                entries.map { ((it.getChildAt(0) as LinearLayout).getChildAt(1) as TextView).text.toString() })
            val expectedRadius=21*activity.resources.displayMetrics.density
            assertEquals(expectedRadius,(root.background as GradientDrawable).cornerRadius,.5f)
            entries.forEach {
                assertEquals(expectedRadius,it.corner,.5f)
                assertEquals(scroll.id,it.nextFocusDownId)
                assertEquals(android.util.TypedValue.applyDimension(android.util.TypedValue.COMPLEX_UNIT_SP,16f,activity.resources.displayMetrics),((it.getChildAt(0) as LinearLayout).getChildAt(1) as TextView).textSize,.6f)
            }
            entries.zipWithNext().forEach { (left,right) ->
                assertEquals(right.id,left.nextFocusRightId)
                assertEquals(left.id,right.nextFocusLeftId)
            }
            assertTrue(entries.first().isActivated)
            assertTrue(entries.all { it.visibility==android.view.View.VISIBLE })
            assertEquals(entries.first().id,scroll.nextFocusUpId)
            controller.destroy()
        } finally { PopupAppearance.save(context,old) }
    }

    @Test fun `light and dark cards use explicit composited surfaces and readable text`() {
        val context=RuntimeEnvironment.getApplication()
        val old=PopupAppearance.readStored(context)
        try {
            for(color in listOf(android.graphics.Color.WHITE,android.graphics.Color.BLACK)) {
                PopupAppearance.save(context,old.copy(color=color,opacity=95))
                val controller=Robolectric.buildActivity(DeviceStatusActivity::class.java).create()
                val activity=controller.get()
                val root=activity.findViewById<ViewGroup>(android.R.id.content).getChildAt(0) as LinearLayout
                val scroll=root.getChildAt(3) as ScrollView
                val dashboard=scroll.getChildAt(0) as LinearLayout
                val card=(dashboard.getChildAt(0) as LinearLayout).getChildAt(0) as LinearLayout
                val colorDrawn=(card.background as GradientDrawable).color!!.defaultColor
                val title=(card.getChildAt(0) as TextView).currentTextColor
                assertEquals(255,android.graphics.Color.alpha(colorDrawn))
                assertTrue(com.luncher.domain.appearance.adaptiveContrast(title,colorDrawn)>=4.5)
                controller.destroy()
            }
        } finally { PopupAppearance.save(context,old) }
    }
    @Test fun compactChartScalesOnlyWhenMeasuredLegendRequiresIt() {
        // 960x540 dp Shield; actual panel height after navigation and padding.
        // At font scale 1.15 the measured legend and headings reserve their actual pixels.
        assertEquals(264,DeviceChartViewport.diameter(264,700,92,180,88))
        assertEquals(218,DeviceChartViewport.diameter(264,490,92,180,88))
    }
    @Test fun overviewGaugeHasNoSquareSurface() {
        val controller=Robolectric.buildActivity(DeviceStatusActivity::class.java).create()
        val activity=controller.get()
        val method=DeviceStatusActivity::class.java.declaredMethods.first { it.name=="overviewResource" }
        method.isAccessible=true
        val icon=requireNotNull(method.parameterTypes[1].enumConstants).first()
        val card=method.invoke(activity,"Storage",icon,1000000L,400000L,"Free",1,null) as LinearLayout
        val gauge=card.getChildAt(1) as android.widget.FrameLayout
        org.junit.Assert.assertNull(gauge.background)
        assertTrue(card.minimumHeight>0)
        controller.destroy()
    }
    @Test fun paneUsesMeasuredViewportAndOnlyActualMargins() {
        assertEquals(680,DeviceChartViewport.paneHeight(720,24,16))
        assertEquals(592,DeviceChartViewport.paneHeight(720,112,16))
        assertEquals(1,DeviceChartViewport.paneHeight(0,24,16))
    }
    @Test fun measuredViewportExpandsLegendWithoutShrinkingApprovedDonut() {
        val layout=DeviceChartViewport.legendLayout(600,264,88,28,24)
        assertEquals(264,layout.diameter)
        assertEquals(12,layout.rows)
        assertEquals(2,DeviceChartViewport.legendLayout(600,264,88,28,2).rows)
    }
}
