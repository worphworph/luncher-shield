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
            found=panelTexts(panelView(service)).any { it.isShown && if(contains) it.text.toString().contains(text) else it.text.toString()==text }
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
            val view=panelTexts(panelView(service)).first { it.text.toString()==text }
            check(view.getGlobalVisibleRect(bounds))
        }
        return bounds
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
                device.pressKeyCode(KeyEvent.KEYCODE_F9)
                assertTrue(device.wait(Until.hasObject(By.text("Remote key: KEYCODE_F9")),5000))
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
            // The setup used touch clicks; a TV remote test must begin out of touch mode.
            instrumentation.setInTouchMode(false)
            // Explicit stock TV launcher, since HOME may resolve to the test Luncher.
            command("am start -n com.google.android.tvlauncher/.MainActivity")
            fun waitExternal():String? {
                val deadline=SystemClock.uptimeMillis()+6000
                while(SystemClock.uptimeMillis()<deadline) {
                    val current=device.currentPackageName
                    if(current!=null && current!=context.packageName) return current
                    SystemClock.sleep(100)
                }
                return null
            }
            val previous=waitExternal() ?: run {
                command("am start -a android.settings.SETTINGS")
                waitExternal()
            } ?: throw AssertionError("External activity unavailable in the test emulator")
            device.waitForIdle()
            // Unassigned keys never open a panel. Assigned key is one complete down/up.
            device.pressKeyCode(KeyEvent.KEYCODE_F8)
            assertFalse(device.wait(Until.hasObject(By.text("Lighting")),500))
            // UiAutomation-injected keys may bypass the accessibility input filter. Ask the
            // isolated emulator host to send a genuine virtual hardware key via its console.
            java.io.File(context.filesDir,"smart-home-key-request").writeText("f9")
            val physicalOpened=waitPanel(service,"Lighting",10000)
            val physicalDiagnostic=diagnostic(service)
            if(!physicalOpened) {
                println("GLOBAL_SYSTEM_INPUT_UNVERIFIED: "+physicalDiagnostic+"; "+accessibilityDiagnostic())
                // Separate downstream validation, deliberately not equated with Android delivering
                // a physical key. Invoke the bound service's own callback with a complete key pair.
                instrumentation.runOnMainSync {
                    val field=SmartHomeHotkeyService::class.java.getDeclaredField("panel").apply { isAccessible=true }
                    if(field.get(service)==null) {
                        val callback=SmartHomeHotkeyService::class.java.getDeclaredMethod("onKeyEvent",KeyEvent::class.java).apply { isAccessible=true }
                        val now=SystemClock.uptimeMillis()
                        assertEquals(true,callback.invoke(service,KeyEvent(now,now,KeyEvent.ACTION_DOWN,KeyEvent.KEYCODE_F9,0)))
                        assertEquals(true,callback.invoke(service,KeyEvent(now,now+100,KeyEvent.ACTION_UP,KeyEvent.KEYCODE_F9,0)))
                    }
                }
                assertTrue("Actual overlay window not visible after controlled callback: "+diagnostic(service),
                    waitPanel(service,"Lighting"))
            }
            assertTrue(panelHas(service,"Shortcuts"))
            assertTrue(panelHas(service,"TV"))
            assertTrue(panelHas(service,"Soundbar"))
            assertTrue(panelHas(service,"Reading"))
            // View attachment precedes asynchronous WindowManager focus delivery.
            val focusDeadline=SystemClock.uptimeMillis()+5000
            var overlayWindowFocused=false
            var overlayWindowAttached=false
            while(SystemClock.uptimeMillis()<focusDeadline && !overlayWindowFocused) {
                instrumentation.runOnMainSync {
                    val panel=panelView(service)
                    overlayWindowAttached=panel?.isAttachedToWindow==true
                    overlayWindowFocused=panel?.hasWindowFocus()==true
                }
                if(!overlayWindowFocused) SystemClock.sleep(100)
            }
            assertTrue("Overlay must be attached to the real WindowManager",overlayWindowAttached)
            assertTrue("Overlay must have input focus; "+command("dumpsys window windows").lineSequence().filter { it.contains("mCurrentFocus") || it.contains("mFocusedApp") || it.contains("Luncher Smart Home") }.take(12).joinToString("\n"),overlayWindowFocused)
            val shortBounds=panelBounds(service,"Shortcuts")
            val lightBounds=panelBounds(service,"Lighting")
            val tvBounds=panelBounds(service,"TV")
            val soundBounds=panelBounds(service,"Soundbar")
            assertEquals(shortBounds.top,lightBounds.top);assertEquals(lightBounds.top,tvBounds.top);assertEquals(tvBounds.top,soundBounds.top)
            assertTrue(shortBounds.right<=lightBounds.left && lightBounds.right<=tvBounds.left && tvBounds.right<=soundBounds.left)
            fun focusedChildDiagnostic():String {
                var value=""
                instrumentation.runOnMainSync {
                    val overlay=panelView(service)
                    val child=overlay?.findFocus()
                    value="child="+((child as? android.widget.TextView)?.text ?: child?.javaClass?.simpleName)+"; touchMode="+overlay?.isInTouchMode+"; windowFocus="+overlay?.hasWindowFocus()
                }
                return value
            }
            fun waitFocusedChild(name:String):Boolean {
                val childDeadline=SystemClock.uptimeMillis()+5000
                while(SystemClock.uptimeMillis()<childDeadline) {
                    if(focusedChildDiagnostic().startsWith("child=$name;")) return true
                    SystemClock.sleep(100)
                }
                return false
            }
            println("OVERLAY_GLOBAL_KEY_RESULT physicalOpened=$physicalOpened; $physicalDiagnostic")
            println("OVERLAY_INITIAL_CHILD "+focusedChildDiagnostic())
            assertTrue("Expected initial Shortcuts focus; "+focusedChildDiagnostic(),waitFocusedChild("Shortcuts"))
            assertTrue("D-pad Right injection failed",device.pressDPadRight())
            assertTrue("D-pad Right must focus Lighting; "+focusedChildDiagnostic(),waitFocusedChild("Lighting"))
            println("OVERLAY_DPAD_LIGHTING "+focusedChildDiagnostic())
            assertTrue("D-pad Center injection failed",device.pressDPadCenter())
            assertTrue("Lighting submenu did not open; "+focusedChildDiagnostic(),waitPanel(service,"Connect and pair a Hue bridge",contains=true))
            device.pressDPadRight();device.pressDPadCenter()
            assertTrue(waitPanel(service,"Screen · On"))
            assertTrue(panelHas(service,"Ambilight"));assertTrue(panelHas(service,"Sound"))
            assertFalse(panelHas(service,"Volume · 10"))
            // Enter Ambilight first; advanced values stay in the relevant nested submenu.
            device.pressDPadDown();device.pressDPadDown();device.pressDPadCenter()
            assertTrue(waitPanel(service,"Brightness · 5"))
            assertTrue(panelHas(service,"Saturation · 0"))
            assertTrue(panelHas(service,"Advanced"))
            device.pressBack()
            assertTrue(waitPanel(service,"Screen · On"))
            device.pressDPadDown();device.pressDPadDown();device.pressDPadDown();device.pressDPadCenter()
            assertTrue(waitPanel(service,"Volume · 10"))
            device.pressDPadDown();device.pressDPadCenter()
            assertTrue(waitPanel(service,"Apply Volume"))
            device.pressBack()
            assertTrue(waitPanel(service,"Volume · 10"))
            device.pressBack()
            assertTrue(waitPanel(service,"Screen · On"))
            device.pressDPadLeft();device.pressDPadLeft();device.pressDPadCenter()
            assertTrue(waitPanel(service,"Reading"))
            device.pressDPadDown();device.pressDPadCenter()
            assertTrue(waitPanel(service,"Verified",contains=true))
            device.pressBack();device.pressBack()
            val closeDeadline=SystemClock.uptimeMillis()+5000
            var attached=true
            while(attached && SystemClock.uptimeMillis()<closeDeadline) {
                instrumentation.runOnMainSync { attached=panelView(service)!=null }
                if(attached) SystemClock.sleep(100)
            }
            assertFalse("Overlay did not close",attached)
            device.waitForIdle()
            assertEquals(previous,device.currentPackageName)
            println("OVERLAY_UI_VERIFIED profile, tabs, nested Ambilight and Sound, readback, previous app restored")
            assertTrue("Physical global key route remains unverified even though real overlay UI passed: "+physicalDiagnostic,physicalOpened)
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
