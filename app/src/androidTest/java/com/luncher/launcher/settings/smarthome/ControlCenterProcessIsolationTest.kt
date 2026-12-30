package com.luncher.launcher.settings.smarthome

import android.app.Application
import android.app.UiAutomation
import android.content.ComponentName
import android.content.Context
import android.os.SystemClock
import android.view.KeyEvent
import android.view.View
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Configurator
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.UiScrollable
import androidx.test.uiautomator.UiSelector
import androidx.test.uiautomator.Until
import com.luncher.launcher.testing.waitForFocus
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

/** Test only in an Android TV emulator. Instrumentation itself is hosted in :control_center so
 * the exact independent main PID can be killed without stopping the validation process. */
@Suppress("DEPRECATION")
@RunWith(AndroidJUnit4::class)
class ControlCenterProcessIsolationTest {
    private val instrumentation=InstrumentationRegistry.getInstrumentation()
    private val context=ApplicationProvider.getApplicationContext<Context>()
    private val device by lazy {UiDevice.getInstance(instrumentation)}
    private val flags=UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES

    private fun command(cmd:String):String=instrumentation.getUiAutomation(flags).executeShellCommand(cmd).use {fd ->
        android.os.ParcelFileDescriptor.AutoCloseInputStream(fd).bufferedReader().use {it.readText().trim()}
    }
    private fun boundService():SmartHomeHotkeyService? {
        val field=SmartHomeHotkeyService::class.java.getDeclaredField("active").apply {isAccessible=true}
        return (field.get(null) as? java.lang.ref.WeakReference<*>)?.get() as? SmartHomeHotkeyService
    }
    private fun panel(service:SmartHomeHotkeyService):View? {
        val field=SmartHomeHotkeyService::class.java.getDeclaredField("panel").apply {isAccessible=true}
        return field.get(service) as? View
    }
    private fun texts(view:View?):List<android.widget.TextView> = when(view) {
        null -> emptyList()
        is android.widget.TextView -> listOf(view)
        is android.view.ViewGroup -> (0 until view.childCount).flatMap {texts(view.getChildAt(it))}
        else -> emptyList()
    }
    private fun waitFor(condition:()->Boolean,timeout:Long=5000):Boolean {
        val end=SystemClock.uptimeMillis()+timeout
        while(SystemClock.uptimeMillis()<end) {if(condition()) return true;SystemClock.sleep(100)}
        return condition()
    }
    private fun click(text:String) {
        val selector=By.text(text)
        if(!device.hasObject(selector)) runCatching {UiScrollable(UiSelector().scrollable(true)).scrollTextIntoView(text)}
        assertTrue("Missing $text",device.wait(Until.hasObject(selector),5000))
        device.findObject(selector).click();device.waitForIdle(2000);SystemClock.sleep(150)
    }
    private fun pids(name:String)=command("pidof $name").split(Regex("\\s+")).mapNotNull {it.toIntOrNull()}
    private fun pss(pid:Int):Long? {
        val data=command("dumpsys meminfo $pid")
        val value=Regex("TOTAL PSS:\\s*([0-9,]+)").find(data)?.groupValues?.get(1)
            ?: Regex("^\\s*TOTAL\\s+([0-9,]+)",RegexOption.MULTILINE).find(data)?.groupValues?.get(1)
        return value?.replace(",","")?.toLongOrNull()
    }
    @Test fun isolatedServiceSurvivesMainPidDeathWithSavedSettings() {
        assertTrue("PID death test is emulator-only",android.os.Build.HARDWARE in listOf("ranchu","goldfish") ||
            (android.os.Build.FINGERPRINT.contains("generic",true) && android.os.Build.MODEL.contains("sdk",true)))
        val pkg=context.packageName
        val isolated="$pkg:control_center"
        val ownPid=android.os.Process.myPid()
        assertEquals("Instrumentation process must be isolated",isolated,Application.getProcessName())
        assertEquals(isolated,context.packageManager.getServiceInfo(ComponentName(context,SmartHomeHotkeyService::class.java),0).processName)
        assertEquals(isolated,context.packageManager.getActivityInfo(ComponentName(context,SmartHomeSettingsActivity::class.java),0).processName)
        val configurator=Configurator.getInstance()
        val previousFlags=configurator.uiAutomationFlags;configurator.setUiAutomationFlags(flags)
        val priorServices=command("settings get secure enabled_accessibility_services")
        val priorEnabled=command("settings get secure accessibility_enabled")
        val component=pkg+"/"+SmartHomeHotkeyService::class.java.name
        val fixtureFile=java.io.File(context.noBackupFilesDir,"smart-home.json")
        val fixtureStore=android.util.AtomicFile(fixtureFile)
        fun read()=org.json.JSONObject(fixtureStore.readFully().toString(Charsets.UTF_8))
        val fixture=org.json.JSONObject().put("enabled",true).put("key",KeyEvent.KEYCODE_F9)
            .put("profiles",org.json.JSONArray().put(org.json.JSONObject().put("name","Isolation preview").put("icon","star")
                .put("actions",org.json.JSONArray().put(org.json.JSONObject().put("kind","TV_SCREEN_OFF")))))
        try {
            val stream=fixtureStore.startWrite();stream.write(fixture.toString().toByteArray(Charsets.UTF_8));fixtureStore.finishWrite(stream)
            val prior=priorServices.takeUnless {it=="null" || it.isBlank()}
            command("settings put secure enabled_accessibility_services "+listOfNotNull(prior,component).joinToString(":"))
            command("settings put secure accessibility_enabled 1")
            assertTrue("System binds isolated service",waitFor({boundService()!=null},10000))
            val beforeEditorService=checkNotNull(boundService())
            assertTrue(waitFor({beforeEditorService.serviceInfo.flags and android.accessibilityservice.AccessibilityServiceInfo.FLAG_REQUEST_FILTER_KEY_EVENTS!=0}))
            // Real editor in that same process; configurationChanged must update the already-bound
            // service without broadcasts, cross-process preferences, or a separate application.
            ActivityScenario.launch(SmartHomeSettingsActivity::class.java).use {
                waitForFocus(SmartHomeSettingsActivity::class.java)
                click("Control Center appearance");click("Corner radius · 6 dp")
                fun focusedClass()=device.findObject(By.focused(true))?.className
                device.pressDPadDown()
                for(step in 0..4) {if(focusedClass()=="android.widget.SeekBar") break;device.pressDPadUp();SystemClock.sleep(100)}
                for(step in 0..5) {if(focusedClass()=="android.widget.SeekBar") break;device.pressDPadDown();SystemClock.sleep(100)}
                assertEquals("android.widget.SeekBar",focusedClass());assertTrue(device.pressDPadRight())
                assertTrue(device.wait(Until.hasObject(By.text("7")),5000))
                val ok=By.res("android:id/button1");assertTrue(device.wait(Until.hasObject(ok),5000))
                // Confirm by remote, not UiAutomation touch (which can leave focus on the slider).
                instrumentation.setInTouchMode(false)
                for(step in 0..6) {
                    if(device.findObject(By.focused(true))?.resourceName=="android:id/button1") break
                    if(device.findObject(By.focused(true))?.resourceName=="android:id/button2") device.pressDPadRight()
                    else device.pressDPadDown()
                    SystemClock.sleep(100)
                }
                assertEquals("Expected positive button focused","android:id/button1",device.findObject(By.focused(true))?.resourceName)
                assertTrue(device.pressDPadCenter())
                assertTrue("Dialog must close",device.wait(Until.gone(ok),5000))
                val persisted=waitFor({runCatching {read().getJSONObject("appearance").optInt("radius")==7}.getOrDefault(false)})
                android.util.Log.i("TestRunner","ISOLATION_RADIUS persisted="+runCatching {read().optJSONObject("appearance")?.optInt("radius")}.getOrNull())
                assertTrue("Radius persistence",persisted)
            }
            assertTrue("Current service re-bound after editor",waitFor({boundService()!=null},5000))
            val service=checkNotNull(boundService())
            var cachedRadius=-1
            instrumentation.runOnMainSync {
                val c=SmartHomeHotkeyService::class.java.getDeclaredField("config").apply {isAccessible=true}.get(service)
                assertNotNull(c)
                val appearance=checkNotNull(c).javaClass.getDeclaredField("appearance").apply {isAccessible=true}.get(c)
                cachedRadius=checkNotNull(appearance).javaClass.getDeclaredField("radius").apply {isAccessible=true}.getInt(appearance)
                android.util.Log.i("TestRunner","ISOLATION_ACTIVE old=${System.identityHashCode(beforeEditorService)} current=${System.identityHashCode(service)} cacheRadius=$cachedRadius")
            }
            command("am start -n $pkg/com.luncher.launcher.home.HomeActivity")
            assertTrue("Main home process exists",waitFor({pids(pkg).isNotEmpty()},10000))
            val mainPid=pids(pkg).single()
            assertNotEquals(ownPid,mainPid);assertTrue(ownPid in pids(isolated))
            device.waitForIdle(2000);SystemClock.sleep(750)
            val mainPss=pss(mainPid);val servicePss=pss(ownPid)
            android.util.Log.i("TestRunner","ISOLATION_PIDS main=$mainPid control=$ownPid mainPssKiB=$mainPss controlPssKiB=$servicePss")
            // Kill exactly the other PID on the isolated emulator, not the package or service.
            val killed=command("run-as $pkg kill -9 $mainPid")
            assertTrue("Main PID must terminate: $killed",waitFor({mainPid !in pids(pkg)},5000))
            assertEquals("Bound Control Center remains same instance",service,boundService())
            assertTrue("Control process PID unchanged",ownPid in pids(isolated))
            android.util.Log.i("TestRunner","ISOLATION_MAIN_KILLED old=$mainPid current=${pids(pkg)} control=$ownPid afterPssKiB=${pss(ownPid)}")
            assertEquals(7,read().getJSONObject("appearance").optInt("radius"))
            assertEquals("Isolation preview",read().getJSONArray("profiles").getJSONObject(0).getString("name"))
            assertEquals("TV_SCREEN_OFF",read().getJSONArray("profiles").getJSONObject(0).getJSONArray("actions").getJSONObject(0).getString("kind"))
            assertEquals(KeyEvent.KEYCODE_F9,read().optInt("key"))
            instrumentation.setInTouchMode(false)
            // Request a hardware event from the runner; some emulator key paths bypass global
            // accessibility filters. When that happens, explicitly distinguish callback proof.
            java.io.File(context.filesDir,"isolation-key-request").writeText("f9")
            val hardware=waitFor({
                var shown=false
                instrumentation.runOnMainSync {shown=panel(service)?.isAttachedToWindow==true}
                shown
            },6000)
            if(!hardware) {
                android.util.Log.i("TestRunner","ISOLATION_SYSTEM_KEY_UNVERIFIED emulator; exercising same bound service callback")
                instrumentation.runOnMainSync {
                    val callback=SmartHomeHotkeyService::class.java.getDeclaredMethod("onKeyEvent",KeyEvent::class.java).apply {isAccessible=true}
                    val now=SystemClock.uptimeMillis()
                    assertEquals(true,callback.invoke(service,KeyEvent(now,now,KeyEvent.ACTION_DOWN,KeyEvent.KEYCODE_F9,0)))
                    assertEquals(true,callback.invoke(service,KeyEvent(now,now+100,KeyEvent.ACTION_UP,KeyEvent.KEYCODE_F9,0)))
                }
            }
            assertTrue("Panel after main process death",waitFor({
                var shown=false
                instrumentation.runOnMainSync {shown=texts(panel(service)).any {it.text.toString()=="Isolation preview" && it.isShown}}
                shown
            },5000))
            instrumentation.runOnMainSync {
                val opened=checkNotNull(panel(service))
                val appearance=opened.javaClass.getDeclaredField("appearance").apply {isAccessible=true}.get(opened)
                val actual=checkNotNull(appearance).javaClass.getDeclaredField("radius").apply {isAccessible=true}.getInt(appearance)
                android.util.Log.i("TestRunner","ISOLATION_PANEL_RADIUS actual=$actual persisted=7")
                assertEquals("Actual new panel uses saved radius",7,actual)
            }
            fun focused():String? {
                var value:String?=null
                instrumentation.runOnMainSync {value=(panel(service)?.findFocus() as? android.widget.TextView)?.text?.toString()}
                return value
            }
            assertTrue("Initial focus after main death",waitFor({focused()=="Isolation preview"},5000))
            assertTrue(device.pressDPadDown());assertTrue(waitFor({focused()=="System Settings"}))
            assertTrue(device.pressDPadUp());assertTrue(waitFor({focused()=="Isolation preview"}))
            assertEquals("Same service still handling input",service,boundService())
            assertTrue(ownPid in pids(isolated))
            android.util.Log.i("TestRunner","ISOLATION_HOTKEY_AFTER_MAIN_DEATH hardwareEmulator=$hardware control=$ownPid")
            instrumentation.getUiAutomation(flags).takeScreenshot()?.let { shot ->
                java.io.File(context.filesDir,"control-center-after-main-kill.jpg").outputStream().use {shot.compress(android.graphics.Bitmap.CompressFormat.JPEG,80,it)};shot.recycle()
            }
            assertTrue(device.pressBack());assertTrue(waitFor({panel(service)==null}))
            assertEquals("Current bound service cache also updated after editor",7,cachedRadius)
        } finally {
            command("settings put secure enabled_accessibility_services "+priorServices)
            command("settings put secure accessibility_enabled "+priorEnabled)
            fixtureFile.delete();configurator.setUiAutomationFlags(previousFlags)
        }
    }
}
