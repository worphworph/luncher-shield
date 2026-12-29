package com.luncher.launcher.settings.smarthome

import android.app.UiAutomation
import android.content.Context
import android.content.Intent
import android.os.SystemClock
import android.provider.Settings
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
class SmartHomeOverlayTest {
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
    }
    private fun positive() {
        val selector=By.res("android:id/button1")
        if(!device.wait(Until.hasObject(selector),3000) && device.hasObject(By.clazz("android.widget.EditText"))) device.pressBack()
        assertTrue("Missing dialog confirmation\n"+hierarchy(),device.wait(Until.hasObject(selector),5000))
        device.findObject(selector).click()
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
            out="flags=${service.serviceInfo.flags}; enabled=${configField("enabled")}; key=${configField("key")}; matched=${field("matchedToggles")}; overlayError=${field("lastOverlayFailure")}; attached=${panel?.isAttachedToWindow}"
        }
        return out
    }
    @Test fun actualSettingsEntryAndGlobalOverlayReturnsToPreviousApp() {
        val configurator=Configurator.getInstance()
        val previousFlags=configurator.uiAutomationFlags
        configurator.setUiAutomationFlags(flags)
        waitForHomeScreen()
        val priorServices=command("settings get secure enabled_accessibility_services")
        val priorEnabled=command("settings get secure accessibility_enabled")
        val component=context.packageName+"/"+SmartHomeHotkeyService::class.java.name
        try {
            ActivityScenario.launch(SettingsActivity::class.java).use {
                waitForFocus(SettingsActivity::class.java)
                onView(allOf(isAssignableFrom(ListEntry::class.java),hasDescendant(withText("Smart Home")))).perform(object:ViewAction {
                    override fun getConstraints():Matcher<View> = isDisplayed()
                    override fun getDescription()="focus Smart Home settings entry"
                    override fun perform(ui:UiController,view:View) { check(view.requestFocus());ui.loopMainThreadUntilIdle() }
                })
                device.pressDPadCenter()
                waitForFocus(SmartHomeSettingsActivity::class.java)
                assertTrue(device.wait(Until.hasObject(By.text("Smart Home: Off")),5000))
                device.findObject(By.text("Smart Home: Off")).click()
                assertTrue(device.wait(Until.hasObject(By.text("Smart Home: On")),5000))
                click("Remote key: Not assigned")
                device.pressKeyCode(KeyEvent.KEYCODE_MENU)
                assertTrue(device.wait(Until.hasObject(By.text("Remote key: KEYCODE_MENU")),5000))
                // Fixture TV only, on isolated emulator host; no real household device.
                click("Philips TV IP")
                textInput("10.0.2.2")
                positive()
                positive()
                click("New shortcut / profile")
                click("Name: Unnamed")
                textInput("Reading")
                positive()
                click("Add action")
                click("TV")
                click("Volume")
                positive()
                click("Save profile")
                runCatching { UiScrollable(UiSelector().scrollable(true)).scrollTextIntoView("Reading · 1 actions") }
                assertTrue(device.wait(Until.hasObject(By.text("Reading · 1 actions")),5000))
            }
            val existing=priorServices.takeUnless { it=="null" || it.isBlank() }
            val enabled=listOfNotNull(existing,component).joinToString(":")
            command("settings put secure enabled_accessibility_services $enabled")
            command("settings put secure accessibility_enabled 1")
            val manager=context.getSystemService(Context.ACCESSIBILITY_SERVICE) as AccessibilityManager
            val end=SystemClock.uptimeMillis()+10000
            while(manager.getEnabledAccessibilityServiceList(-1).none { it.resolveInfo.serviceInfo.name==SmartHomeHotkeyService::class.java.name } && SystemClock.uptimeMillis()<end)
                SystemClock.sleep(100)
            val info=manager.getEnabledAccessibilityServiceList(-1).firstOrNull { it.resolveInfo.serviceInfo.name==SmartHomeHotkeyService::class.java.name }
                ?: throw AssertionError("Smart Home service not enabled in test emulator: "+command("settings get secure enabled_accessibility_services"))
            assertEquals(0,info.capabilities and android.accessibilityservice.AccessibilityServiceInfo.CAPABILITY_CAN_RETRIEVE_WINDOW_CONTENT)
            assertTrue(info.capabilities and android.accessibilityservice.AccessibilityServiceInfo.CAPABILITY_CAN_REQUEST_FILTER_KEY_EVENTS != 0)
            val bindDeadline=SystemClock.uptimeMillis()+8000
            while(boundService()==null && SystemClock.uptimeMillis()<bindDeadline) SystemClock.sleep(100)
            val service=boundService() ?: throw AssertionError("Enabled service did not bind: "+accessibilityDiagnostic())
            val filterDeadline=SystemClock.uptimeMillis()+5000
            while(service.serviceInfo.flags and android.accessibilityservice.AccessibilityServiceInfo.FLAG_REQUEST_FILTER_KEY_EVENTS==0 && SystemClock.uptimeMillis()<filterDeadline) SystemClock.sleep(100)
            assertTrue("Key filtering not requested: "+diagnostic(service),service.serviceInfo.flags and android.accessibilityservice.AccessibilityServiceInfo.FLAG_REQUEST_FILTER_KEY_EVENTS!=0)
            println("Before hardware key: "+diagnostic(service))
            context.startActivity(Intent(Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            device.waitForIdle()
            val previous=device.currentPackageName
            assertNotEquals(context.packageName,previous)
            // Unassigned keys never open a panel. Assigned key is one complete down/up.
            device.pressKeyCode(KeyEvent.KEYCODE_F8)
            assertFalse(device.wait(Until.hasObject(By.text("Lighting")),500))
            // UiAutomation-injected keys may bypass the accessibility input filter. Ask the
            // isolated emulator host to send a genuine virtual hardware key via its console.
            java.io.File(context.filesDir,"smart-home-key-request").writeText("menu")
            if(!device.wait(Until.hasObject(By.text("Lighting")),10000)) {
                throw AssertionError("global side overlay not visible: "+diagnostic(service)+"; "+accessibilityDiagnostic()+"; windows="+command("dumpsys window windows").lineSequence().filter { it.contains("Luncher Smart Home") || it.contains("mCurrentFocus") }.take(10).joinToString("; "))
            }
            assertTrue(device.hasObject(By.text("Shortcuts")))
            assertTrue(device.hasObject(By.text("TV")))
            assertTrue(device.hasObject(By.text("Soundbar")))
            assertTrue(device.hasObject(By.text("Reading")))
            val shortBounds=device.findObject(By.text("Shortcuts")).visibleBounds
            val lightBounds=device.findObject(By.text("Lighting")).visibleBounds
            val tvBounds=device.findObject(By.text("TV")).visibleBounds
            val soundBounds=device.findObject(By.text("Soundbar")).visibleBounds
            assertEquals(shortBounds.top,lightBounds.top);assertEquals(lightBounds.top,tvBounds.top);assertEquals(tvBounds.top,soundBounds.top)
            assertTrue(shortBounds.right<=lightBounds.left && lightBounds.right<=tvBounds.left && tvBounds.right<=soundBounds.left)
            device.pressDPadRight();device.pressDPadCenter()
            assertTrue(device.wait(Until.hasObject(By.textContains("Connect and pair a Hue bridge")),5000))
            device.pressDPadRight();device.pressDPadCenter()
            assertTrue(device.wait(Until.hasObject(By.text("Screen · On")),5000))
            assertTrue(device.hasObject(By.text("Ambilight")));assertTrue(device.hasObject(By.text("Sound")))
            assertFalse(device.hasObject(By.text("Volume · 10")))
            // Enter Ambilight first; advanced values stay in the relevant nested submenu.
            device.pressDPadDown();device.pressDPadDown();device.pressDPadCenter()
            assertTrue(device.wait(Until.hasObject(By.text("Brightness · 5")),5000))
            assertTrue(device.hasObject(By.text("Saturation · 0")))
            assertTrue(device.hasObject(By.text("Advanced")))
            device.pressBack()
            assertTrue(device.wait(Until.hasObject(By.text("Screen · On")),5000))
            device.pressDPadDown();device.pressDPadDown();device.pressDPadDown();device.pressDPadCenter()
            assertTrue(device.wait(Until.hasObject(By.text("Volume · 10")),5000))
            device.pressDPadDown();device.pressDPadCenter()
            assertTrue(device.wait(Until.hasObject(By.text("Apply Volume")),5000))
            device.pressBack()
            assertTrue(device.wait(Until.hasObject(By.text("Volume · 10")),5000))
            device.pressBack()
            assertTrue(device.wait(Until.hasObject(By.text("Screen · On")),5000))
            device.pressDPadLeft();device.pressDPadLeft();device.pressDPadCenter()
            assertTrue(device.wait(Until.hasObject(By.text("Reading")),5000))
            device.pressDPadDown();device.pressDPadCenter()
            assertTrue(device.wait(Until.hasObject(By.textContains("Verified")),5000))
            device.pressBack();device.pressBack()
            assertTrue(device.wait(Until.gone(By.text("Lighting")),5000))
            device.waitForIdle()
            assertEquals(previous,device.currentPackageName)
        } finally {
            if(priorServices=="null" || priorServices.isBlank()) command("settings delete secure enabled_accessibility_services")
            else command("settings put secure enabled_accessibility_services $priorServices")
            if(priorEnabled=="null" || priorEnabled.isBlank()) command("settings delete secure accessibility_enabled")
            else command("settings put secure accessibility_enabled $priorEnabled")
            // Config belongs to this isolated test installation; clear only its private test file.
            java.io.File(context.noBackupFilesDir,"smart-home.json").delete()
            java.io.File(context.filesDir,"smart-home-key-request").delete()
            configurator.setUiAutomationFlags(previousFlags)
        }
    }
}
