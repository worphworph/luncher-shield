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
class SmartHomeFeedbackOrderTest {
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
    @Test fun settingsOrderAndFailedActionRemainVisible() {
        val configurator=Configurator.getInstance()
        val previousFlags=configurator.uiAutomationFlags;configurator.setUiAutomationFlags(flags)
        device.pressHome();waitForHomeScreen()
        val priorServices=command("settings get secure enabled_accessibility_services")
        val priorEnabled=command("settings get secure accessibility_enabled")
        val component=context.packageName+"/"+SmartHomeHotkeyService::class.java.name
        val file=android.util.AtomicFile(java.io.File(context.noBackupFilesDir,"smart-home.json"))
        val record=org.json.JSONObject().put("name","Missing TV test").put("icon","star")
            .put("actions",org.json.JSONArray().put(org.json.JSONObject().put("kind","TV_VOLUME").put("value",11)))
        val fixture=org.json.JSONObject().put("enabled",true).put("key",KeyEvent.KEYCODE_F9).put("profiles",org.json.JSONArray().put(record))
        try {
            val output=file.startWrite();output.write(fixture.toString().toByteArray(Charsets.UTF_8));file.finishWrite(output)
            ActivityScenario.launch(SmartHomeSettingsActivity::class.java).use { scenario ->
                waitForFocus(SmartHomeSettingsActivity::class.java)
                scenario.onActivity { activity ->
                    val strings=panelTexts(activity.findViewById(android.R.id.content)).map {it.text.toString()}
                    val expected=listOf("Smart Home: On","Control Center appearance","Control Center quick actions","Custom shortcuts and profiles",
                        "Missing TV test · 1 actions","New shortcut / profile")
                    val indexes=expected.map {strings.indexOf(it)}
                    assertTrue("All priority labels present",indexes.all {it>=0})
                    assertEquals("Priority order",indexes.sorted(),indexes)
                    assertTrue(strings.indexOfFirst {it.startsWith("Accessibility permission:")} > indexes.last())
                    assertTrue(strings.indexOf("Discover Hue bridge") > indexes.last())
                    assertTrue(strings.indexOf("Discover Philips TV") > indexes.last())
                    assertTrue(strings.indexOf("Discover soundbar") > indexes.last())
                    println("SMART_HOME_ORDER "+expected.joinToString(" -> "))
                }
                instrumentation.setInTouchMode(false)
                assertEquals("Smart Home: On",device.findObject(By.focused(true))?.text)
                assertTrue(device.pressDPadDown())
                assertTrue(device.wait(Until.hasObject(By.text("Control Center appearance").focused(true)),5000))
                assertTrue(device.pressDPadDown())
                assertTrue(device.wait(Until.hasObject(By.text("Control Center quick actions").focused(true)),5000))
            }
            command("settings put secure enabled_accessibility_services "+listOfNotNull(priorServices.takeUnless {it=="null" || it.isBlank()},component).joinToString(":"))
            command("settings put secure accessibility_enabled 1")
            val deadline=SystemClock.uptimeMillis()+10000
            while(boundService()==null && SystemClock.uptimeMillis()<deadline) SystemClock.sleep(100)
            val service=boundService() ?: error("System did not bind")
            instrumentation.setInTouchMode(false)
            instrumentation.runOnMainSync {
                val callback=SmartHomeHotkeyService::class.java.getDeclaredMethod("onKeyEvent",KeyEvent::class.java).apply {isAccessible=true}
                val now=SystemClock.uptimeMillis()
                assertEquals(true,callback.invoke(service,KeyEvent(now,now,KeyEvent.ACTION_DOWN,KeyEvent.KEYCODE_F9,0)))
                assertEquals(true,callback.invoke(service,KeyEvent(now,now+100,KeyEvent.ACTION_UP,KeyEvent.KEYCODE_F9,0)))
            }
            assertTrue(waitPanel(service,"Missing TV test"))
            instrumentation.runOnMainSync {
                val panel=checkNotNull(panelView(service))
                // This is a non-NVIDIA emulator; never launch a physical remote locator here.
                val remote=panelTexts(panel).first {it.text.toString()=="Find My Remote"}
                if(!android.os.Build.MANUFACTURER.equals("NVIDIA",true)) assertFalse(remote.isEnabled)
                assertTrue(panelTexts(panel).first {it.text.toString()=="Missing TV test"}.requestFocus())
            }
            assertTrue(device.pressDPadCenter());assertTrue(waitPanel(service,"Result"))
            assertTrue(waitPanel(service,"Local command failed",contains=true))
            assertTrue(device.pressBack());assertTrue(waitPanel(service,"Missing TV test"))
            println("SMART_HOME_ERROR_VISIBLE_AND_BACK")
        } finally {
            if(priorServices=="null") command("settings delete secure enabled_accessibility_services") else command("settings put secure enabled_accessibility_services $priorServices")
            if(priorEnabled=="null") command("settings delete secure accessibility_enabled") else command("settings put secure accessibility_enabled $priorEnabled")
            file.delete();configurator.setUiAutomationFlags(previousFlags)
        }
    }
}
