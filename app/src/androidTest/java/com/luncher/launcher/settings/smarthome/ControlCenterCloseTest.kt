package com.luncher.launcher.settings.smarthome

import android.app.Activity
import android.app.UiAutomation
import android.content.Context
import android.os.SystemClock
import android.util.AtomicFile
import android.view.KeyEvent
import android.view.View
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.Configurator
import androidx.test.uiautomator.UiDevice
import com.luncher.launcher.settings.SettingsActivity
import com.luncher.launcher.testing.waitForFocus
import com.luncher.launcher.testing.waitForHomeScreen
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** Real emulator views, bound accessibility service, and local SettingsActivity.
 * Synthetic remote key sequences do not configure or command any LAN device. */
@RunWith(AndroidJUnit4::class)
class ControlCenterCloseTest {
    private val instrumentation=InstrumentationRegistry.getInstrumentation()
    private val context=ApplicationProvider.getApplicationContext<Context>()
    private val device=UiDevice.getInstance(instrumentation)
    private val flags=UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES

    private fun command(cmd:String)=instrumentation.getUiAutomation(flags).executeShellCommand(cmd).use { fd ->
        android.os.ParcelFileDescriptor.AutoCloseInputStream(fd).bufferedReader().use { it.readText().trim() }
    }
    private fun until(timeout:Long=5000,condition:()->Boolean):Boolean {
        val deadline=SystemClock.uptimeMillis()+timeout
        while(SystemClock.uptimeMillis()<deadline) {
            if(condition())return true
            SystemClock.sleep(20)
        }
        return condition()
    }
    private fun <T> main(block:()->T):T {
        var result:Result<T>?=null
        instrumentation.runOnMainSync { result=runCatching(block) }
        return checkNotNull(result).getOrThrow()
    }
    private fun service():SmartHomeHotkeyService? {
        val field=SmartHomeHotkeyService::class.java.getDeclaredField("active").apply { isAccessible=true }
        return (field.get(null) as? java.lang.ref.WeakReference<*>)?.get() as? SmartHomeHotkeyService
    }
    private fun servicePanel(service:SmartHomeHotkeyService):View? =
        SmartHomeHotkeyService::class.java.getDeclaredField("panel").apply { isAccessible=true }.get(service) as? View
    private fun activityPanel(activity:Activity):View =
        SettingsActivity::class.java.getDeclaredField("panel").apply { isAccessible=true }.get(activity) as View

    private fun fixture(enabled:Boolean,wakeTv:JSONObject?=null,serviceEnabled:Boolean=enabled,block:()->Unit) {
        val configurator=Configurator.getInstance()
        val oldFlags=configurator.uiAutomationFlags
        configurator.setUiAutomationFlags(flags)
        device.pressHome();waitForHomeScreen()
        val oldServices=command("settings get secure enabled_accessibility_services")
        val oldEnabled=command("settings get secure accessibility_enabled")
        val component=context.packageName+"/"+SmartHomeHotkeyService::class.java.name
        val file=AtomicFile(File(context.noBackupFilesDir,"smart-home.json"))
        val old=runCatching { file.readFully() }.getOrNull()
        fun write(bytes:ByteArray) {
            val stream=file.startWrite()
            try {stream.write(bytes);file.finishWrite(stream)}
            catch(error:Exception) {file.failWrite(stream);throw error}
        }
        try {
            val config=JSONObject().put("enabled",enabled).put("key",KeyEvent.KEYCODE_F9)
                .put("quickActions",JSONArray().put("APPEARANCE"))
            if(wakeTv!=null) config.put("wakeTv",wakeTv)
            write(config.toString().toByteArray(Charsets.UTF_8))
            val other=oldServices.split(':').filter { it.isNotBlank() && it!="null" && it!=component }
            val services=(other+if(serviceEnabled) listOf(component) else emptyList()).joinToString(":")
            if(services.isBlank()) command("settings delete secure enabled_accessibility_services")
            else command("settings put secure enabled_accessibility_services "+services)
            if(serviceEnabled) command("settings put secure accessibility_enabled 1")
            assertTrue("Expected service binding state",until { main { (service()!=null)==serviceEnabled } })
            if(serviceEnabled) main {
                val bound=checkNotNull(service())
                SmartHomeHotkeyService::class.java.declaredMethods.single {it.name.startsWith("reload") && it.parameterCount==0}.apply {isAccessible=true}.invoke(bound)
            }
            block()
        } finally {
            main { service()?.let { SmartHomeHotkeyService::class.java.getDeclaredMethod("closePanel").apply {isAccessible=true}.invoke(it) } }
            if(old!=null) write(old) else file.delete()
            if(oldServices=="null" || oldServices.isBlank()) command("settings delete secure enabled_accessibility_services")
            else command("settings put secure enabled_accessibility_services "+oldServices)
            if(oldEnabled=="null" || oldEnabled.isBlank()) command("settings delete secure accessibility_enabled")
            else command("settings put secure accessibility_enabled "+oldEnabled)
            configurator.setUiAutomationFlags(oldFlags)
        }
    }

