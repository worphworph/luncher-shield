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
    @Test fun panelActionCentersTextVerticallyWithoutCenteringHorizontally() {
        val controller=Robolectric.buildActivity(DeviceStatusActivity::class.java).create()
        val activity=controller.get()
        try {
            val row=activity.panelAction("Sort: RAM",android.graphics.Color.WHITE) {}
            val label=row.getChildAt(0) as TextView
            val exact=android.view.View.MeasureSpec.EXACTLY
            row.measure(android.view.View.MeasureSpec.makeMeasureSpec(360,exact),android.view.View.MeasureSpec.makeMeasureSpec(100,exact))
            row.layout(0,0,360,100)
            assertEquals(android.view.Gravity.START, label.gravity and android.view.Gravity.RELATIVE_HORIZONTAL_GRAVITY_MASK)
            assertEquals(row.height/2f,(label.top+label.bottom)/2f,1f)
        } finally { controller.destroy() }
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
    @Test fun tabSwitchReusesTheSamePanelViewRatherThanRebuilding() {
        val controller=Robolectric.buildActivity(DeviceStatusActivity::class.java).create()
        val activity=controller.get()
        val root=activity.findViewById<ViewGroup>(android.R.id.content).getChildAt(0) as LinearLayout
        val nav=root.getChildAt(1) as LinearLayout
        val scroll=root.getChildAt(3) as ScrollView
        val apps=scroll.getChildAt(0)
        nav.getChildAt(1).performClick()
        val ram=scroll.getChildAt(0)
        nav.getChildAt(2).performClick()
        val usb=scroll.getChildAt(0)
        nav.getChildAt(0).performClick()
        org.junit.Assert.assertSame(apps,scroll.getChildAt(0))
        nav.getChildAt(1).performClick()
        org.junit.Assert.assertSame(ram,scroll.getChildAt(0))
        nav.getChildAt(2).performClick()
        org.junit.Assert.assertSame(usb,scroll.getChildAt(0))
        controller.destroy()
    }
    @Test fun shizukuPreferenceDefaultsAutoAndPersistsModesWithoutServerAction() {
        val context=RuntimeEnvironment.getApplication()
        val store=context.getSharedPreferences("device_diagnostics",android.content.Context.MODE_PRIVATE)
        store.edit().clear().commit()
        try {
            assertEquals(DeviceShizukuPreference.Mode.AUTO,DeviceShizukuPreference(context).mode)
            assertTrue(DeviceShizukuPreference(context).enabled)
            DeviceShizukuPreference(context).mode=DeviceShizukuPreference.Mode.OFF
            assertEquals(DeviceShizukuPreference.Mode.OFF,DeviceShizukuPreference(context).mode)
            assertTrue(!DeviceShizukuPreference(context).enabled)
            DeviceShizukuPreference(context).mode=DeviceShizukuPreference.Mode.ALWAYS
            assertEquals(DeviceShizukuPreference.Mode.ALWAYS,DeviceShizukuPreference(context).mode)
            assertTrue(DeviceShizukuPreference(context).enabled)
            DeviceShizukuPreference(context).mode=DeviceShizukuPreference.Mode.AUTO
            assertEquals(DeviceShizukuPreference.Mode.AUTO,DeviceShizukuPreference(context).mode)
            assertTrue(DeviceShizukuPreference(context).enabled)
        } finally { store.edit().clear().commit() }
    }
    @Test fun globalSearchJoinsOnlyExactPackageAndDoesNotDuplicateAmbiguousProcesses() {
        val known=setOf("com.example.app","com.other")
        assertEquals("com.example.app",DeviceGlobalSearch.appFor("com.example.app:worker",listOf(),known))
        assertEquals("com.example.app",DeviceGlobalSearch.appFor("other-process",listOf("com.example.app:worker"),known))
        org.junit.Assert.assertNull(DeviceGlobalSearch.appFor("native",listOf("com.example.app:worker","com.other"),known))
        org.junit.Assert.assertNull(DeviceGlobalSearch.appFor("com.example.application",listOf(),known))
        assertTrue(DeviceGlobalSearch.matches("  WORKER ",listOf("com.example.app:worker")))
        assertTrue(DeviceGlobalSearch.matches("Shizuku",listOf(DeviceShizukuPreference.MANAGER_PACKAGE)))
    }
    @Test fun localAdbOnlyRecognizesExactShellOwnedShizukuServer() {
        val output="PID USER NAME\n123 shell shizuku_server\n124 root shizuku_server\n125 shell shizuku_server_helper\n126 u0_a12 moe.shizuku.privileged.api"
        assertEquals(setOf(123),LocalShizukuLifecycle.parseServerPids(output))
        org.junit.Assert.assertNull(LocalShizukuLifecycle.parseServerPids("unavailable"))
    }
    @Test fun autoStopCheckboxColumnIsAlignedBeforeAnyFocusOrSecondMeasurement() {
        val context=RuntimeEnvironment.getApplication()
        val short=AutoStopAppsEditor.ChoiceRow(context).apply { title.text="App"; ram.text="—" }
        val long=AutoStopAppsEditor.ChoiceRow(context).apply {
            title.text="A very long application name (com.example.application.with.a.long.package.name)"
            ram.text="1024 MiB"
        }
        val width=600
        for(row in listOf(short,long)) {
            row.measure(android.view.View.MeasureSpec.makeMeasureSpec(width,android.view.View.MeasureSpec.AT_MOST),android.view.View.MeasureSpec.makeMeasureSpec(0,android.view.View.MeasureSpec.UNSPECIFIED))
            assertEquals(width,row.measuredWidth)
            row.layout(0,0,width,row.measuredHeight)
            assertEquals(width-row.paddingRight,row.box.right)
        }
        assertEquals(short.box.left,long.box.left)
        assertEquals(short.ram.right,long.ram.right)
        // A final width pass can widen a row after an intrinsic ListView measurement.
        short.layout(0,0,width+40,short.measuredHeight)
        assertEquals(width+40-short.paddingRight,short.box.right)
    }

    @Test
    @org.robolectric.annotation.GraphicsMode(org.robolectric.annotation.GraphicsMode.Mode.NATIVE)
    fun autoStopFocusedTextContrastsWithNativeSelectedBackground() {
        val context=RuntimeEnvironment.getApplication()
        val dark=android.graphics.Color.rgb(50,50,50)
        val light=android.graphics.Color.WHITE
        val selector=android.graphics.drawable.StateListDrawable().apply {
            addState(intArrayOf(android.R.attr.state_selected),android.graphics.drawable.ColorDrawable(dark))
            addState(intArrayOf(),android.graphics.drawable.ColorDrawable(light))
        }
        assertEquals(light,AutoStopAppsEditor.focusedChoiceText(selector,context,light))
        val onLight=AutoStopAppsEditor.focusedChoiceText(
            android.graphics.drawable.ColorDrawable(light),context,dark)
        assertEquals(0xff141515.toInt(),onLight) // The shared readable near-black role, not pure black.
        assertTrue(com.luncher.domain.appearance.adaptiveContrast(onLight,light)>=4.5)
        assertEquals(light,AutoStopAppsEditor.focusedChoiceText(null,context,dark))
    }
    @Test fun autoStopCheckedMarkKeepsOriginalOrangeOnFocusedRows() {
        val context=RuntimeEnvironment.getApplication()
        val white=android.graphics.Color.WHITE
        val black=android.graphics.Color.BLACK
        val orange=0xffff7043.toInt()
        val tint=AutoStopAppsEditor.choiceCheckboxColors(context,black,white)
        assertEquals(orange,tint.getColorForState(intArrayOf(android.R.attr.state_checked),black))
        assertEquals(orange,tint.getColorForState(intArrayOf(android.R.attr.state_checked,android.R.attr.state_selected),black))
        assertEquals(white,tint.getColorForState(intArrayOf(android.R.attr.state_selected),black))
        assertEquals(black,tint.defaultColor)
    }
}
