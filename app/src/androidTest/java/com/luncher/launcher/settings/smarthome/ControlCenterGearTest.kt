package com.luncher.launcher.settings.smarthome

import android.content.Context
import android.content.Intent
import android.os.SystemClock
import android.util.AtomicFile
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import com.luncher.launcher.home.HomeActivity
import com.luncher.launcher.settings.DeviceStatusActivity
import com.luncher.launcher.settings.SettingsActivity
import com.luncher.launcher.testing.waitForFocus
import com.luncher.launcher.testing.waitForHomeScreen
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** Emulator config only; no LAN command, account pairing, or device restart. */
@RunWith(AndroidJUnit4::class)
class ControlCenterGearTest {
    private val instrumentation=InstrumentationRegistry.getInstrumentation()
    private val context=ApplicationProvider.getApplicationContext<Context>()
    private val device by lazy { UiDevice.getInstance(instrumentation) }
    private fun write(file:AtomicFile,bytes:ByteArray) {
        val stream=file.startWrite()
        try {stream.write(bytes);file.finishWrite(stream)} catch(e:Exception){file.failWrite(stream);throw e}
    }
    private fun awaitText(text:String) = assertTrue("Missing $text",device.wait(Until.hasObject(By.text(text)),5000))
    private fun focusedText(text:String) {
        val timeout=SystemClock.uptimeMillis()+5000
        while(SystemClock.uptimeMillis()<timeout) {
            if(runCatching { device.findObject(By.text(text))?.isFocused==true }.getOrDefault(false)) return
            SystemClock.sleep(50)
        }
        fail("Focus did not reach $text")
    }

    @Test fun gearOpensControlCenterWithSmartHomeOffAndHiddenActionsRemainAccessible() {
        val file=AtomicFile(File(context.noBackupFilesDir,"smart-home.json"))
        val previous=runCatching { file.readFully() }.getOrNull()
        val config=previous?.let { JSONObject(it.toString(Charsets.UTF_8)) } ?: JSONObject()
        config.put("enabled",false)
        config.put("quickActions",JSONArray(listOf("APPEARANCE")))
        config.put("appearance",JSONObject().put("widthPercent",20))
        write(file,config.toString().toByteArray(Charsets.UTF_8))
        try {
            device.pressHome();waitForHomeScreen()
            // The fresh Android TV AVD still has Google's launcher as its default home.
            // Start Luncher's real HomeActivity explicitly; do not change system defaults.
            context.startActivity(Intent(context,HomeActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            waitForFocus(HomeActivity::class.java)
            instrumentation.runOnMainSync {
                val activity=ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED)
                    .filterIsInstance<HomeActivity>().single()
                assertTrue(activity.findViewById<View>(com.luncher.launcher.home.R.id.home_settings).requestFocus())
            }
            run {
                device.pressDPadCenter();waitForFocus(SettingsActivity::class.java)
                awaitText("Control Center");awaitText("Appearance");awaitText("Launcher setup")
                assertFalse(device.hasObject(By.res(context.packageName,"settings_entries")))
                assertFalse(device.hasObject(By.text("Device controls")))
                SystemClock.sleep(250)
                val displayWidth=device.displayWidth
                instrumentation.runOnMainSync {
                    val activity=ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED)
                        .filterIsInstance<SettingsActivity>().single()
                    val host=activity.findViewById<ViewGroup>(android.R.id.content).getChildAt(0) as ViewGroup
                    val panel=host.getChildAt(0)
                    val density=activity.resources.displayMetrics.density
                    val expected=(displayWidth*.202f).toInt().coerceIn((180*density).toInt(),(420*density).toInt()).coerceAtMost(displayWidth)
                    val position=IntArray(2);panel.getLocationOnScreen(position)
                    println("V42_GEAR width=${panel.width} expected=$expected display=$displayWidth rightGap=${displayWidth-position[0]-panel.width}")
                    assertEquals(expected,panel.width)
                    assertTrue("Panel remains at right edge",displayWidth-position[0]-panel.width in 0..(20*density).toInt())
                }
                focusedText("Appearance");device.pressDPadDown();focusedText("Launcher setup")
                device.pressDPadCenter();awaitText("Launcher setup");focusedText("Hide apps")
                device.pressDPadDown();focusedText("Create folder tile")
                device.pressDPadCenter();assertTrue(device.wait(Until.hasObject(By.res("android:id/button1")),5000))
                device.pressBack()
                if(device.hasObject(By.res("android:id/button1"))) device.pressBack()
                focusedText("Create folder tile")
                for(label in listOf("Layouts","Graphics optimization","Smart Home configuration","System Settings","Device Status")) {
                    device.pressDPadDown();focusedText(label)
                }
                device.pressDPadCenter();waitForFocus(DeviceStatusActivity::class.java)
                awaitText("Refresh")
                device.pressBack();waitForFocus(HomeActivity::class.java)
                assertFalse(device.hasObject(By.res(context.packageName,"settings_entries")))
                val saved=JSONObject(file.readFully().toString(Charsets.UTF_8))
                assertFalse(saved.optBoolean("enabled"));assertEquals("[\"APPEARANCE\"]",saved.getJSONArray("quickActions").toString())
            }
        } finally {
            if(previous!=null) write(file,previous) else file.delete()
            device.pressHome()
        }
    }