    @Test fun assignedHotkeyReversesSlideAndReusesFocusedWindow() = fixture(true) {
        val service=checkNotNull(main { service() })
        val method=SmartHomeHotkeyService::class.java.getDeclaredMethod("onKeyEvent",KeyEvent::class.java).apply {isAccessible=true}
        fun toggle() {
            val now=SystemClock.uptimeMillis()
            assertEquals(true,method.invoke(service,KeyEvent(now,now,KeyEvent.ACTION_DOWN,KeyEvent.KEYCODE_F9,0)))
            assertEquals(true,method.invoke(service,KeyEvent(now,now+1,KeyEvent.ACTION_UP,KeyEvent.KEYCODE_F9,0)))
        }
        // A second press before first layout cancels the pending view; its pre-draw
        // must never reopen it. A third press attaches exactly one fresh panel.
        main {
            toggle();val abandoned=checkNotNull(servicePanel(service));toggle()
            assertNull(servicePanel(service));assertFalse(abandoned.isAttachedToWindow)
            toggle();assertNotSame(abandoned,servicePanel(service))
        }
        assertTrue(until { main { servicePanel(service)?.let { it.isAttachedToWindow && it.translationX<=0.5f && it.findFocus()!=null }==true } })
        val panel=checkNotNull(main { servicePanel(service) })
        val focused=main { checkNotNull(panel.findFocus()) }
        // Reverse before another frame is allowed to detach the panel. Sampling an
        // exact frame count on the CI emulator would depend on host frame jitter.
        main {
            toggle()
            assertSame("Close retains view during exit travel",panel,servicePanel(service))
            val x=panel.translationX
            toggle()
            assertSame(panel,servicePanel(service))
            assertEquals("No position jump on reversal",x,panel.translationX,0.5f)
        }
        assertTrue(until { main { servicePanel(service)===panel && panel.translationX<=0.5f } })
        assertSame(focused,main { panel.findFocus() })
        main { toggle() }
        val samples=mutableListOf<Float>()
        assertTrue("Same button ultimately detaches view",until {
            main {
                if(servicePanel(service)===panel) samples.add(panel.translationX)
                servicePanel(service)==null && !panel.isAttachedToWindow
            }
        })
        assertTrue("Visible close samples never jump inward",samples.zipWithNext().all { (a,b) -> b>=a-0.5f })
        // Gear-owned overlay also honours the launcher's existing MENU entry, even
        // though F9 is the globally assigned accessibility hotkey.
        main { assertTrue(SettingsActivity.openControlCenter(context)) }
        assertTrue(until { main { servicePanel(service)?.let { it.translationX<=0.5f && it.findFocus()!=null }==true } })
        val gearPanel=checkNotNull(main { servicePanel(service) })
        main {
            val now=SystemClock.uptimeMillis()
            assertTrue(gearPanel.dispatchKeyEvent(KeyEvent(now,now,KeyEvent.ACTION_DOWN,KeyEvent.KEYCODE_MENU,0)))
            assertTrue(gearPanel.dispatchKeyEvent(KeyEvent(now,now+1,KeyEvent.ACTION_UP,KeyEvent.KEYCODE_MENU,0)))
        }
        assertTrue(until { main { servicePanel(service)==null && !gearPanel.isAttachedToWindow } })
    }

