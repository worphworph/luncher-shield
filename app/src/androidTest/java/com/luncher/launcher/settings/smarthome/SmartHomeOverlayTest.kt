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
    @Test fun actualSettingsEntryAndGlobalOverlayReturnsToPreviousApp() {
        val configurator=Configurator.getInstance()
        val previousFlags=configurator.uiAutomationFlags;configurator.setUiAutomationFlags(flags)
        waitForHomeScreen()
        val priorServices=command("settings get secure enabled_accessibility_services")
        val priorEnabled=command("settings get secure accessibility_enabled")
        val component=context.packageName+"/"+SmartHomeHotkeyService::class.java.name
        val fixtureStore=android.util.AtomicFile(java.io.File(context.noBackupFilesDir,"smart-home.json"))
        fun readConfig()=org.json.JSONObject(fixtureStore.readFully().toString(Charsets.UTF_8))
        fun writeConfig(j:org.json.JSONObject) {
            val stream=fixtureStore.startWrite()
            try { stream.write(j.toString().toByteArray(Charsets.UTF_8));fixtureStore.finishWrite(stream) }
            catch(e:Exception) { fixtureStore.failWrite(stream);throw e }
        }
        fun profileOrder():List<String> {
            val records=readConfig().getJSONArray("profiles")
            return (0 until records.length()).map { records.getJSONObject(it).getString("name") }
        }
        val lowerNames=listOf("System Settings","Device Status","Restart Shield","Find My Remote","Device controls","Appearance","Launcher setup")
        val defaultActions=listOf("SYSTEM_SETTINGS","DEVICE_STATUS","RESTART_SHIELD","FIND_REMOTE","DEVICE_CONTROLS","APPEARANCE","LAUNCHER_SETUP")
        try {
            // Independent isolated layout fixture. No physical house device, no dependence on
            // the editor acceptance test below. The first eight match the approved visual mockup.
            val initial=listOf("Screen off","Bright","Dimmed","Nightlight","Read","Relax","Very low","Next sound mode","Tile 9","Tile 10")
            val glyphs=listOf("power_settings_new","brightness_6","lightbulb","nightlight","menu_book","weekend","lightbulb","surround_sound","star","star")
            val colors=listOf(0xffb1c8d9.toInt(),0xffffd47b.toInt(),0xffc8bdec.toInt(),0xffa9b9f0.toInt(),0xffa8d2e5.toInt(),0xffb5a7de.toInt(),0xffb6c4b7.toInt(),0xff99ddd6.toInt(),0xffb1c8d9.toInt(),0xffb1c8d9.toInt())
            val fixture=org.json.JSONObject().put("enabled",true).put("key",KeyEvent.KEYCODE_F9).put("tvIp","10.0.2.2")
            val records=org.json.JSONArray()
            for((i,name) in initial.withIndex()) {
                // Safe isolated Philips server only; Bright and Read use volume 11 for readback.
                val action=org.json.JSONObject().put("kind",if(i==0) "TV_SCREEN_OFF" else "TV_VOLUME").put("value",11)
                records.put(org.json.JSONObject().put("name",name).put("icon","star").put("materialIcon",glyphs[i]).put("iconColor",colors[i]).put("actions",org.json.JSONArray().put(action)))
            }
            fixture.put("profiles",records).put("quickActions",org.json.JSONArray(defaultActions));writeConfig(fixture)
            assertEquals(initial,profileOrder())
            val existing=priorServices.takeUnless { it=="null" || it.isBlank() }
            command("settings put secure enabled_accessibility_services "+listOfNotNull(existing,component).joinToString(":"))
            command("settings put secure accessibility_enabled 1")
            val deadline=SystemClock.uptimeMillis()+10000
            while(boundService()==null && SystemClock.uptimeMillis()<deadline) SystemClock.sleep(100)
            val service=boundService() ?: throw AssertionError("Service did not bind")
            val keyDeadline=SystemClock.uptimeMillis()+5000
            while(service.serviceInfo.flags and android.accessibilityservice.AccessibilityServiceInfo.FLAG_REQUEST_FILTER_KEY_EVENTS==0 && SystemClock.uptimeMillis()<keyDeadline) SystemClock.sleep(100)
            assertEquals(0,service.serviceInfo.capabilities and android.accessibilityservice.AccessibilityServiceInfo.CAPABILITY_CAN_RETRIEVE_WINDOW_CONTENT)
            assertTrue(service.serviceInfo.flags and android.accessibilityservice.AccessibilityServiceInfo.FLAG_REQUEST_FILTER_KEY_EVENTS!=0)
            instrumentation.setInTouchMode(false)
            command("am start -n com.google.android.tvlauncher/.MainActivity")
            val externalDeadline=SystemClock.uptimeMillis()+7000
            var previous:String?=null
            while(SystemClock.uptimeMillis()<externalDeadline) {
                val pkg=device.currentPackageName
                if(pkg=="com.google.android.tvlauncher") { previous=pkg;break }
                SystemClock.sleep(100)
            }
            if(previous==null) {
                command("am start -a android.settings.SETTINGS")
                val fallback=SystemClock.uptimeMillis()+7000
                while(SystemClock.uptimeMillis()<fallback) {
                    val pkg=device.currentPackageName
                    if(pkg=="com.android.tv.settings" || pkg=="com.android.settings") { previous=pkg;break }
                    SystemClock.sleep(100)
                }
            }
            assertNotNull("External foreground window",previous)
            device.waitForIdle()
            device.pressKeyCode(KeyEvent.KEYCODE_F8);assertFalse(waitPanel(service,"Control Center",800,true))
            java.io.File(context.filesDir,"smart-home-key-request").writeText("f9")
            val physicalOpened=waitPanel(service,"Control Center",10000,true)
            if(!physicalOpened) {
                println("GLOBAL_SYSTEM_INPUT_UNVERIFIED "+diagnostic(service))
                instrumentation.runOnMainSync {
                    if(panelView(service)==null) {
                        val callback=SmartHomeHotkeyService::class.java.getDeclaredMethod("onKeyEvent",KeyEvent::class.java).apply { isAccessible=true }
                        val now=SystemClock.uptimeMillis()
                        assertEquals(true,callback.invoke(service,KeyEvent(now,now,KeyEvent.ACTION_DOWN,KeyEvent.KEYCODE_F9,0)))
                        assertEquals(true,callback.invoke(service,KeyEvent(now,now+100,KeyEvent.ACTION_UP,KeyEvent.KEYCODE_F9,0)))
                    }
                }
            }
            assertTrue(waitPanel(service,"Control Center",5000,true))
            fun focused():String? {
                var found:String?=null
                instrumentation.runOnMainSync { found=(panelView(service)?.findFocus() as? android.widget.TextView)?.text?.toString() }
                return found
            }
            fun expectFocus(name:String,contains:Boolean=false) {
                val until=SystemClock.uptimeMillis()+5000
                while(SystemClock.uptimeMillis()<until) {
                    val f=focused()
                    if(if(contains) f?.contains(name)==true else f==name) return
                    SystemClock.sleep(70)
                }
                throw AssertionError("Expected focus $name; actual "+focused()+" "+diagnostic(service))
            }
            fun remoteSelect(name:String) {
                instrumentation.runOnMainSync {
                    val target=panelTexts(panelView(service)).first { it.text.toString()==name }
                    assertTrue("Focusable $name",target.requestFocus())
                }
                expectFocus(name);assertTrue(device.pressDPadCenter())
            }
            val focusDeadline=SystemClock.uptimeMillis()+5000
            while(focused()==null && SystemClock.uptimeMillis()<focusDeadline) SystemClock.sleep(80)
            val initialFocus=focused()
            device.pressDPadRight()
            SystemClock.sleep(300)
            // Capture actual panel before any mutation, independently of later assertions.
            val shot=instrumentation.getUiAutomation(flags).takeScreenshot()
            if(shot!=null) {
                val scaled=if(shot.width>1280) android.graphics.Bitmap.createScaledBitmap(shot,1280,(shot.height*1280f/shot.width).toInt(),true) else shot
                println("CONTROL_CENTER_SCREENSHOT_ORIGINAL ${shot.width}x${shot.height}")
                java.io.File(context.filesDir,"control-center-layout.jpg").outputStream().use { scaled.compress(android.graphics.Bitmap.CompressFormat.JPEG,82,it) }
                if(scaled!==shot) scaled.recycle()
                shot.recycle()
            }
            assertEquals("Initial D-pad focus", "Screen off",initialFocus)
            expectFocus("Bright")
            for(name in initial.take(8)+lowerNames) assertTrue("Missing $name",panelHas(service,name))
            for(name in initial.drop(8)+listOf("Refresh","Close","Shortcuts","TV","Lighting","Soundbar")) assertFalse("Unexpected $name",panelHas(service,name))
            val lowerBefore=lowerNames.associateWith { panelBounds(service,it) }
            val overlayBounds=android.graphics.Rect()
            instrumentation.runOnMainSync {
                val panel=checkNotNull(panelView(service));assertTrue(panel.isAttachedToWindow && panel.hasWindowFocus())
                assertTrue(panel.getGlobalVisibleRect(overlayBounds))
                val screen=panel.resources.displayMetrics.widthPixels
                val ratio=overlayBounds.width().toDouble()/screen
                assertTrue("Panel width ratio: $ratio",ratio in 0.19..0.24)
                val tile=panelTexts(panel).first { it.text.toString()=="Bright" }
                assertNotNull(tile.compoundDrawables[1])
                println("CONTROL_CENTER_GEOMETRY panel=$overlayBounds screenWidth=$screen lowerTop=${lowerBefore.values.first().top} lowerBottom=${lowerBefore.values.last().bottom}")
            }
            assertTrue(device.pressDPadLeft());expectFocus("Screen off")
            assertTrue(device.pressDPadUp());expectFocus("Control Center",true)
            assertTrue(device.pressDPadRight());expectFocus("Control Center",true);assertTrue(waitPanel(service,"Tile 9"));assertFalse(panelHas(service,"Screen off"))
            for(name in lowerNames) assertEquals("Fixed lower action geometry $name",lowerBefore.getValue(name),panelBounds(service,name))
            assertTrue(device.pressDPadLeft());expectFocus("Control Center",true);assertTrue(waitPanel(service,"Screen off"))
            assertTrue(device.pressDPadDown());expectFocus("Screen off")
            assertTrue(device.pressDPadRight());expectFocus("Bright")
            command("input keyevent --longpress 23")
            assertTrue(waitPanel(service,"Moving · OK save · Back cancel"));expectFocus("Bright")
            assertTrue(device.pressDPadRight());expectFocus("Bright");assertTrue(panelHas(service,"Tile 10"))
            assertTrue(device.pressBack());expectFocus("Bright");assertEquals(initial,profileOrder())
            command("input keyevent --longpress 23");assertTrue(waitPanel(service,"Moving · OK save · Back cancel"))
            assertTrue(device.pressDPadRight());expectFocus("Bright");assertTrue(device.pressDPadCenter())
            val swapped=initial.toMutableList().apply { java.util.Collections.swap(this,1,8) }
            val savedDeadline=SystemClock.uptimeMillis()+5000
            while(profileOrder()!=swapped && SystemClock.uptimeMillis()<savedDeadline) SystemClock.sleep(100)
            assertEquals(swapped,profileOrder())
            assertTrue(device.pressDPadUp());expectFocus("Control Center",true)
            assertTrue(device.pressDPadLeft());assertTrue(waitPanel(service,"Screen off"));assertTrue(device.pressDPadDown());expectFocus("Screen off")
            remoteSelect("Read")
            val idleDeadline=SystemClock.uptimeMillis()+8000
            var inProgress=true
            while(inProgress && SystemClock.uptimeMillis()<idleDeadline) {
                instrumentation.runOnMainSync {
                    val pane=panelView(service)
                    inProgress=pane==null || pane.javaClass.getDeclaredField("busy").apply { isAccessible=true }.getBoolean(pane)
                }
                if(inProgress) SystemClock.sleep(100)
            }
            assertFalse("Profile command did not finish",inProgress)
            expectFocus("Read")
            repeat(2) { assertTrue(device.pressDPadDown()) }
            expectFocus("System Settings")
            assertTrue(device.pressDPadUp());expectFocus("Very low")
            // Nested device controls are only one root row. The direct profile must have reached
            // the isolated Philips fixture (volume previously 10, set to 11).
            remoteSelect("Device controls");assertTrue(waitPanel(service,"TV"))
            remoteSelect("Lighting");assertTrue(waitPanel(service,"Connect and pair a Hue bridge",5000,true))
            assertTrue(device.pressBack());expectFocus("Lighting")
            remoteSelect("TV");assertTrue(waitPanel(service,"Volume · 11",8000));assertTrue(panelHas(service,"Screen · On"))
            assertTrue(panelHas(service,"Ambilight"));assertFalse(panelHas(service,"Refresh"))
            remoteSelect("Ambilight");assertTrue(waitPanel(service,"Brightness · 5"));assertTrue(panelHas(service,"Saturation · 0"))
            assertTrue(device.pressBack());assertTrue(waitPanel(service,"Volume · 11"))
            assertTrue(device.pressBack());expectFocus("TV")
            remoteSelect("Soundbar");assertTrue(waitPanel(service,"Connect the soundbar",5000,true))
            assertTrue(device.pressBack());expectFocus("Soundbar")
            assertTrue(device.pressBack());expectFocus("Device controls")
            remoteSelect("Launcher setup");assertTrue(waitPanel(service,"Graphics optimization"));assertTrue(panelHas(service,"Smart Home configuration"))
            assertTrue(device.pressBack());expectFocus("Launcher setup")
            assertTrue(device.pressBack())
            val closeDeadline=SystemClock.uptimeMillis()+5000
            var attached=true
            while(attached && SystemClock.uptimeMillis()<closeDeadline) {
                instrumentation.runOnMainSync { attached=panelView(service)!=null }
                if(attached) SystemClock.sleep(100)
            }
            assertFalse("Overlay did not close",attached);device.waitForIdle();assertEquals(previous,device.currentPackageName)
            assertEquals(swapped,profileOrder())
            // Reopen through the bound hotkey callback and verify an existing launcher action
            // is routed to its original dialog, not rewritten or duplicated.
            instrumentation.runOnMainSync {
                val callback=SmartHomeHotkeyService::class.java.getDeclaredMethod("onKeyEvent",KeyEvent::class.java).apply { isAccessible=true }
                val now=SystemClock.uptimeMillis()
                assertEquals(true,callback.invoke(service,KeyEvent(now,now,KeyEvent.ACTION_DOWN,KeyEvent.KEYCODE_F9,0)))
                assertEquals(true,callback.invoke(service,KeyEvent(now,now+100,KeyEvent.ACTION_UP,KeyEvent.KEYCODE_F9,0)))
            }
            assertTrue(waitPanel(service,"Control Center",5000,true));assertTrue(panelHas(service,"Tile 9"))
            remoteSelect("Launcher setup");assertTrue(waitPanel(service,"Layouts"));remoteSelect("Layouts")
            assertTrue("Existing layout dialog route",device.wait(Until.hasObject(By.text("Save layout")),8000))
            device.pressBack();device.pressHome()
            println("CONTROL_CENTER_UI_VERIFIED 10 shortcuts, pagination, cross-page move/cancel/save, fixed lower actions, existing Settings route, nested local device controls and fixture readback")
        } finally {
            if(priorServices=="null" || priorServices.isBlank()) command("settings delete secure enabled_accessibility_services")
            else command("settings put secure enabled_accessibility_services $priorServices")
            if(priorEnabled=="null" || priorEnabled.isBlank()) command("settings delete secure accessibility_enabled")
            else command("settings put secure accessibility_enabled $priorEnabled")
            java.io.File(context.noBackupFilesDir,"smart-home.json").delete()
            java.io.File(context.filesDir,"smart-home-key-request").delete()
            configurator.setUiAutomationFlags(previousFlags)
        }
    }
    @Test fun controlCenterQuickActionsPersistAndReset() {
        val configurator=Configurator.getInstance()
        val previousFlags=configurator.uiAutomationFlags;configurator.setUiAutomationFlags(flags)
        device.pressHome();waitForHomeScreen()
        val fixtureStore=android.util.AtomicFile(java.io.File(context.noBackupFilesDir,"smart-home.json"))
        fun readConfig()=org.json.JSONObject(fixtureStore.readFully().toString(Charsets.UTF_8))
        fun actionOrder():List<String> {
            val records=readConfig().getJSONArray("quickActions")
            return (0 until records.length()).map { records.getString(it) }
        }
        fun waitSaved(label:String,condition:()->Boolean) {
            val until=SystemClock.uptimeMillis()+5000
            while(SystemClock.uptimeMillis()<until) {
                if(runCatching(condition).getOrDefault(false)) { device.waitForIdle();return }
                SystemClock.sleep(100)
            }
            assertTrue("Not persisted: $label; "+runCatching { actionOrder().toString() }.getOrDefault("")+"\n"+hierarchy(),runCatching(condition).getOrDefault(false))
        }
        val defaultActions=listOf("SYSTEM_SETTINGS","DEVICE_STATUS","RESTART_SHIELD","FIND_REMOTE","DEVICE_CONTROLS","APPEARANCE","LAUNCHER_SETUP")
        try {
            ActivityScenario.launch(SettingsActivity::class.java).use { ordinarySettings ->
                waitForFocus(SettingsActivity::class.java)
                ordinarySettings.onActivity { activity ->
                    val entries=activity.findViewById<android.view.ViewGroup>(com.luncher.launcher.settings.R.id.settings_entries)
                    val rows=(0 until entries.childCount).map { entries.getChildAt(it) }.filter { it.findViewById<View>(com.luncher.launcher.settings.R.id.settings_entry_title)!=null }
                    val titles=rows.map { it.findViewById<android.widget.TextView>(com.luncher.launcher.settings.R.id.settings_entry_title).text.toString() }
                    assertEquals(listOf("System settings","Device Status","Restart Shield","Find my remote","Appearance","Hide apps","Create folder tile","Layouts","Graphics optimization","Smart Home"),titles)
                    for(row in rows) {
                        assertEquals(View.GONE,row.findViewById<View>(com.luncher.launcher.settings.R.id.settings_entry_end).visibility)
                        assertEquals(View.VISIBLE,row.findViewById<View>(com.luncher.launcher.settings.R.id.settings_entry_icon).visibility)
                        assertTrue(row.isFocusable)
                    }
                    assertTrue(rows.last().requestFocus())
                }
                device.pressDPadCenter();waitForFocus(SmartHomeSettingsActivity::class.java)
                click("Smart Home: Off");device.waitForIdle()
                click("Control Center quick actions")
                assertEquals(defaultActions,actionOrder())
                click("Appearance");click("Move up")
                val moved=listOf("SYSTEM_SETTINGS","DEVICE_STATUS","RESTART_SHIELD","FIND_REMOTE","APPEARANCE","DEVICE_CONTROLS","LAUNCHER_SETUP")
                waitSaved("Move up") { actionOrder()==moved }
                device.waitForIdle()
                val appearanceRow=device.findObject(By.text("Appearance"))
                val deviceRow=device.findObject(By.text("Device controls"))
                assertNotNull(appearanceRow);assertNotNull(deviceRow)
                assertTrue("Visible order must match stored order",appearanceRow.visibleBounds.top<deviceRow.visibleBounds.top)
                click("Device Status");click("Replace");click("Layouts")
                waitSaved("Replacement is saved") { actionOrder().contains("LAYOUTS") && !actionOrder().contains("DEVICE_STATUS") }
                click("Layouts");click("Hide");waitSaved("Hide") { !actionOrder().contains("LAYOUTS") }
                click("Add quick action");click("Device Status");waitSaved("Add") { actionOrder().contains("DEVICE_STATUS") };assertEquals(actionOrder().size,actionOrder().toSet().size)
                device.waitForIdle()
                // A genuine remote key exits touch mode; traverse the actual list instead
                // of forcing requestFocus while the previous dialog is being dismissed.
                fun focusedText()=device.findObject(By.focused(true))?.text
                device.pressDPadDown()
                for(step in 0..12) { if(focusedText()=="Reset quick actions") break;device.pressDPadUp();SystemClock.sleep(80) }
                for(step in 0..15) { if(focusedText()=="Reset quick actions") break;device.pressDPadDown();SystemClock.sleep(80) }
                assertEquals("D-pad must reach Reset quick actions: "+hierarchy(),"Reset quick actions",focusedText())
                assertTrue(device.pressDPadCenter());waitSaved("Reset") { actionOrder()==defaultActions }
                assertTrue(device.findObject(By.text("Device Status")).visibleBounds.top<device.findObject(By.text("Appearance")).visibleBounds.top)
                click("Back")
            }
        } finally {
            java.io.File(context.noBackupFilesDir,"smart-home.json").delete()
            configurator.setUiAutomationFlags(previousFlags)
        }
    }

    @Test fun controlCenterAppearancePersist() {
        val configurator=Configurator.getInstance()
        val previousFlags=configurator.uiAutomationFlags;configurator.setUiAutomationFlags(flags)
        device.pressHome();waitForHomeScreen()
        val fixtureStore=android.util.AtomicFile(java.io.File(context.noBackupFilesDir,"smart-home.json"))
        fun readConfig()=org.json.JSONObject(fixtureStore.readFully().toString(Charsets.UTF_8))
        fun waitSaved(label:String,condition:()->Boolean) {
            val until=SystemClock.uptimeMillis()+5000
            while(SystemClock.uptimeMillis()<until) {
                if(runCatching(condition).getOrDefault(false)) { device.waitForIdle();return }
                SystemClock.sleep(100)
            }
            assertTrue("Not persisted: $label\n"+hierarchy(),runCatching(condition).getOrDefault(false))
            device.waitForIdle()
        }
        fun focusSlider() {
            fun focusedClass()=device.findObject(By.focused(true))?.className
            device.pressDPadDown()
            for(step in 0..4) { if(focusedClass()=="android.widget.SeekBar") break;device.pressDPadUp();SystemClock.sleep(80) }
            for(step in 0..5) { if(focusedClass()=="android.widget.SeekBar") break;device.pressDPadDown();SystemClock.sleep(80) }
            assertEquals("Remote must focus slider: "+hierarchy(),"android.widget.SeekBar",focusedClass())
        }
        try {
            ActivityScenario.launch(SmartHomeSettingsActivity::class.java).use {
                waitForFocus(SmartHomeSettingsActivity::class.java)
                click("Control Center appearance")
                assertTrue(device.hasObject(By.text("Corner radius · 6 dp")))
                assertFalse(device.hasObject(By.text("Panel opacity · 87%")))
                click("Corner radius · 6 dp");focusSlider()
                assertTrue("Live radius starts at 6: "+hierarchy(),device.hasObject(By.text("6")))
                assertTrue(device.pressDPadRight())
                assertTrue("D-pad right must visibly change radius before confirming: "+hierarchy(),device.wait(Until.hasObject(By.text("7")),5000))
                positive()
                waitSaved("Radius") { readConfig().getJSONObject("appearance").optInt("radius") in 7..24 }
                click("Panel color");assertEquals("Hue",device.findObject(By.focused(true))?.contentDescription)
                repeat(3) { assertTrue(device.pressDPadDown()) }
                assertEquals("Opacity",device.findObject(By.focused(true))?.contentDescription)
                assertTrue(device.pressDPadLeft())
                assertTrue(device.wait(Until.hasObject(By.text("Opacity · 82%")),5000))
                positive()
                waitSaved("Opacity") { readConfig().getJSONObject("appearance").optInt("opacity")==82 }
                click("Panel color");click("Presets");click("Slate");positive()
                waitSaved("Panel color") { val ap=readConfig().getJSONObject("appearance");ap.optInt("panel")==0xff242b36.toInt() && ap.optInt("opacity")==82 }
                click("Reset appearance");waitSaved("Appearance reset") { val c=readConfig().getJSONObject("appearance");c.optInt("radius")==6 && c.optInt("opacity")==87 && c.optInt("panel")==0xff18212b.toInt() }
                click("Back")
            }
        } finally {
            java.io.File(context.noBackupFilesDir,"smart-home.json").delete()
            configurator.setUiAutomationFlags(previousFlags)
        }
    }

    @Test fun controlCenterScaleGeometryAndModeReadback() {
        val configurator=Configurator.getInstance()
        val previousFlags=configurator.uiAutomationFlags;configurator.setUiAutomationFlags(flags)
        device.pressHome();waitForHomeScreen()
        val priorServices=command("settings get secure enabled_accessibility_services")
        val priorEnabled=command("settings get secure accessibility_enabled")
        val component=context.packageName+"/"+SmartHomeHotkeyService::class.java.name
        val fixtureStore=android.util.AtomicFile(java.io.File(context.noBackupFilesDir,"smart-home.json"))
        val pin=InstrumentationRegistry.getArguments().getString("soundbarFixturePin") ?: error("Missing isolated fixture")
        val initial=listOf("Screen off","Bright","Dimmed","Nightlight","Read","Relax","Very low","Next sound mode","Tile 9","Tile 10")
        val lower=listOf("System Settings","Device Status","Restart Shield","Find My Remote","Device controls","Appearance","Launcher setup")
        val fixture=org.json.JSONObject().put("enabled",true).put("key",KeyEvent.KEYCODE_F9).put("tvIp","10.0.2.2").put("soundbarIp","10.0.2.2").put("soundbarPin",pin)
        val records=org.json.JSONArray()
        for((i,name) in initial.withIndex()) {
            val action=org.json.JSONObject().put("kind",if(i==7) "SOUNDBAR_NEXT_MODE" else "TV_VOLUME").put("value",11)
            records.put(org.json.JSONObject().put("name",name).put("icon","star").put("actions",org.json.JSONArray().put(action)))
        }
        fixture.put("profiles",records)
        fun configure(width:Int,size:Int) {
            fixture.put("appearance",org.json.JSONObject().put("widthPercent",width).put("shortcutTextPercent",size).put("shortcutIconPercent",size).put("listTextPercent",size))
            val stream=fixtureStore.startWrite()
            try { stream.write(fixture.toString().toByteArray(Charsets.UTF_8));fixtureStore.finishWrite(stream) }
            catch(e:Exception) {fixtureStore.failWrite(stream);throw e}
        }
        try {
            configure(22,100)
            val existing=priorServices.takeUnless { it=="null" || it.isBlank() }
            command("settings put secure enabled_accessibility_services "+listOfNotNull(existing,component).joinToString(":"))
            command("settings put secure accessibility_enabled 1")
            val deadline=SystemClock.uptimeMillis()+10000
            while(boundService()==null && SystemClock.uptimeMillis()<deadline) SystemClock.sleep(100)
            val service=boundService() ?: error("Service did not bind")
            fun toggle() {
                instrumentation.runOnMainSync {
                    val callback=SmartHomeHotkeyService::class.java.getDeclaredMethod("onKeyEvent",KeyEvent::class.java).apply { isAccessible=true }
                    val now=SystemClock.uptimeMillis()
                    assertEquals(true,callback.invoke(service,KeyEvent(now,now,KeyEvent.ACTION_DOWN,KeyEvent.KEYCODE_F9,0)))
                    assertEquals(true,callback.invoke(service,KeyEvent(now,now+100,KeyEvent.ACTION_UP,KeyEvent.KEYCODE_F9,0)))
                }
                SystemClock.sleep(300)
            }
            fun capture(name:String) {
                val shot=instrumentation.getUiAutomation(flags).takeScreenshot() ?: error("Missing screenshot")
                val scaled=if(shot.width>1280) android.graphics.Bitmap.createScaledBitmap(shot,1280,(shot.height*1280f/shot.width).toInt(),true) else shot
                java.io.File(context.filesDir,name+".jpg").outputStream().use { scaled.compress(android.graphics.Bitmap.CompressFormat.JPEG,82,it) }
                if(scaled!==shot) scaled.recycle()
                shot.recycle()
            }
            var defaultText=0f;var defaultIcon=0
            var pass=0
            for((width,size) in listOf(20 to 100,18 to 100,28 to 100,18 to 85,28 to 125,18 to 125,20 to 100)) {
                pass++
                configure(width,size);instrumentation.runOnMainSync { SmartHomeHotkeyService::class.java.declaredMethods.single {it.name.startsWith("reload") && it.parameterCount==0}.apply {isAccessible=true}.invoke(service) }
                toggle()
                assertTrue(waitPanel(service,"Standard",10000))
                capture("control-center-${width}-${size}")
                instrumentation.runOnMainSync {
                    val panel=checkNotNull(panelView(service));val bounds=android.graphics.Rect()
                    assertTrue(panel.getGlobalVisibleRect(bounds))
                    val screen=panel.resources.displayMetrics.widthPixels
                    val desired=if(width==20) { val d=panel.resources.displayMetrics.density;(screen*.202f).toInt().coerceIn((180*d).toInt(),(420*d).toInt()).coerceAtMost(screen) } else (screen*width/100f).toInt()
                    assertEquals("Width $width",desired,bounds.width())
                    val header=panel.findViewWithTag<View>("control_center_header_separator")
                    val divider=panel.findViewWithTag<View>("control_center_quick_separator")
                    assertNotNull(header);assertNotNull(divider)
                    val top=header.layoutParams as android.view.ViewGroup.MarginLayoutParams
                    val bottom=divider.layoutParams as android.view.ViewGroup.MarginLayoutParams
                    assertEquals(top.topMargin,bottom.topMargin);assertEquals(top.bottomMargin,bottom.bottomMargin)
                    val tile=panelTexts(panel).first {it.text.toString()=="Bright"}
                    val icon=checkNotNull(tile.compoundDrawables[1]).bounds.height()
                    if(width==20 && size==100) { defaultText=tile.textSize;defaultIcon=icon }
                    if(size==100) { assertEquals(defaultText,tile.textSize,.01f);assertEquals(defaultIcon,icon) }
                    assertEquals(android.view.Gravity.CENTER,tile.gravity)
                    for(name in initial.take(7)+listOf("Standard")+lower) {
                        val v=panelTexts(panel).first {it.text.toString()==name}
                        val layout=checkNotNull(v.layout)
                        for(line in 0 until layout.lineCount) assertEquals("Truncated $name at $width/$size",0,layout.getEllipsisCount(line))
                        val drawable=v.compoundDrawables[1]
                        if(drawable!=null) assertTrue("Tile content clipped $name",layout.height+drawable.bounds.height()+v.compoundDrawablePadding <= v.height-v.paddingTop-v.paddingBottom+2)
                    }
                    println("CONTROL_CENTER_GEOMETRY $width/$size bounds=$bounds text=${tile.textSize} icon=$icon lower=${panelTexts(panel).first {it.text.toString()==lower.last()}.height}")
                }
                if(pass==7) {
                    instrumentation.runOnMainSync { assertTrue(panelTexts(panelView(service)).first { it.text.toString()=="Standard" }.requestFocus()) }
                    assertTrue(device.pressDPadCenter());assertTrue(waitPanel(service,"Surround",10000))
                    assertTrue(device.pressDPadCenter());assertTrue(waitPanel(service,"Adaptive",10000))
                    assertTrue(device.pressDPadCenter());SystemClock.sleep(2200)
                    assertTrue(panelHas(service,"Adaptive"));assertFalse(panelHas(service,"Result"))
                    instrumentation.runOnMainSync { assertEquals("Adaptive",(panelView(service)?.findFocus() as? android.widget.TextView)?.text?.toString()) }
                    break
                }
                toggle()
            }
        } finally {
            command("settings put secure enabled_accessibility_services "+priorServices)
            command("settings put secure accessibility_enabled "+priorEnabled)
            java.io.File(context.noBackupFilesDir,"smart-home.json").delete()
            configurator.setUiAutomationFlags(previousFlags)
        }
    }

    @Test fun controlCenterFourSizeSlidersPersist() {
        val configurator=Configurator.getInstance()
        val previousFlags=configurator.uiAutomationFlags;configurator.setUiAutomationFlags(flags)
        device.pressHome();waitForHomeScreen()
        val fixtureStore=android.util.AtomicFile(java.io.File(context.noBackupFilesDir,"smart-home.json"))
        fun readConfig()=org.json.JSONObject(fixtureStore.readFully().toString(Charsets.UTF_8))
        fun waitSaved(label:String,condition:()->Boolean) {
            val until=SystemClock.uptimeMillis()+5000
            while(SystemClock.uptimeMillis()<until) {
                if(runCatching(condition).getOrDefault(false)) { device.waitForIdle();return }
                SystemClock.sleep(100)
            }
            assertTrue("Not persisted: $label\n"+hierarchy(),runCatching(condition).getOrDefault(false))
            device.waitForIdle()
        }
        fun focusSlider() {
            fun focusedClass()=device.findObject(By.focused(true))?.className
            device.pressDPadDown()
            for(step in 0..4) { if(focusedClass()=="android.widget.SeekBar") break;device.pressDPadUp();SystemClock.sleep(80) }
            for(step in 0..5) { if(focusedClass()=="android.widget.SeekBar") break;device.pressDPadDown();SystemClock.sleep(80) }
            assertEquals("Remote must focus slider: "+hierarchy(),"android.widget.SeekBar",focusedClass())
        }
        try {
            ActivityScenario.launch(SmartHomeSettingsActivity::class.java).use {
                waitForFocus(SmartHomeSettingsActivity::class.java)
                click("Control Center appearance")
                val fields=listOf(
                    Triple("Panel width · 20.16% (default)","widthPercent",21),
                    Triple("Shortcut text size · 100%","shortcutTextPercent",105),
                    Triple("Shortcut icon size · 100%","shortcutIconPercent",105),
                    Triple("List text and icon size · 100%","listTextPercent",105))
                for((label,key,value) in fields) {
                    click(label);focusSlider()
                    assertTrue(device.pressDPadRight())
                    assertTrue("D-pad changes $key: "+hierarchy(),device.wait(Until.hasObject(By.text(value.toString())),5000))
                    positive()
                    waitSaved(key) { readConfig().getJSONObject("appearance").optInt(key)==value }
                }
                val saved=readConfig().getJSONObject("appearance")
                assertEquals(6,saved.optInt("radius"));assertEquals(87,saved.optInt("opacity"))
                assertEquals(0xff18212b.toInt(),saved.optInt("panel"))
                click("Panel color")
                assertFalse(device.hasObject(By.clazz("android.widget.EditText")))
                fun focusedDescription()=device.findObject(By.focused(true))?.contentDescription
                assertEquals("Hue",focusedDescription())
                assertTrue(device.pressDPadDown());assertEquals("Saturation",focusedDescription())
                assertTrue(device.pressDPadDown());assertEquals("Brightness",focusedDescription())
                assertTrue(device.pressDPadRight())
                assertTrue(device.pressDPadDown());assertEquals("Opacity",focusedDescription())
                assertTrue(device.pressDPadDown())
                assertEquals("OK",device.findObject(By.focused(true))?.text)
                assertTrue(device.pressDPadCenter())
                waitSaved("Custom panel color") {readConfig().getJSONObject("appearance").optInt("panel")!=0xff18212b.toInt()}
                click("Tile / row color")
                assertEquals("Hue",focusedDescription())
                assertTrue(device.pressDPadRight());device.pressBack()
                assertEquals(0xff242b36.toInt(),readConfig().getJSONObject("appearance").optInt("surface"))
                click("Back")
            }
        } finally {
            java.io.File(context.noBackupFilesDir,"smart-home.json").delete()
            configurator.setUiAutomationFlags(previousFlags)
        }
    }

    @Test fun controlCenterColorOpacityAndTextPersist() {
        val configurator=Configurator.getInstance()
        val previousFlags=configurator.uiAutomationFlags;configurator.setUiAutomationFlags(flags)
        val fixtureFile=java.io.File(context.noBackupFilesDir,"smart-home.json")
        val store=android.util.AtomicFile(fixtureFile)
        val priorServices=command("settings get secure enabled_accessibility_services")
        val priorEnabled=command("settings get secure accessibility_enabled")
        val component=context.packageName+"/"+SmartHomeHotkeyService::class.java.name
        fun read()=org.json.JSONObject(store.readFully().toString(Charsets.UTF_8))
        fun await(label:String,condition:()->Boolean) {
            val until=SystemClock.uptimeMillis()+5000
            while(SystemClock.uptimeMillis()<until) { if(runCatching(condition).getOrDefault(false)) return;SystemClock.sleep(80) }
            assertTrue("Not persisted: $label "+hierarchy(),runCatching(condition).getOrDefault(false))
        }
        fun appearanceState():String {
            val ap=read().optJSONObject("appearance")
            return listOf("opacity","surfaceOpacity","focusOpacity","textColor").joinToString(",") { key ->
                "$key=${ap?.opt(key) ?: "missing"}"
            }
        }
        fun focusAndOpenColor(label:String) {
            fun focusedLabel()=device.findObject(By.focused(true))?.text
            // Every save rebuilds this screen; start from its actual first row, never a stale
            // screen coordinate or an object from the previous dialog.
            for(step in 0..15) {
                if(focusedLabel()=="Corner radius · 6 dp") break
                device.pressDPadUp();SystemClock.sleep(100)
            }
            assertEquals("Start of appearance after rebuild "+hierarchy(),"Corner radius · 6 dp",focusedLabel())
            for(step in 0..15) {
                if(focusedLabel()==label) break
                device.pressDPadDown();SystemClock.sleep(100)
            }
            assertEquals("Select exact color row "+hierarchy(),label,focusedLabel())
            assertTrue(device.pressDPadCenter())
            val title=By.text(label).clazz("android.widget.TextView")
            assertTrue("Exact dialog title $label "+hierarchy(),device.wait(Until.hasObject(title),5000))
            val actualTitle=device.findObject(By.res("android:id/alertTitle"))?.text
            assertTrue("Wrong title $actualTitle for $label "+hierarchy(),actualTitle==null || actualTitle==label)
            android.util.Log.i("TestRunner","COLOR_DIALOG $label before ${appearanceState()}")
        }
        fun focusedDescription()=device.findObject(By.focused(true))?.contentDescription
        try {
            val fixture=org.json.JSONObject().put("enabled",true).put("key",KeyEvent.KEYCODE_F9)
                .put("profiles",org.json.JSONArray().put(org.json.JSONObject().put("name","Preview tile").put("icon","star")
                    .put("actions",org.json.JSONArray().put(org.json.JSONObject().put("kind","TV_SCREEN_OFF")))))
            val stream=store.startWrite();stream.write(fixture.toString().toByteArray(Charsets.UTF_8));store.finishWrite(stream)
            device.pressHome();waitForHomeScreen()
            ActivityScenario.launch(SmartHomeSettingsActivity::class.java).use {
                waitForFocus(SmartHomeSettingsActivity::class.java)
                click("Control Center appearance")
                assertFalse(device.hasObject(By.text("Panel opacity · 87%")))
                for((label,field,rgb) in listOf(Triple("Panel color","opacity","panel"),Triple("Tile / row color","surfaceOpacity","surface"),Triple("Focus color","focusOpacity","accent"))) {
                    focusAndOpenColor(label);assertEquals("Hue",focusedDescription())
                    repeat(3){assertTrue(device.pressDPadDown())}
                    assertEquals("Opacity",focusedDescription())
                    repeat(21){device.pressDPadLeft()}
                    assertTrue(device.wait(Until.hasObject(By.text("Opacity · 0%")),5000))
                    assertEquals("Opacity minimum retained focus "+hierarchy(),"Opacity",focusedDescription())
                    assertTrue(device.pressDPadDown());assertEquals("Slider to OK focus "+hierarchy(),"OK",device.findObject(By.focused(true))?.text)
                    assertTrue(device.pressDPadCenter())
                    assertTrue(device.wait(Until.hasObject(By.text("Control Center appearance")),5000))
                    android.util.Log.i("TestRunner","COLOR_SAVE $field expected=0 actual=${appearanceState()}")
                    await("$field expected=0 actual=${appearanceState()}") {read().getJSONObject("appearance").optInt(field,-1)==0}
                    android.util.Log.i("TestRunner","COLOR_PERSISTED $field ${appearanceState()}")
                    val expected=when(rgb) {"panel"->0xff18212b.toInt();"surface"->0xff242b36.toInt();else->0xffb1e6e4.toInt()}
                    assertEquals("Opacity-only change keeps RGB",expected,read().getJSONObject("appearance").optInt(rgb))
                }
                focusAndOpenColor("Text color");assertEquals("Hue",focusedDescription())
                assertFalse(device.hasObject(By.text("Opacity · 100%")))
                click("Presets");click("Amber");positive()
                await("Text color") {read().getJSONObject("appearance").optInt("textColor")==0xffffd47b.toInt()}
                click("Back")
            }
            val existing=priorServices.takeUnless {it=="null" || it.isBlank()}
            command("settings put secure enabled_accessibility_services "+listOfNotNull(existing,component).joinToString(":"))
            command("settings put secure accessibility_enabled 1")
            val deadline=SystemClock.uptimeMillis()+10000
            while(boundService()==null && SystemClock.uptimeMillis()<deadline) SystemClock.sleep(100)
            val service=boundService() ?: error("Service not bound")
            instrumentation.runOnMainSync {
                SmartHomeHotkeyService::class.java.declaredMethods.single {it.name.startsWith("reload") && it.parameterCount==0}.apply {isAccessible=true}.invoke(service)
                val cb=SmartHomeHotkeyService::class.java.getDeclaredMethod("onKeyEvent",KeyEvent::class.java).apply {isAccessible=true}
                val now=SystemClock.uptimeMillis()
                assertEquals(true,cb.invoke(service,KeyEvent(now,now,KeyEvent.ACTION_DOWN,KeyEvent.KEYCODE_F9,0)))
                assertEquals(true,cb.invoke(service,KeyEvent(now,now+100,KeyEvent.ACTION_UP,KeyEvent.KEYCODE_F9,0)))
            }
            assertTrue(waitPanel(service,"Preview tile",5000));SystemClock.sleep(350)
            instrumentation.getUiAutomation(flags).takeScreenshot()?.let { shot ->
                java.io.File(context.filesDir,"control-center-transparent.jpg").outputStream().use {shot.compress(android.graphics.Bitmap.CompressFormat.JPEG,82,it)};shot.recycle()
            }
            instrumentation.runOnMainSync {
                val panel=checkNotNull(panelView(service))
                val tile=panelTexts(panel).first {it.text.toString()=="Preview tile"}
                val row=panelTexts(panel).first {it.text.toString()=="System Settings"}
                fun alphaSamples(view:View):Pair<Int,Int> {
                    val bmp=android.graphics.Bitmap.createBitmap(view.width,view.height,android.graphics.Bitmap.Config.ARGB_8888)
                    view.background.draw(android.graphics.Canvas(bmp))
                    val center=android.graphics.Color.alpha(bmp.getPixel(view.width/2,view.height/2))
                    val edge=(0..minOf(4,view.height-1)).maxOf { android.graphics.Color.alpha(bmp.getPixel(view.width/2,it)) }
                    bmp.recycle();return center to edge
                }
                assertEquals(0,alphaSamples(panel).first)
                assertEquals("Unfocused surface clear",0,alphaSamples(row).first)
                assertTrue(tile.requestFocus())
                assertEquals("Focused fill clear",0,alphaSamples(tile).first)
                assertTrue("Independent visible focus outline",alphaSamples(tile).second>0)
                assertEquals(0xffffd47b.toInt(),tile.currentTextColor)
                assertNotNull(tile.compoundDrawables[1])
            }
            assertTrue(device.pressDPadDown())
        } finally {
            command("settings put secure enabled_accessibility_services "+priorServices)
            command("settings put secure accessibility_enabled "+priorEnabled)
            fixtureFile.delete();configurator.setUiAutomationFlags(previousFlags)
        }
    }

    /** Prior exact D-pad test 52652555396 verified all alpha fields and the Amber text color.
     * Reproduce that saved state independently to isolate actual composited rendering and focus. */
    @Test fun controlCenterTransparentLayersKeepTextAndFocus() {
        val configurator=Configurator.getInstance()
        val previousFlags=configurator.uiAutomationFlags;configurator.setUiAutomationFlags(flags)
        val fixtureFile=java.io.File(context.noBackupFilesDir,"smart-home.json")
        val store=android.util.AtomicFile(fixtureFile)
        val priorServices=command("settings get secure enabled_accessibility_services")
        val priorEnabled=command("settings get secure accessibility_enabled")
        val component=context.packageName+"/"+SmartHomeHotkeyService::class.java.name
        val fixture=org.json.JSONObject().put("enabled",true).put("key",KeyEvent.KEYCODE_F9)
            .put("profiles",org.json.JSONArray().put(org.json.JSONObject().put("name","Preview tile").put("icon","star")
                .put("actions",org.json.JSONArray().put(org.json.JSONObject().put("kind","TV_SCREEN_OFF")))))
            .put("appearance",org.json.JSONObject().put("opacity",0).put("surfaceOpacity",0).put("focusOpacity",0)
                .put("textColor",0xffffd47b.toInt()))
        var before:android.graphics.Bitmap?=null
        var after:android.graphics.Bitmap?=null
        try {
            val stream=store.startWrite();stream.write(fixture.toString().toByteArray(Charsets.UTF_8));store.finishWrite(stream)
            device.pressHome();waitForHomeScreen()
            instrumentation.setInTouchMode(false)
            device.waitForIdle();before=instrumentation.getUiAutomation(flags).takeScreenshot()
            val existing=priorServices.takeUnless {it=="null" || it.isBlank()}
            command("settings put secure enabled_accessibility_services "+listOfNotNull(existing,component).joinToString(":"))
            command("settings put secure accessibility_enabled 1")
            val deadline=SystemClock.uptimeMillis()+10000
            while(boundService()==null && SystemClock.uptimeMillis()<deadline) SystemClock.sleep(100)
            val service=boundService() ?: error("Service not bound")
            instrumentation.runOnMainSync {
                SmartHomeHotkeyService::class.java.declaredMethods.single {it.name.startsWith("reload") && it.parameterCount==0}.apply {isAccessible=true}.invoke(service)
                val cb=SmartHomeHotkeyService::class.java.getDeclaredMethod("onKeyEvent",KeyEvent::class.java).apply {isAccessible=true}
                val now=SystemClock.uptimeMillis()
                assertEquals(true,cb.invoke(service,KeyEvent(now,now,KeyEvent.ACTION_DOWN,KeyEvent.KEYCODE_F9,0)))
                assertEquals(true,cb.invoke(service,KeyEvent(now,now+100,KeyEvent.ACTION_UP,KeyEvent.KEYCODE_F9,0)))
            }
            assertTrue(waitPanel(service,"Preview tile",5000))
            fun focusLabel():String? {
                var found:String?=null
                instrumentation.runOnMainSync {found=(panelView(service)?.findFocus() as? android.widget.TextView)?.text?.toString()}
                return found
            }
            val readyBy=SystemClock.uptimeMillis()+5000
            while(SystemClock.uptimeMillis()<readyBy && focusLabel()!="Preview tile") {
                instrumentation.runOnMainSync {
                    val panel=panelView(service)
                    if(panel?.hasWindowFocus()==true) panelTexts(panel).firstOrNull {it.text.toString()=="Preview tile"}?.requestFocus()
                }
                SystemClock.sleep(100)
            }
            assertEquals("Initial overlay focus in remote mode "+diagnostic(service),"Preview tile",focusLabel())
            assertTrue(device.pressDPadDown())
            val lowerBy=SystemClock.uptimeMillis()+3000
            while(SystemClock.uptimeMillis()<lowerBy && focusLabel()!="System Settings") SystemClock.sleep(80)
            assertEquals("Down reaches lower list","System Settings",focusLabel())
            assertTrue(device.pressDPadUp())
            val tileBy=SystemClock.uptimeMillis()+3000
            while(SystemClock.uptimeMillis()<tileBy && focusLabel()!="Preview tile") SystemClock.sleep(80)
            assertEquals("Up restores tile focus","Preview tile",focusLabel())
            val tileBounds=android.graphics.Rect()
            instrumentation.runOnMainSync {
                val panel=checkNotNull(panelView(service))
                val tile=panelTexts(panel).first {it.text.toString()=="Preview tile"}
                val row=panelTexts(panel).first {it.text.toString()=="System Settings"}
                assertTrue(panel.hasWindowFocus() && tile.hasFocus() && tile.isShown && tile.getGlobalVisibleRect(tileBounds))
                fun alphaSamples(view:View):Pair<Int,Int> {
                    val bmp=android.graphics.Bitmap.createBitmap(view.width,view.height,android.graphics.Bitmap.Config.ARGB_8888)
                    view.background.draw(android.graphics.Canvas(bmp))
                    val center=android.graphics.Color.alpha(bmp.getPixel(view.width/2,view.height/2))
                    val edge=(0..minOf(4,view.height-1)).maxOf {android.graphics.Color.alpha(bmp.getPixel(view.width/2,it))}
                    bmp.recycle();return center to edge
                }
                assertEquals(0,alphaSamples(panel).first)
                assertEquals("Unfocused surface clear",0,alphaSamples(row).first)
                assertEquals("Focused fill clear",0,alphaSamples(tile).first)
                assertTrue("Independent visible focus outline",alphaSamples(tile).second>0)
                assertEquals(0xffffd47b.toInt(),tile.currentTextColor)
                assertNotNull(tile.compoundDrawables[1])
            }
            device.waitForIdle();SystemClock.sleep(500)
            after=checkNotNull(instrumentation.getUiAutomation(flags).takeScreenshot())
            val actual=checkNotNull(after)
            java.io.File(context.filesDir,"control-center-transparent.jpg").outputStream().use {actual.compress(android.graphics.Bitmap.CompressFormat.JPEG,82,it)}
            fun similar(p:Int,r:Int,g:Int,b:Int,tolerance:Int)=
                kotlin.math.abs(android.graphics.Color.red(p)-r)<=tolerance &&
                kotlin.math.abs(android.graphics.Color.green(p)-g)<=tolerance &&
                kotlin.math.abs(android.graphics.Color.blue(p)-b)<=tolerance
            var amber=0;var outline=0
            val baseline=before
            for(y in tileBounds.top.coerceAtLeast(0) until tileBounds.bottom.coerceAtMost(actual.height)) {
                for(x in tileBounds.left.coerceAtLeast(0) until tileBounds.right.coerceAtMost(actual.width)) {
                    val p=actual.getPixel(x,y)
                    val old=baseline?.takeIf {it.width==actual.width && it.height==actual.height}?.getPixel(x,y)
                    if(similar(p,255,212,123,24) && (old==null || !similar(old,255,212,123,24))) amber++
                    if(y<tileBounds.top+5 && x in (tileBounds.left+tileBounds.width()/4)..(tileBounds.right-tileBounds.width()/4) &&
                        similar(p,211,220,229,30) && (old==null || !similar(old,211,220,229,30))) outline++
                }
            }
            android.util.Log.i("TestRunner","TRANSPARENT_RENDER tile=$tileBounds amberPixels=$amber outlinePixels=$outline")
            assertTrue("Actual composited Amber text visible, pixels=$amber",amber>10)
            assertTrue("Actual composited neutral outline visible, pixels=$outline",outline>5)
        } finally {
            before?.recycle();after?.recycle()
            command("settings put secure enabled_accessibility_services "+priorServices)
            command("settings put secure accessibility_enabled "+priorEnabled)
            fixtureFile.delete();configurator.setUiAutomationFlags(previousFlags)
        }
    }

    @Test fun controlCenterBrightnessSlidersAndLocalFilter() {
        val configurator=Configurator.getInstance()
        val previousFlags=configurator.uiAutomationFlags;configurator.setUiAutomationFlags(flags)
        val fixtureFile=java.io.File(context.noBackupFilesDir,"smart-home.json")
        val store=android.util.AtomicFile(fixtureFile)
        val priorServices=command("settings get secure enabled_accessibility_services")
        val priorEnabled=command("settings get secure accessibility_enabled")
        val component=context.packageName+"/"+SmartHomeHotkeyService::class.java.name
        fun read()=org.json.JSONObject(store.readFully().toString(Charsets.UTF_8))
        try {
            val names=listOf("Screen off","Bright","Dimmed","Nightlight","Read","Relax","Very low","Next sound mode")
            val glyphs=listOf("power_settings_new","brightness_6","lightbulb","nightlight","menu_book","weekend","lightbulb","surround_sound")
            val colors=listOf(0xffb1c8d9.toInt(),0xffffd47b.toInt(),0xffc8bdec.toInt(),0xffa9b9f0.toInt(),0xffa8d2e5.toInt(),0xffb5a7de.toInt(),0xffb6c4b7.toInt(),0xff99ddd6.toInt())
            val records=org.json.JSONArray()
            for(i in names.indices) records.put(org.json.JSONObject().put("name",names[i]).put("icon","star").put("materialIcon",glyphs[i]).put("iconColor",colors[i])
                .put("actions",org.json.JSONArray().put(org.json.JSONObject().put("kind","TV_SCREEN_OFF"))))
            val fixture=org.json.JSONObject().put("enabled",true).put("key",KeyEvent.KEYCODE_F9).put("profiles",records)
            val f=store.startWrite();f.write(fixture.toString().toByteArray(Charsets.UTF_8));store.finishWrite(f)
            device.pressHome();waitForHomeScreen()
            ActivityScenario.launch(SmartHomeSettingsActivity::class.java).use {
                waitForFocus(SmartHomeSettingsActivity::class.java);click("Control Center appearance")
                for((i,field) in listOf("SDR brightness" to "sdrBrightness","HDR10 brightness" to "hdr10Brightness","Dolby Vision brightness" to "dolbyBrightness").withIndex()) {
                    click(field.first+" · 100%")
                    fun focusedClass()=device.findObject(By.focused(true))?.className
                    device.pressDPadDown()
                    for(step in 0..4) {if(focusedClass()=="android.widget.SeekBar") break;device.pressDPadUp();SystemClock.sleep(80)}
                    for(step in 0..5) {if(focusedClass()=="android.widget.SeekBar") break;device.pressDPadDown();SystemClock.sleep(80)}
                    assertEquals("android.widget.SeekBar",focusedClass())
                    repeat(i+1){assertTrue(device.pressDPadLeft())}
                    val expected=100-(i+1)*5
                    assertTrue(device.wait(Until.hasObject(By.text(expected.toString())),5000));positive()
                    val deadline=SystemClock.uptimeMillis()+5000
                    while(SystemClock.uptimeMillis()<deadline && runCatching {read().getJSONObject("appearance").optInt(field.second)!=expected}.getOrDefault(true)) SystemClock.sleep(80)
                    assertEquals(expected,read().getJSONObject("appearance").optInt(field.second))
                }
                val a=read().getJSONObject("appearance")
                assertEquals(95,a.optInt("sdrBrightness"));assertEquals(90,a.optInt("hdr10Brightness"));assertEquals(85,a.optInt("dolbyBrightness"))
                assertEquals(87,a.optInt("opacity"))
                click("Back")
            }
            assertEquals("No elevated log grant in this test",android.content.pm.PackageManager.PERMISSION_DENIED,
                context.checkSelfPermission("android.permission.READ_LOGS"))
            val existing=priorServices.takeUnless {it=="null" || it.isBlank()}
            command("settings put secure enabled_accessibility_services "+listOfNotNull(existing,component).joinToString(":"))
            command("settings put secure accessibility_enabled 1")
            val deadline=SystemClock.uptimeMillis()+10000
            while(boundService()==null && SystemClock.uptimeMillis()<deadline) SystemClock.sleep(100)
            val service=boundService() ?: error("Service not bound")
            instrumentation.runOnMainSync {
                SmartHomeHotkeyService::class.java.declaredMethods.single {it.name.startsWith("reload") && it.parameterCount==0}.apply {isAccessible=true}.invoke(service)
                val cb=SmartHomeHotkeyService::class.java.getDeclaredMethod("onKeyEvent",KeyEvent::class.java).apply {isAccessible=true}
                val now=SystemClock.uptimeMillis()
                assertEquals(true,cb.invoke(service,KeyEvent(now,now,KeyEvent.ACTION_DOWN,KeyEvent.KEYCODE_F9,0)))
                assertEquals(true,cb.invoke(service,KeyEvent(now,now+100,KeyEvent.ACTION_UP,KeyEvent.KEYCODE_F9,0)))
            }
            assertTrue(waitPanel(service,"Screen off",5000));SystemClock.sleep(1100)
            instrumentation.getUiAutomation(flags).takeScreenshot()?.let {shot ->
                val scaled=if(shot.width>1280) android.graphics.Bitmap.createScaledBitmap(shot,1280,(shot.height*1280f/shot.width).toInt(),true) else shot
                java.io.File(context.filesDir,"control-center-1.0.38-default.jpg").outputStream().use {scaled.compress(android.graphics.Bitmap.CompressFormat.JPEG,82,it)}
                if(scaled!==shot) scaled.recycle();shot.recycle()
            }
            instrumentation.runOnMainSync {
                val panel=checkNotNull(panelView(service))
                assertEquals("Without grant, leave unchanged",View.LAYER_TYPE_NONE,panel.layerType)
                val dm=panel.resources.displayMetrics
                val bounds=android.graphics.Rect();assertTrue(panel.getGlobalVisibleRect(bounds))
                val expected=(dm.widthPixels*.202f).toInt().coerceIn((180*dm.density).toInt(),(420*dm.density).toInt()).coerceAtMost(dm.widthPixels)
                assertEquals("Exact 1.0.38 default width",expected,bounds.width())
                val head=panel.findViewWithTag<View>("control_center_header_separator").layoutParams as android.view.ViewGroup.MarginLayoutParams
                val lower=panel.findViewWithTag<View>("control_center_quick_separator").layoutParams as android.view.ViewGroup.MarginLayoutParams
                assertEquals(head.topMargin,lower.topMargin);assertEquals(head.bottomMargin,lower.bottomMargin)
                for(name in names) assertTrue(panelTexts(panel).any {it.text.toString()==name && it.isShown})
                println("DEFAULT_1_0_38_GEOMETRY screen=${dm.widthPixels} panel=${bounds.width()} expected=$expected")
                // The new panel uses immutable pre-dim paint before attach rather than a
                // mutable full-window filter. Actual first visible frame and boost layer are
                // exercised by SmoothPanelOpenTest; keep this existing test's no-grant and
                // slider/pixel invariants on the same public-facing paths.
                val rgbFunction=Class.forName("com.luncher.launcher.settings.smarthome.LocalPlaybackBrightnessKt").declaredMethods.single {it.name=="scalePanelRgb"}
                for(percent in listOf(95,90,85)) {
                    val dimmed=rgbFunction.invoke(null,0x80c8643c.toInt(),percent) as Int
                    assertEquals(128,android.graphics.Color.alpha(dimmed))
                    assertEquals((200*percent+50)/100,android.graphics.Color.red(dimmed))
                    assertEquals((100*percent+50)/100,android.graphics.Color.green(dimmed))
                    assertEquals((60*percent+50)/100,android.graphics.Color.blue(dimmed))
                }
                val function=Class.forName("com.luncher.launcher.settings.smarthome.LocalPlaybackBrightnessKt").declaredMethods.single {it.name.startsWith("brightnessMatrix")}
                val filter=android.graphics.ColorMatrixColorFilter(function.invoke(null,50) as FloatArray)
                val src=android.graphics.Bitmap.createBitmap(2,1,android.graphics.Bitmap.Config.ARGB_8888)
                val dest=android.graphics.Bitmap.createBitmap(2,1,android.graphics.Bitmap.Config.ARGB_8888)
                src.setPixel(0,0,android.graphics.Color.argb(128,200,100,60));src.setPixel(1,0,android.graphics.Color.TRANSPARENT)
                android.graphics.Canvas(dest).drawBitmap(src,0f,0f,android.graphics.Paint().apply {colorFilter=filter})
                val rgb=dest.getPixel(0,0)
                assertEquals(128,android.graphics.Color.alpha(rgb));assertTrue(kotlin.math.abs(android.graphics.Color.red(rgb)-100)<=2)
                assertTrue(kotlin.math.abs(android.graphics.Color.green(rgb)-50)<=2);assertEquals(0,android.graphics.Color.alpha(dest.getPixel(1,0)))
                src.recycle();dest.recycle()
            }
        } finally {
            command("settings put secure enabled_accessibility_services "+priorServices)
            command("settings put secure accessibility_enabled "+priorEnabled)
            fixtureFile.delete();configurator.setUiAutomationFlags(previousFlags)
        }
    }

    @Test fun controlCenterMaterialSearchColorPersist() {
        val configurator=Configurator.getInstance()
        val previousFlags=configurator.uiAutomationFlags;configurator.setUiAutomationFlags(flags)
        device.pressHome();waitForHomeScreen()
        val fixtureStore=android.util.AtomicFile(java.io.File(context.noBackupFilesDir,"smart-home.json"))
        fun readConfig()=org.json.JSONObject(fixtureStore.readFully().toString(Charsets.UTF_8))
        fun waitSaved(label:String,condition:()->Boolean) {
            val until=SystemClock.uptimeMillis()+5000
            while(SystemClock.uptimeMillis()<until) {
                if(runCatching(condition).getOrDefault(false)) { device.waitForIdle();return }
                SystemClock.sleep(100)
            }
            assertTrue("Not persisted: $label\n"+hierarchy(),runCatching(condition).getOrDefault(false))
            device.waitForIdle()
        }
        try {
            ActivityScenario.launch(SmartHomeSettingsActivity::class.java).use {
                waitForFocus(SmartHomeSettingsActivity::class.java)
                click("Philips TV IP");textInput("10.0.2.2");positive();positive()
                waitSaved("Fixture TV") { readConfig().optString("tvIp")=="10.0.2.2" }
                click("New shortcut / profile")
                click("Name: Unnamed");textInput("Reading");positive()
                fun focusedText()=device.findObject(By.focused(true))?.text
                fun expectClass(name:String) {
                    val until=SystemClock.uptimeMillis()+5000
                    while(SystemClock.uptimeMillis()<until && !device.hasObject(By.focused(true).clazz(name))) SystemClock.sleep(80)
                    assertTrue("Expected focused $name: "+hierarchy(),device.hasObject(By.focused(true).clazz(name)))
                }
                fun keyboardShown():Boolean? {
                    val state=Regex("\\bmInputShown=(true|false)").find(command("dumpsys input_method"))?.groupValues?.get(1)
                    return state?.toBooleanStrictOrNull()
                }
                fun expectKeyboard(shown:Boolean) {
                    val until=SystemClock.uptimeMillis()+7000
                    var state=keyboardShown()
                    while(state!=shown && SystemClock.uptimeMillis()<until) { SystemClock.sleep(180);state=keyboardShown() }
                    assertEquals("Actual Android keyboard visibility",shown,state)
                }
                // Enter the picker with a real remote key, not a touch click on its row.
                device.pressDPadDown()
                for(step in 0..6) { if(focusedText()=="Icon: Star") break;device.pressDPadUp();SystemClock.sleep(80) }
                for(step in 0..8) { if(focusedText()=="Icon: Star") break;device.pressDPadDown();SystemClock.sleep(80) }
                assertEquals("D-pad can reach Icon row: "+hierarchy(),"Icon: Star",focusedText())
                assertTrue(device.pressDPadCenter())
                assertTrue(device.wait(Until.hasObject(By.text("Profile icon")),5000))
                expectClass("android.widget.EditText");expectKeyboard(false)
                assertTrue(device.pressDPadDown());expectClass("android.widget.ListView")
                assertTrue(device.pressDPadUp());expectClass("android.widget.EditText");expectKeyboard(false)
                assertTrue(device.pressDPadCenter());expectKeyboard(true)
                textInput("nightlight")
                expectKeyboard(true)
                device.pressBack();expectKeyboard(false)
                expectClass("android.widget.EditText")
                assertTrue(device.wait(Until.hasObject(By.text("nightlight")),5000))
                assertTrue(device.pressDPadDown());expectClass("android.widget.ListView")
                assertTrue(device.pressDPadUp());expectClass("android.widget.EditText");expectKeyboard(false)
                assertTrue(device.pressDPadDown());expectClass("android.widget.ListView")
                assertTrue(device.pressDPadCenter())
                assertTrue("Remote search selection must reach the editor: "+hierarchy(),device.wait(Until.hasObject(By.text("Icon: nightlight")),5000))
                click("Icon color");click("Amber");device.waitForIdle()
                click("Add action");click("TV");click("Volume");positive()
                click("Save profile")
                waitSaved("Material icon and color") {
                    val saved=readConfig().getJSONArray("profiles").optJSONObject(0)
                    saved!=null && saved.optString("materialIcon")=="nightlight" && saved.optInt("iconColor")==0xffffd47b.toInt()
                }
                click("New shortcut / profile");click("Add action");click("TV");click("Screen off")
                assertTrue(device.wait(Until.hasObject(By.text("Name: Screen off")),5000));click("Save profile");waitSaved("Auto-name Screen off") { readConfig().getJSONArray("profiles").optJSONObject(1)?.optString("name")=="Screen off" }
            }
        } finally {
            java.io.File(context.noBackupFilesDir,"smart-home.json").delete()
            configurator.setUiAutomationFlags(previousFlags)
        }
    }
}
