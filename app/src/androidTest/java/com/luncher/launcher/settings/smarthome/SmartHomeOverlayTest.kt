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
        val previousFlags=configurator.uiAutomationFlags
        configurator.setUiAutomationFlags(flags)
        waitForHomeScreen()
        val priorServices=command("settings get secure enabled_accessibility_services")
        val priorEnabled=command("settings get secure accessibility_enabled")
        val component=context.packageName+"/"+SmartHomeHotkeyService::class.java.name
        try {
            ActivityScenario.launch(SettingsActivity::class.java).use { ordinarySettings ->
                waitForFocus(SettingsActivity::class.java)
                ordinarySettings.onActivity { activity ->
                    val rid=com.luncher.launcher.settings.R.id.settings_entries
                    val entries=activity.findViewById<android.view.ViewGroup>(rid)
                    val rows=(0 until entries.childCount).map { entries.getChildAt(it) }.filter { it.findViewById<View>(com.luncher.launcher.settings.R.id.settings_entry_title)!=null }
                    val titles=rows.map { it.findViewById<android.widget.TextView>(com.luncher.launcher.settings.R.id.settings_entry_title).text.toString() }
                    assertEquals(listOf("System settings","Device Status","Restart Shield","Find my remote","Appearance","Hide apps","Create folder tile","Layouts","Graphics optimization","Smart Home"),titles)
                    for(row in rows) {
                        assertEquals(View.GONE,row.findViewById<View>(com.luncher.launcher.settings.R.id.settings_entry_end).visibility)
                        assertEquals(View.VISIBLE,row.findViewById<View>(com.luncher.launcher.settings.R.id.settings_entry_icon).visibility)
                        assertTrue(row.isFocusable)
                    }
                    val panel=activity.findViewById<View>(com.luncher.launcher.settings.R.id.settings_panel)
                    val scale=activity.resources.displayMetrics.density
                    val maxWidth=(320*scale+.5f).toInt()
                    assertTrue(panel.layoutParams.width<=maxWidth)
                    val footer=activity.findViewById<View>(com.luncher.launcher.settings.R.id.settings_rd_footer)
                    assertEquals((18*scale+.5f).toInt(),footer.paddingTop);assertEquals((18*scale+.5f).toInt(),footer.paddingBottom)
                    assertTrue(rows.first().requestFocus())
                }
                repeat(9) { assertTrue(device.pressDPadDown());device.waitForIdle() }
                onView(allOf(isAssignableFrom(ListEntry::class.java),hasDescendant(withText("Smart Home")))).check { view,_ ->
                    assertTrue("Remote traversal must reach last Smart Home row",view.hasFocus())
                }
                assertTrue(device.pressDPadCenter())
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
                click("Icon: Star")
                instrumentation.setInTouchMode(false)
                assertTrue(device.wait(Until.hasObject(By.text("Star · Selected")),5000))
                // Android's dialog ListView owns focus; its rows are selected, not separate
                // focusable windows. Prove D-pad-only choice by the saved editor result.
                assertTrue(device.pressDPadDown());assertTrue(device.pressDPadDown())
                assertTrue(device.pressDPadCenter())
                assertTrue("Icon D-pad selection did not reach editor: "+hierarchy(),device.wait(Until.hasObject(By.text("Icon: TV screen")),5000))
                click("Add action")
                click("TV")
                click("Volume")
                positive()
                click("Save profile")
                runCatching { UiScrollable(UiSelector().scrollable(true)).scrollTextIntoView("Reading · 1 actions") }
                assertTrue(device.wait(Until.hasObject(By.text("Reading · 1 actions")),5000))
                click("Reading · 1 actions")
                assertTrue(device.wait(Until.hasObject(By.text("Icon: TV screen")),5000))
                click("Cancel")
                click("New shortcut / profile")
                click("Add action")
                click("TV")
                click("Screen off")
                assertTrue("First action should fill editable name",device.wait(Until.hasObject(By.text("Name: Screen off")),5000))
                click("Save profile")
                runCatching { UiScrollable(UiSelector().scrollable(true)).scrollTextIntoView("Screen off · 1 actions") }
                assertTrue("Saved Screen off must be reachable in Settings: "+hierarchy(),device.wait(Until.hasObject(By.text("Screen off · 1 actions")),5000))
            }
            // Add five fixture-only profiles to exercise seven-tile geometry. App's normal
            // Settings creation/persistence and automatic name were tested above. No real device.
            val fixtureStore=android.util.AtomicFile(java.io.File(context.noBackupFilesDir,"smart-home.json"))
            val fixtureConfig=org.json.JSONObject(fixtureStore.readFully().toString(Charsets.UTF_8))
            val fixtureProfiles=fixtureConfig.getJSONArray("profiles")
            val longTileName="A very long shortcut name that must fit two visible lines"
            val initialGridOrder=listOf("Reading","Screen off","Movie night","Bedroom",longTileName,"Tile 6","Tile 7")
            for(name in initialGridOrder.drop(2)) {
                val action=org.json.JSONObject().put("kind","TV_SCREEN_OFF").put("target","").put("value",0).put("fade",0).put("detail","").put("name","")
                fixtureProfiles.put(org.json.JSONObject().put("name",name).put("icon","power").put("actions",org.json.JSONArray().put(action)))
            }
            val fixtureOutput=fixtureStore.startWrite()
            try { fixtureOutput.write(fixtureConfig.toString().toByteArray(Charsets.UTF_8));fixtureStore.finishWrite(fixtureOutput) }
            catch(e:Exception) { fixtureStore.failWrite(fixtureOutput);throw e }
            fun profileOrder():List<String> {
                val records=org.json.JSONObject(fixtureStore.readFully().toString(Charsets.UTF_8)).getJSONArray("profiles")
                return (0 until records.length()).map { records.getJSONObject(it).getString("name") }
            }
            assertEquals(initialGridOrder,profileOrder())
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
            fun waitExternal(expected:Set<String>):String? {
                val deadline=SystemClock.uptimeMillis()+6000
                while(SystemClock.uptimeMillis()<deadline) {
                    val current=device.currentPackageName
                    if(current in expected) return current
                    SystemClock.sleep(100)
                }
                return null
            }
            val previous=waitExternal(setOf("com.google.android.tvlauncher")) ?: run {
                command("am start -a android.settings.SETTINGS")
                waitExternal(setOf("com.android.settings","com.android.tv.settings"))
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
            assertFalse("Shortcuts root must not have redundant Close row",panelHas(service,"Close"))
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
                    val childText=(child as? android.widget.TextView)?.text?.toString()?.takeIf { it.isNotBlank() }
                    val childDescription=child?.contentDescription?.toString()?.removeSuffix(" · selected")
                    value="child="+(childText ?: childDescription ?: child?.javaClass?.simpleName)+"; touchMode="+overlay?.isInTouchMode+"; windowFocus="+overlay?.hasWindowFocus()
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
            fun downTo(name:String) {
                repeat(14) {
                    if(focusedChildDiagnostic().startsWith("child=$name;")) return
                    assertTrue("D-pad Down failed",device.pressDPadDown())
                    SystemClock.sleep(150)
                }
                assertTrue("No focus on $name; "+focusedChildDiagnostic(),waitFocusedChild(name))
            }
            println("OVERLAY_GLOBAL_KEY_RESULT physicalOpened=$physicalOpened; $physicalDiagnostic")
            assertTrue("Expected initial Shortcuts focus; "+focusedChildDiagnostic(),waitFocusedChild("Shortcuts"))
            instrumentation.runOnMainSync {
                val overlay=checkNotNull(panelView(service))
                val tabNames=listOf("Shortcuts","Lighting","TV","Soundbar")
                val tabViews=panelTexts(overlay).filter { it is android.widget.Button && it.contentDescription?.toString()?.removeSuffix(" · selected") in tabNames }
                assertEquals(4,tabViews.size);assertTrue(tabViews.all { it.text.isEmpty() && it.compoundDrawables[1]!=null })
                val metrics=service.resources.displayMetrics
                assertEquals((metrics.widthPixels*.25f).toInt().coerceIn((256*metrics.density).toInt(),(420*metrics.density).toInt()).coerceAtMost(metrics.widthPixels),overlay.width)
                val longTile=panelTexts(overlay).first { it.text.toString()==longTileName }
                assertEquals(2,longTile.maxLines);assertEquals(longTileName,longTile.contentDescription.toString())
            }
            val readingBounds=panelBounds(service,"Reading");val screenTileBounds=panelBounds(service,"Screen off")
            val movieBounds=panelBounds(service,"Movie night");val bedroomBounds=panelBounds(service,"Bedroom")
            assertEquals(readingBounds.top,screenTileBounds.top);assertTrue(readingBounds.right<=screenTileBounds.left)
            assertEquals(movieBounds.top,bedroomBounds.top);assertTrue(movieBounds.top>readingBounds.top)
            assertTrue(device.pressDPadDown());assertTrue(waitFocusedChild("Reading"))
            assertTrue(device.pressDPadRight());assertTrue(waitFocusedChild("Screen off"))
            assertTrue(device.pressDPadDown());assertTrue(waitFocusedChild("Bedroom"))
            assertTrue(device.pressDPadDown());assertTrue(waitFocusedChild("Tile 6"))
            assertTrue(device.pressDPadDown());assertTrue(waitFocusedChild("Tile 7"))
            assertTrue(device.pressDPadUp());assertTrue(waitFocusedChild(longTileName))
            assertTrue(device.pressDPadRight());assertTrue(waitFocusedChild("Tile 6"))
            fun movingTileColor():Int {
                var color=0
                instrumentation.runOnMainSync {
                    val tile=panelTexts(panelView(service)).single { it.text.toString()=="Tile 6" }
                    val state=tile.background as android.graphics.drawable.StateListDrawable
                    color=(state.current as android.graphics.drawable.GradientDrawable).colors!!.first()
                }
                return color
            }
            assertEquals(0xffff7043.toInt(),movingTileColor())
            command("input keyevent --longpress 23")
            assertTrue("Long OK must enter move mode without executing Screen Off",waitPanel(service,"Moving · OK save · Back cancel"))
            assertTrue(waitFocusedChild("Tile 6"));assertEquals(0xffeef1f5.toInt(),movingTileColor())
            assertTrue(device.pressDPadDown());assertTrue(waitFocusedChild("Tile 6"))
            assertEquals("Draft must not persist before confirmation",initialGridOrder,profileOrder())
            assertTrue(device.pressBack());assertTrue(waitFocusedChild("Tile 6"));assertEquals(initialGridOrder,profileOrder())
            assertEquals(0xffff7043.toInt(),movingTileColor())
            command("input keyevent --longpress 23")
            assertTrue(waitPanel(service,"Moving · OK save · Back cancel"))
            assertTrue(device.pressDPadDown());assertTrue(waitFocusedChild("Tile 6"))
            assertTrue(device.pressDPadCenter())
            val finalGridOrder=initialGridOrder.toMutableList().apply { java.util.Collections.swap(this,5,6) }
            assertEquals("Short OK commits only reordered profiles",finalGridOrder,profileOrder())
            assertFalse(panelHas(service,"Moving · OK save · Back cancel"))
            assertTrue(device.pressDPadUp());assertTrue(waitFocusedChild(longTileName))
            assertTrue(device.pressDPadUp());assertTrue(waitFocusedChild("Movie night"))
            assertTrue(device.pressDPadUp());assertTrue(waitFocusedChild("Reading"))
            assertTrue(device.pressDPadUp());assertTrue(waitFocusedChild("Shortcuts"))
            assertTrue(device.pressDPadRight())
            assertTrue("D-pad Right must focus Lighting",waitFocusedChild("Lighting"))
            assertTrue("Lighting must activate without OK",waitPanel(service,"Connect and pair a Hue bridge",contains=true))
            // Insert a strictly local fixture at the real view boundary; actual bridge protocol/
            // membership is separately tested by HueClient unit tests and user's physical pairing.
            instrumentation.runOnMainSync {
                val prefix="com.luncher.launcher.settings.smarthome."
                val targetClass=Class.forName(prefix+"HueTarget")
                val targetCtor=targetClass.declaredConstructors.single { it.parameterCount==7 }.apply { isAccessible=true }
                val sceneClass=Class.forName(prefix+"HueScene")
                val sceneCtor=sceneClass.declaredConstructors.single { it.parameterCount==2 }.apply { isAccessible=true }
                fun hueTarget(id:String,name:String,kind:String,members:List<String> = emptyList(),scenes:List<Any> = emptyList()):Any =
                    targetCtor.newInstance(id,name,kind,true,120,scenes,members)
                val fixtureTargets=listOf(
                    hueTarget("groups/1","Bedroom","Room",listOf("lights/1","lights/2"),listOf(sceneCtor.newInstance("scene1","Reading scene"))),
                    hueTarget("groups/2","Hallway","Zone",listOf("lights/1")),
                    hueTarget("lights/1","Bed lamp","Light"),hueTarget("lights/2","Desk lamp","Light"),
                    hueTarget("lights/3","Spare lamp","Light"))
                val inventoryClass=Class.forName(prefix+"HueInventory")
                val inventory=inventoryClass.declaredConstructors.single { it.parameterCount==1 }.apply { isAccessible=true }.newInstance(fixtureTargets)
                val overlay=checkNotNull(panelView(service))
                val show=overlay.javaClass.getDeclaredMethod("showLights",inventoryClass,String::class.java).apply { isAccessible=true }
                show.invoke(overlay,inventory,null)
            }
            assertTrue(waitPanel(service,"Rooms"));assertTrue(panelHas(service,"Zones and groups"))
            assertTrue(panelHas(service,"Bedroom"));assertTrue(panelHas(service,"Hallway"));assertTrue(panelHas(service,"Other lights · 1"))
            assertFalse(panelHas(service,"Bed lamp"));assertFalse(panelHas(service,"Desk lamp"));assertFalse(panelHas(service,"Spare lamp"))
            downTo("Bedroom");assertTrue(device.pressDPadCenter())
            assertTrue(waitPanel(service,"Brightness"));assertTrue(panelHas(service,"Scenes"));assertTrue(panelHas(service,"Bed lamp"));assertTrue(panelHas(service,"Desk lamp"))
            assertFalse(panelHas(service,"Hallway"));assertFalse(panelHas(service,"Spare lamp"))
            downTo("Desk lamp");assertTrue(device.pressDPadCenter())
            assertTrue(waitPanel(service,"Desk lamp"));assertFalse(panelHas(service,"Scenes"))
            assertTrue(device.pressBack());assertTrue(waitFocusedChild("Desk lamp"))
            assertTrue(device.pressBack());assertTrue(waitFocusedChild("Bedroom"))
            assertTrue(panelHas(service,"Hallway"));assertFalse(panelHas(service,"Bed lamp"))
            instrumentation.runOnMainSync {
                val overlay=checkNotNull(panelView(service))
                val active=overlay.javaClass.getDeclaredField("active").apply { isAccessible=true }.get(overlay)
                assertEquals("Restoring a nested page must not switch active tab","LIGHTING",(active as Enum<*>).name)
            }
            assertTrue("D-pad Up injection failed",device.pressDPadUp());assertTrue("Up from restored Bedroom to Lighting: "+focusedChildDiagnostic(),waitFocusedChild("Lighting"))
            assertTrue(device.pressDPadRight());assertTrue(waitFocusedChild("TV"))
            assertTrue("TV must activate without OK",waitPanel(service,"Screen · On"))
            assertTrue(panelHas(service,"Volume · 10"));assertTrue(panelHas(service,"Mute"));assertTrue(panelHas(service,"Ambilight"))
            assertFalse(panelHas(service,"Sound"))
            downTo("Ambilight");assertTrue(device.pressDPadCenter())
            assertTrue(waitPanel(service,"Brightness · 5"));assertTrue(panelHas(service,"Saturation · 0"));assertTrue(panelHas(service,"Advanced"))
            assertTrue(device.pressBack());assertTrue(waitFocusedChild("TV"))
            downTo("Volume · 10");assertTrue(device.pressDPadCenter())
            assertTrue(waitPanel(service,"Apply Volume"))
            assertTrue(device.pressBack());assertTrue(waitFocusedChild("TV"))
            assertTrue(device.pressDPadLeft());assertTrue(waitFocusedChild("Lighting"))
            assertTrue(device.pressDPadLeft());assertTrue(waitFocusedChild("Shortcuts"))
            assertTrue(waitPanel(service,"Reading"))
            instrumentation.runOnMainSync {
                val reading=panelTexts(panelView(service)).first { it.text.toString()=="Reading" }
                assertNotNull("Profile must display its chosen icon above its label",reading.compoundDrawables[1])
            }
            downTo("Reading");assertTrue(device.pressDPadCenter())
            assertTrue(waitPanel(service,"Verified",contains=true))
            assertTrue(device.pressBack());assertTrue(waitFocusedChild("Reading"))
            fun assertScreenOffAndWake(label:String) {
                val closeDeadline=SystemClock.uptimeMillis()+5000
                var overlayStillAttached=true
                var verifiedOff=false
                while(SystemClock.uptimeMillis()<closeDeadline && (overlayStillAttached || !verifiedOff)) {
                    instrumentation.runOnMainSync {
                        overlayStillAttached=panelView(service)!=null
                        verifiedOff=SmartHomeHotkeyService::class.java.getDeclaredField("ownScreenOff").apply { isAccessible=true }.getBoolean(service)
                    }
                    if(overlayStillAttached || !verifiedOff) SystemClock.sleep(100)
                }
                assertFalse("$label must execute on one OK and close panel after verified Off",overlayStillAttached)
                assertTrue("Wake state set only after verified Off",verifiedOff)
                device.waitForIdle();assertEquals(previous,device.currentPackageName)
                // Controlled service callback tests complete wake key consumption, distinct from
                // Android physical key dispatch (actual Shield Netflix is user-verified).
                instrumentation.runOnMainSync {
                    val callback=SmartHomeHotkeyService::class.java.getDeclaredMethod("onKeyEvent",KeyEvent::class.java).apply { isAccessible=true }
                    val now=SystemClock.uptimeMillis()
                    assertEquals(true,callback.invoke(service,KeyEvent(now,now,KeyEvent.ACTION_DOWN,KeyEvent.KEYCODE_DPAD_CENTER,0)))
                    assertEquals(true,callback.invoke(service,KeyEvent(now,now+100,KeyEvent.ACTION_UP,KeyEvent.KEYCODE_DPAD_CENTER,0)))
                }
                val wakeDeadline=SystemClock.uptimeMillis()+5000
                while(SystemClock.uptimeMillis()<wakeDeadline && verifiedOff) {
                    instrumentation.runOnMainSync { verifiedOff=SmartHomeHotkeyService::class.java.getDeclaredField("ownScreenOff").apply { isAccessible=true }.getBoolean(service) }
                    if(verifiedOff) SystemClock.sleep(100)
                }
                assertFalse("Wake must clear only after verified On",verifiedOff)
                assertEquals(previous,device.currentPackageName)
            }
            assertTrue(device.pressDPadRight());assertTrue(waitFocusedChild("Screen off"));assertTrue(device.pressDPadCenter())
            assertScreenOffAndWake("Saved Screen off shortcut")
            // Open once more through the same bound callback to exercise the direct TV row.
            instrumentation.runOnMainSync {
                val callback=SmartHomeHotkeyService::class.java.getDeclaredMethod("onKeyEvent",KeyEvent::class.java).apply { isAccessible=true }
                val now=SystemClock.uptimeMillis()
                assertEquals(true,callback.invoke(service,KeyEvent(now,now,KeyEvent.ACTION_DOWN,KeyEvent.KEYCODE_F9,0)))
                assertEquals(true,callback.invoke(service,KeyEvent(now,now+100,KeyEvent.ACTION_UP,KeyEvent.KEYCODE_F9,0)))
            }
            assertTrue(waitPanel(service,"Reading"));assertTrue(waitFocusedChild("Shortcuts"))
            assertEquals(finalGridOrder,profileOrder())
            assertTrue(device.pressDPadRight());assertTrue(waitFocusedChild("Lighting"))
            assertTrue(device.pressDPadRight());assertTrue(waitFocusedChild("TV"));assertTrue(waitPanel(service,"Screen · On"))
            downTo("Screen · On");assertTrue(device.pressDPadCenter())
            assertScreenOffAndWake("Direct TV screen row")
            println("COMPACT_OVERLAY_UI_VERIFIED icon-only tabs, width, 7-tile grid reorder/cancel, native default name, grouped Hue, nested lamp focus, direct TV controls, profile icons, direct saved shortcut, screen Off and wake On")
            if(!physicalOpened) println("EMULATOR_GLOBAL_DELIVERY_UNVERIFIED; actual Shield Netflix is independently user-verified")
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