    @Test fun configuredSharedHoldUsesBoundServiceWithoutTogglingOrWaking() = fixture(true,
        JSONObject().put("key",KeyEvent.KEYCODE_F9).put("gesture","LONG").put("holdMillis",700).put("screenOn",false)) {
        val bound=checkNotNull(main { service() })
        val method=SmartHomeHotkeyService::class.java.getDeclaredMethod("onKeyEvent",KeyEvent::class.java).apply {isAccessible=true}
        val off=SmartHomeHotkeyService::class.java.getDeclaredField("ownScreenOff").apply {isAccessible=true}
        val waking=SmartHomeHotkeyService::class.java.getDeclaredField("waking").apply {isAccessible=true}
        val key=KeyEvent.KEYCODE_F9
        fun gesture(duration:Long,cancel:Boolean=false) {
            val now=SystemClock.uptimeMillis()
            assertEquals(true,method.invoke(bound,KeyEvent(now,now,KeyEvent.ACTION_DOWN,key,0)))
            if(duration>=700) assertEquals(true,method.invoke(bound,KeyEvent(now,now+700,KeyEvent.ACTION_DOWN,key,1)))
            val flags=if(cancel) KeyEvent.FLAG_CANCELED else 0
            assertEquals(true,method.invoke(bound,KeyEvent(now,now+duration,KeyEvent.ACTION_UP,key,0,0,-1,0,flags)))
        }
        // No TV endpoint in this fixture: the actual global handler runs without sending LAN requests.
        main { gesture(1500);assertNull(servicePanel(bound));gesture(1500,true);assertNull(servicePanel(bound)) }
        main { off.setBoolean(bound,true);gesture(1500);assertTrue(off.getBoolean(bound));assertFalse(waking.getBoolean(bound));assertNull(servicePanel(bound));off.setBoolean(bound,false) }
        main { gesture(20) }
        assertTrue(until { main { servicePanel(bound)?.translationX?.let { it<=.5f }==true } })
        val panel=checkNotNull(main { servicePanel(bound) })
        main { gesture(1500);assertSame(panel,servicePanel(bound)) }
        main { gesture(20) }
        assertTrue(until { main { servicePanel(bound)==null } })
    }