    @Test fun realDebridHeaderOnlyIconFocusableAndNeighborsRetained() {
        ActivityScenario.launch(DeviceStatusActivity::class.java).use { scenario ->
            waitForFocus(DeviceStatusActivity::class.java);awaitText("Refresh")
            scenario.onActivity { activity ->
                val icon=activity.findViewById<View>(com.luncher.launcher.settings.R.id.settings_rd_footer)
                val label=activity.findViewById<TextView>(com.luncher.launcher.settings.R.id.settings_rd_status)
                assertNotNull(icon);assertNotNull(label)
                assertTrue(icon.isFocusable && icon.isClickable);assertFalse(label.isFocusable || label.isClickable)
                val header=icon.parent as ViewGroup
                val idx=header.indexOfChild(icon)
                val bell=header.getChildAt(idx-1) as ViewGroup
                assertEquals("notification-config",bell.tag)
                val glyph=(icon as ViewGroup).getChildAt(0)
                val bellGlyph=bell.getChildAt(0)
                assertEquals(bellGlyph.width,glyph.width);assertEquals(bellGlyph.height,glyph.height)
                assertTrue(glyph is android.widget.ImageView)
                assertTrue(glyph.width>0 && glyph.height>0)
                val bitmap=android.graphics.Bitmap.createBitmap(glyph.width,glyph.height,android.graphics.Bitmap.Config.ARGB_8888)
                glyph.draw(android.graphics.Canvas(bitmap))
                var green=0;var blue=0
                for(y in 0 until bitmap.height) for(x in 0 until bitmap.width) {
                    val c=bitmap.getPixel(x,y)
                    if(android.graphics.Color.alpha(c)<180) continue
                    val red=android.graphics.Color.red(c);val g=android.graphics.Color.green(c);val b=android.graphics.Color.blue(c)
                    if(kotlin.math.abs(red-184)<=12 && kotlin.math.abs(g-217)<=12 && kotlin.math.abs(b-149)<=12) green++
                    if(kotlin.math.abs(red-159)<=12 && kotlin.math.abs(g-209)<=12 && kotlin.math.abs(b-236)<=12) blue++
                }
                val bytes=java.io.ByteArrayOutputStream().use { out ->
                    bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG,100,out);out.toByteArray()
                }
                println("V43_RD_RENDER size=${bitmap.width}x${bitmap.height} green=$green blue=$blue png=${android.util.Base64.encodeToString(bytes,android.util.Base64.NO_WRAP)}")
                bitmap.recycle()
                assertTrue("Authentic colored graphic rendered",green>0 && blue>0)
                assertSame(label,header.getChildAt(idx+1))
                assertEquals("global-search",header.getChildAt(idx+3).tag)
                assertEquals(android.util.TypedValue.applyDimension(android.util.TypedValue.COMPLEX_UNIT_SP,13f,activity.resources.displayMetrics),label.textSize,0.1f)
                assertTrue(icon.requestFocus())
            }
            device.pressDPadRight()
            assertTrue(device.wait(Until.hasObject(By.desc("Search apps and processes").focused(true)),5000))
        }
    }
}
