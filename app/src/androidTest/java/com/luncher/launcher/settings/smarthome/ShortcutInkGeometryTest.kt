package com.luncher.launcher.settings.smarthome

import android.app.UiAutomation
import android.content.Context
import android.os.SystemClock
import android.view.KeyEvent
import android.view.View
import android.view.accessibility.AccessibilityManager
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.espresso.Espresso.onView
import androidx.test.espresso.UiController
import androidx.test.espresso.ViewAction
import androidx.test.espresso.matcher.ViewMatchers.hasDescendant
import androidx.test.espresso.matcher.ViewMatchers.isAssignableFrom
import androidx.test.espresso.matcher.ViewMatchers.isDisplayed
import androidx.test.espresso.matcher.ViewMatchers.withText
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Configurator
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.UiScrollable
import androidx.test.uiautomator.UiSelector
import androidx.test.uiautomator.Until
import com.luncher.launcher.settings.SettingsActivity
import com.luncher.launcher.testing.waitForFocus
import com.luncher.launcher.testing.waitForHomeScreen
import com.luncher.launcher.ui.ListEntry
import org.hamcrest.Matcher
import org.hamcrest.Matchers.allOf
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

/** Isolated Android TV emulator only: uses its own accessibility setting, then restores it.
 * No LAN device is configured, paired, or commanded. */
@Suppress("DEPRECATION")
@RunWith(AndroidJUnit4::class)
class ShortcutInkGeometryTest {
    private val instrumentation=InstrumentationRegistry.getInstrumentation()
    private val context=ApplicationProvider.getApplicationContext<Context>()
    private val device by lazy { UiDevice.getInstance(instrumentation) }
    private val flags=UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES

    private fun command(cmd:String):String=instrumentation.getUiAutomation(flags).executeShellCommand(cmd).use { fd ->
        android.os.ParcelFileDescriptor.AutoCloseInputStream(fd).bufferedReader().use { it.readText().trim() }
    }