    @Test fun wakeTvSingleDialogCapturesPhysicalKeyAndPersistsGestureHoldScreenOnClear() = fixture(true) {
        val file=AtomicFile(File(context.noBackupFilesDir,"smart-home.json"))
        fun saved()=JSONObject(file.readFully().toString(Charsets.UTF_8))
        fun text(label:String)=androidx.test.uiautomator.By.text(label)
        fun await(label:String)=assertTrue("Missing "+label,until { device.hasObject(text(label)) })
        fun focused(label:String) { await(label);assertTrue("Expected D-pad focus on "+label,until {device.findObject(text(label))?.isFocused==true}) }
        fun buttonId(id:String)=androidx.test.uiautomator.By.res("android:id/"+id)
        fun dialogButton(id:String) {
            assertTrue("Dialog action missing: "+id,until {device.hasObject(buttonId(id))})
            fun selected(which:String)=device.findObject(buttonId(which))?.isFocused==true
            val ids=listOf("button1","button2","button3")
            for(i in 0..5) { if(ids.any(::selected)) break;device.pressDPadDown() }
            assertTrue("D-pad reaches the dialog footer",ids.any(::selected))
            for(i in 0..4) { if(selected(id)) break;if(id=="button1") device.pressDPadRight() else device.pressDPadLeft() }
            assertTrue("D-pad reaches "+id,selected(id));device.pressDPadCenter()
        }
        ActivityScenario.launch(SmartHomeSettingsActivity::class.java).use { scenario ->
            waitForFocus(SmartHomeSettingsActivity::class.java)
            val entry=androidx.test.uiautomator.UiScrollable(androidx.test.uiautomator.UiSelector().scrollable(true))
            entry.scrollIntoView(androidx.test.uiautomator.UiSelector().text("Wake TV"))
            scenario.onActivity { activity ->
                fun views(v:View):List<View> = listOf(v)+(if(v is android.view.ViewGroup) (0 until v.childCount).flatMap { views(v.getChildAt(it)) } else emptyList())
                val wake=views(activity.findViewById(android.R.id.content)).filterIsInstance<android.widget.Button>().single { it.text.toString()=="Wake TV" }
                assertTrue(wake.requestFocusFromTouch())
            }
            device.pressDPadCenter()
            await("Assign key: Not assigned")
            assertTrue("Assign is focused after D-pad dialog open",device.findObject(text("Assign key: Not assigned")).isFocused)
            device.pressDPadCenter()
            await("Press the desired remote key. Back cancels assignment.")
            // The actual bound accessibility handler must consume Shield's vendor key,
            // not hand it to the system app or the old Activity-only capture listener.
            val bound=checkNotNull(main {service()})
            val handler=SmartHomeHotkeyService::class.java.getDeclaredMethod("onKeyEvent",KeyEvent::class.java).apply {isAccessible=true}
            val netflix=199
            main {
                val now=SystemClock.uptimeMillis()
                assertEquals(true,handler.invoke(bound,KeyEvent(now,now,KeyEvent.ACTION_DOWN,netflix,0)))
                assertEquals(true,handler.invoke(bound,KeyEvent(now,now+5,KeyEvent.ACTION_DOWN,netflix,1)))
                assertEquals(true,handler.invoke(bound,KeyEvent(now,now+10,KeyEvent.ACTION_UP,netflix,0)))
                assertNull(servicePanel(bound))
            }
            await("Assign key: "+KeyEvent.keyCodeToString(netflix))
            device.pressDPadCenter()
            await("Press the desired remote key. Back cancels assignment.")
            device.pressBack();await("Key assignment cancelled.")
            await("Assign key: "+KeyEvent.keyCodeToString(netflix))
            device.pressDPadCenter()
            await("Press the desired remote key. Back cancels assignment.")
            device.pressKeyCode(KeyEvent.KEYCODE_F9)
            await("Assign key: KEYCODE_F9")
            device.pressDPadDown();focused("Gesture: Long press");device.pressDPadCenter()
            await("Gesture: Long press")
            await("A shared Control Center key requires Long press. Assign a different key to select Short or Double.")
            device.pressDPadUp();focused("Assign key: KEYCODE_F9");device.pressDPadCenter()
            await("Press the desired remote key. Back cancels assignment.")
            device.pressKeyCode(KeyEvent.KEYCODE_F10)
            await("Assign key: KEYCODE_F10")
            device.pressDPadDown();focused("Gesture: Long press");device.pressDPadCenter();focused("Gesture: Double press")
            device.pressDPadCenter();focused("Gesture: Short press")
            device.pressDPadCenter();focused("Gesture: Long press")
            device.pressDPadDown();focused("Also turn screen on");device.pressDPadCenter()
            device.pressDPadDown()
            val seek=device.findObject(androidx.test.uiautomator.By.clazz("android.widget.SeekBar"))
            assertNotNull(seek);assertTrue("D-pad focuses hold slider",seek.isFocused)
            device.pressDPadRight();await("Hold duration: 600 ms")
            dialogButton("button1")
            assertTrue(until {saved().optJSONObject("wakeTv")?.optInt("key")==KeyEvent.KEYCODE_F10})
            val wake=saved().getJSONObject("wakeTv")
            assertEquals(KeyEvent.KEYCODE_F9,saved().getInt("key"))
            assertEquals("LONG",wake.getString("gesture"))
            assertTrue(wake.getBoolean("screenOn"))
            assertTrue("Hold adjusted with D-pad",wake.getInt("holdMillis") in 600..2000)
            val storedHold=wake.getInt("holdMillis")
            focused("Wake TV");device.pressDPadCenter();await("Assign key: KEYCODE_F10");await("Hold duration: $storedHold ms")
            dialogButton("button3");await("Assign key: Not assigned");dialogButton("button1")
            assertTrue(until {saved().getJSONObject("wakeTv").getInt("key")==0})
            assertEquals(KeyEvent.KEYCODE_F9,saved().getInt("key"))
        }
    }