    private fun hierarchy():String=java.io.ByteArrayOutputStream().use { out ->
        runCatching { device.dumpWindowHierarchy(out) }
        out.toString("UTF-8").take(12000)
    }
    private fun click(text:String) {
        val selector=By.text(java.util.regex.Pattern.compile("^"+java.util.regex.Pattern.quote(text)+"$",java.util.regex.Pattern.CASE_INSENSITIVE))
        if(!device.hasObject(selector)) runCatching { UiScrollable(UiSelector().scrollable(true)).scrollTextIntoView(text) }
        assertTrue("Missing control: $text\n"+hierarchy(),device.wait(Until.hasObject(selector),5000))
        device.findObject(selector).click()
        device.waitForIdle(2000);SystemClock.sleep(120)
    }
    private fun positive() {
        val selector=By.res("android:id/button1")
        if(!device.wait(Until.hasObject(selector),3000) && device.hasObject(By.clazz("android.widget.EditText"))) device.pressBack()
        assertTrue("Missing dialog confirmation\n"+hierarchy(),device.wait(Until.hasObject(selector),5000))
        device.findObject(selector).click()
        device.waitForIdle(2000);SystemClock.sleep(120)
    }
    private fun textInput(value:String) {
        assertTrue(device.wait(Until.hasObject(By.clazz("android.widget.EditText")),5000))
        device.findObject(By.clazz("android.widget.EditText")).text=value
    }
    private fun accessibilityDiagnostic()=command("dumpsys accessibility").lineSequence()
        .filter { it.contains("SmartHome") || it.contains("InputFilter",true) || it.contains("KeyEvent",true) }
        .take(30).joinToString("\n")
    private fun boundService():SmartHomeHotkeyService? {
        val field=SmartHomeHotkeyService::class.java.getDeclaredField("active").apply { isAccessible=true }
        return (field.get(null) as? java.lang.ref.WeakReference<*>)?.get() as? SmartHomeHotkeyService
    }
    private fun diagnostic(service:SmartHomeHotkeyService):String {
        var out=""
        instrumentation.runOnMainSync {
            fun field(name:String):Any?=SmartHomeHotkeyService::class.java.getDeclaredField(name).apply { isAccessible=true }.get(service)
            val config=field("config")!!
            fun configField(name:String)=config.javaClass.getDeclaredField(name).apply { isAccessible=true }.get(config)
            val panel=field("panel") as? View
            out="flags=${service.serviceInfo.flags}; enabled=${configField("enabled")}; key=${configField("key")}; received=${field("receivedAssignedEvents")}; matched=${field("matchedToggles")}; overlayError=${field("lastOverlayFailure")}; attached=${panel?.isAttachedToWindow}"
        }
        return out
    }
    private fun panelView(service:SmartHomeHotkeyService):View?=
        SmartHomeHotkeyService::class.java.getDeclaredField("panel").apply { isAccessible=true }.get(service) as? View
    private fun panelTexts(view:View?):List<android.widget.TextView> = when(view) {
        null -> emptyList()
        is android.widget.TextView -> listOf(view)
        is android.view.ViewGroup -> (0 until view.childCount).flatMap { panelTexts(view.getChildAt(it)) }
        else -> emptyList()
    }
    private fun panelHas(service:SmartHomeHotkeyService,text:String,contains:Boolean=false):Boolean {
        var found=false
        instrumentation.runOnMainSync {
            found=panelTexts(panelView(service)).any {
                val label=it.text.toString();val description=it.contentDescription?.toString()?.removeSuffix(" · selected") ?: ""
                it.isShown && if(contains) label.contains(text) || description.contains(text) else label==text || description==text
            }
        }
        return found
    }
    private fun waitPanel(service:SmartHomeHotkeyService,text:String,timeout:Long=5000,contains:Boolean=false):Boolean {
        val end=SystemClock.uptimeMillis()+timeout
        while(SystemClock.uptimeMillis()<end) {
            if(panelHas(service,text,contains)) return true
            SystemClock.sleep(100)
        }
        return false
    }
    private fun panelBounds(service:SmartHomeHotkeyService,text:String):android.graphics.Rect {
        val bounds=android.graphics.Rect()
        instrumentation.runOnMainSync {
            val views=panelTexts(panelView(service))
            val view=views.firstOrNull { it is android.widget.Button && it.contentDescription?.toString()?.removeSuffix(" · selected")==text }
                ?: views.first { it.text.toString()==text }
            check(view.getGlobalVisibleRect(bounds))
        }
        return bounds
    }
    @Test fun shortcutInkGeometryAndPersistence() {
        val configurator=Configurator.getInstance()
        val previousFlags=configurator.uiAutomationFlags;configurator.setUiAutomationFlags(flags)
        device.pressHome();waitForHomeScreen()
        val priorServices=command("settings get secure enabled_accessibility_services")
        val priorEnabled=command("settings get secure accessibility_enabled")
        val component=context.packageName+"/"+SmartHomeHotkeyService::class.java.name
        val fixtureStore=android.util.AtomicFile(java.io.File(context.noBackupFilesDir,"smart-home.json"))
        val fixture=org.json.JSONObject().put("enabled",true).put("key",KeyEvent.KEYCODE_F9)
        val records=org.json.JSONArray()
        for((i,name) in listOf("Bright","Screen off","Read","Relax","Very low","Nightlight","Dimmed","Sound mode").withIndex()) {
            records.put(org.json.JSONObject().put("name",name).put("icon","star").put("materialIcon",if(i==1) "tv" else "star")
                .put("iconColor",0xff00ff00.toInt()).put("actions",org.json.JSONArray().put(org.json.JSONObject().put("kind","TV_VOLUME").put("value",11))))
        }
        fixture.put("profiles",records)
        fun configure(size:Int,pad:Int,gap:Int) {
            fixture.put("appearance",org.json.JSONObject().put("shortcutTextPercent",size).put("shortcutIconPercent",size)
                .put("shortcutVerticalPadding",pad).put("shortcutIconLabelGap",gap).put("textColor",0xffffc107.toInt()))
            val stream=fixtureStore.startWrite()
            try {stream.write(fixture.toString().toByteArray(Charsets.UTF_8));fixtureStore.finishWrite(stream)}
            catch(e:Exception) {fixtureStore.failWrite(stream);throw e}
        }
        try {
            configure(100,4,3)
            command("settings put secure enabled_accessibility_services "+listOfNotNull(priorServices.takeUnless {it=="null" || it.isBlank()},component).joinToString(":"))
            command("settings put secure accessibility_enabled 1")
            val deadline=SystemClock.uptimeMillis()+10000
            while(boundService()==null && SystemClock.uptimeMillis()<deadline) SystemClock.sleep(100)
            val service=boundService() ?: error("System did not bind service")
            fun toggle() {
                instrumentation.runOnMainSync {
                    val callback=SmartHomeHotkeyService::class.java.getDeclaredMethod("onKeyEvent",KeyEvent::class.java).apply {isAccessible=true}
                    val now=SystemClock.uptimeMillis()
                    assertEquals(true,callback.invoke(service,KeyEvent(now,now,KeyEvent.ACTION_DOWN,KeyEvent.KEYCODE_F9,0)))
                    assertEquals(true,callback.invoke(service,KeyEvent(now,now+100,KeyEvent.ACTION_UP,KeyEvent.KEYCODE_F9,0)))
                }
                SystemClock.sleep(350)
            }
            for((size,pad,gap) in listOf(Triple(100,4,3),Triple(25,0,0),Triple(200,16,12))) {
                configure(size,pad,gap)
                // Reopen against the actual persisted settings, not a disconnected geometry helper.
                instrumentation.runOnMainSync {SmartHomeHotkeyService::class.java.declaredMethods.single {it.name.startsWith("reload") && it.parameterCount==0}.apply {isAccessible=true}.invoke(service)}
                toggle();assertTrue(waitPanel(service,"Bright",10000))
                instrumentation.runOnMainSync {
                    val panel=checkNotNull(panelView(service))
                    for(name in listOf("Bright","Screen off","Nightlight","Very low")) {
                        val tile=panelTexts(panel).first {it.text.toString()==name}
                        assertTrue("Actual tile view",tile.isShown && tile.width>0 && tile.height>0)
                        assertTrue(tile is android.widget.Button)
                        val bitmap=android.graphics.Bitmap.createBitmap(tile.width,tile.height,android.graphics.Bitmap.Config.ARGB_8888)
                        tile.draw(android.graphics.Canvas(bitmap))
                        fun colorBounds(isInk:(Int)->Boolean):android.graphics.Rect {
                            var top=bitmap.height;var left=bitmap.width;var bottom=0;var right=0
                            for(y in 0 until bitmap.height) for(x in 0 until bitmap.width) if(isInk(bitmap.getPixel(x,y))) {
                                top=minOf(top,y);left=minOf(left,x);bottom=maxOf(bottom,y+1);right=maxOf(right,x+1)
                            }
                            return android.graphics.Rect(left,top,right,bottom)
                        }
                        // At 25%, 4px text may consist entirely of partially covered antialiased
                        // pixels. Classify relative foreground chroma, not nearly opaque RGB only.
                        val green=colorBounds {c -> val r=android.graphics.Color.red(c);val g=android.graphics.Color.green(c);val b=android.graphics.Color.blue(c);g-r>16 && g-b>16}
                        val amber=colorBounds {c -> val r=android.graphics.Color.red(c);val g=android.graphics.Color.green(c);val b=android.graphics.Color.blue(c);r-g>8 && g-b>10}
                        if(name=="Bright") java.io.File(context.filesDir,"shortcut-ink-$size.png").outputStream().use { bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG,100,it) }
                        println("SHORTCUT_SCAN $size/$name textSize=${tile.textSize} icon=$green label=$amber")
                        bitmap.recycle()
                        assertFalse("Visible icon ink $name/$size",green.isEmpty);assertFalse("Visible label ink $name/$size",amber.isEmpty)
                        val scale=tile.textSize/(16f*size/100f)
                        val actualGap=amber.top-green.bottom
                        val top=green.top;val bottom=tile.height-amber.bottom
                        println("SHORTCUT_INK $size/$pad/$gap name=$name tile=${tile.width}x${tile.height} icon=$green label=$amber outer=$top/$bottom gap=$actualGap")
                        assertTrue("Equal outer visible margins for $name: $top/$bottom",kotlin.math.abs(top-bottom)<=maxOf(5,(3*scale).toInt()))
                        assertTrue("Nonoverlapping icon and label",actualGap>=0)
                        assertTrue("Both contents are contained",top>=0 && bottom>=0)
                        assertTrue("Measured gap close to setting",actualGap<=gap*scale+5)
                        val layout=checkNotNull(tile.layout)
                        for(line in 0 until layout.lineCount) assertEquals("No truncation",0,layout.getEllipsisCount(line))
                    }
                }
                toggle()
            }
            configure(100,4,3)
            ActivityScenario.launch(SmartHomeSettingsActivity::class.java).use {
                waitForFocus(SmartHomeSettingsActivity::class.java)
                click("Control Center appearance")
                assertTrue(device.wait(Until.hasObject(By.text("Shortcut vertical padding · 4 dp")),5000))
                click("Shortcut vertical padding · 4 dp")
                instrumentation.setInTouchMode(false)
                // Enter the slider and use the remote for the value, then select the positive button.
                fun focused()=device.findObject(By.focused(true))
                for(n in 0..5) {if(focused()?.className=="android.widget.SeekBar") break;device.pressDPadUp();SystemClock.sleep(75)}
                for(n in 0..5) {if(focused()?.className=="android.widget.SeekBar") break;device.pressDPadDown();SystemClock.sleep(75)}
                assertEquals("android.widget.SeekBar",focused()?.className)
                device.pressDPadRight();assertTrue(device.wait(Until.hasObject(By.text("5")),3000))
                for(n in 0..6) {
                    if(focused()?.resourceName=="android:id/button1") break
                    if(focused()?.resourceName=="android:id/button2") device.pressDPadRight() else device.pressDPadDown()
                    SystemClock.sleep(75)
                }
                assertEquals("android:id/button1",focused()?.resourceName)
                device.pressDPadCenter()
                assertTrue(device.wait(Until.hasObject(By.text("Shortcut vertical padding · 5 dp")),5000))
                val saved=org.json.JSONObject(fixtureStore.readFully().toString(Charsets.UTF_8)).getJSONObject("appearance")
                assertEquals(5,saved.optInt("shortcutVerticalPadding"))
                assertEquals(3,saved.optInt("shortcutIconLabelGap"))
                println("SHORTCUT_INK_PERSIST padding=5 gap=3")
            }
        } finally {
            if(priorServices=="null") command("settings delete secure enabled_accessibility_services") else command("settings put secure enabled_accessibility_services $priorServices")
            if(priorEnabled=="null") command("settings delete secure accessibility_enabled") else command("settings put secure accessibility_enabled $priorEnabled")
            fixtureStore.delete()
            configurator.setUiAutomationFlags(previousFlags)
        }
    }
}