    @Test fun originalRemoteKeyCaptureFiltersWhenModuleOff() = fixture(false,serviceEnabled=true) {
        val handler=SmartHomeHotkeyService::class.java.getDeclaredMethod("onKeyEvent",KeyEvent::class.java).apply {isAccessible=true}
        val flag=android.accessibilityservice.AccessibilityServiceInfo.FLAG_REQUEST_FILTER_KEY_EVENTS
        val file=AtomicFile(File(context.noBackupFilesDir,"smart-home.json"))
        fun saved()=JSONObject(file.readFully().toString(Charsets.UTF_8))
        assertTrue(until {main {(service()?.serviceInfo?.flags?.and(flag))==0}})
        ActivityScenario.launch(SmartHomeSettingsActivity::class.java).use { scenario ->
            waitForFocus(SmartHomeSettingsActivity::class.java)
            val entry=androidx.test.uiautomator.UiScrollable(androidx.test.uiautomator.UiSelector().scrollable(true))
            entry.scrollIntoView(androidx.test.uiautomator.UiSelector().text("Remote key: KEYCODE_F9"))
            scenario.onActivity { activity ->
                fun views(v:View):List<View> = listOf(v)+(if(v is android.view.ViewGroup) (0 until v.childCount).flatMap { views(v.getChildAt(it)) } else emptyList())
                val row=views(activity.findViewById(android.R.id.content)).filterIsInstance<android.widget.Button>().single {it.text.toString()=="Remote key: KEYCODE_F9"}
                assertTrue(row.requestFocusFromTouch())
            }
            device.pressDPadCenter()
            assertTrue(until {device.hasObject(androidx.test.uiautomator.By.textStartsWith("Press the desired remote key"))})
            assertTrue(until {main {(service()?.serviceInfo?.flags?.and(flag))==flag}})
            main {
                val bound=checkNotNull(service())
                assertEquals(flag,checkNotNull(bound.serviceInfo).flags and flag)
                val now=SystemClock.uptimeMillis()
                val key=199
                assertEquals(true,handler.invoke(bound,KeyEvent(now,now,KeyEvent.ACTION_DOWN,key,0)))
                assertEquals(true,handler.invoke(bound,KeyEvent(now,now+20,KeyEvent.ACTION_UP,key,0)))
                assertNull(servicePanel(bound))
            }
            assertTrue(until {saved().getInt("key")==199})
            assertFalse(saved().getBoolean("enabled"))
            assertTrue(until {main {(service()?.serviceInfo?.flags?.and(flag))==0}})
        }
    }

    @Test fun smartHomeOffLocalGearAndMenuToggleWithoutLosingFocus() = fixture(false) {
        ActivityScenario.launch(SettingsActivity::class.java).use { scenario ->
            waitForFocus(SettingsActivity::class.java)
            lateinit var activity:SettingsActivity
            lateinit var panel:View
            scenario.onActivity {
                activity=it;panel=activityPanel(it)
            }
            assertTrue(until {main { panel.translationX<=0.5f && panel.findFocus()!=null }})
            val focused=main {checkNotNull(panel.findFocus())}
            fun menu() {
                val now=SystemClock.uptimeMillis()
                assertTrue(activity.dispatchKeyEvent(KeyEvent(now,now,KeyEvent.ACTION_DOWN,KeyEvent.KEYCODE_MENU,0)))
                assertTrue(activity.dispatchKeyEvent(KeyEvent(now,now+1,KeyEvent.ACTION_UP,KeyEvent.KEYCODE_MENU,0)))
            }
            main {menu();menu()}
            assertTrue(until {main {!activity.isFinishing && panel.translationX<=0.5f}})
            assertSame(focused,main {panel.findFocus()})
            scenario.onActivity { assertTrue(SettingsActivity.openControlCenter(it)) }
            assertTrue("Second gear invocation closes local fallback",until {scenario.state==Lifecycle.State.DESTROYED})
            assertFalse(main { panel.isAttachedToWindow })
        }
    }
}
