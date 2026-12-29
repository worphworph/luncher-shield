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
@RunWith(AndroidJUnit4::class)
class SmartHomeOverlayTest {
    private val instrumentation=InstrumentationRegistry.getInstrumentation()
    private val context=ApplicationProvider.getApplicationContext<Context>()
    private val device by lazy { UiDevice.getInstance(instrumentation) }
    private val flags=UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES

    private fun command(cmd:String):String=instrumentation.getUiAutomation(flags).executeShellCommand(cmd).use { fd ->
        android.os.ParcelFileDescriptor.AutoCloseInputStream(fd).bufferedReader().use { it.readText().trim() }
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
                device.findObject(By.text("Remote key: Not assigned")).click()
                device.pressKeyCode(KeyEvent.KEYCODE_F9)
                assertTrue(device.wait(Until.hasObject(By.text("Remote key: KEYCODE_F9")),5000))
            }
            val existing=priorServices.takeUnless { it=="null" || it.isBlank() }
            val enabled=listOfNotNull(existing,component).joinToString(":")
            command("settings put secure enabled_accessibility_services '$enabled'")
            command("settings put secure accessibility_enabled 1")
            val manager=context.getSystemService(Context.ACCESSIBILITY_SERVICE) as AccessibilityManager
            val end=SystemClock.uptimeMillis()+10000
            while(manager.getEnabledAccessibilityServiceList(-1).none { it.resolveInfo.serviceInfo.name==SmartHomeHotkeyService::class.java.name } && SystemClock.uptimeMillis()<end)
                SystemClock.sleep(100)
            val info=manager.getEnabledAccessibilityServiceList(-1).firstOrNull { it.resolveInfo.serviceInfo.name==SmartHomeHotkeyService::class.java.name }
                ?: throw AssertionError("Smart Home service not enabled in test emulator: "+command("settings get secure enabled_accessibility_services"))
            assertEquals(0,info.capabilities and android.accessibilityservice.AccessibilityServiceInfo.CAPABILITY_CAN_RETRIEVE_WINDOW_CONTENT)
            SystemClock.sleep(800)
            context.startActivity(Intent(Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            device.waitForIdle()
            val previous=device.currentPackageName
            assertNotEquals(context.packageName,previous)
            // Unassigned keys never open a panel. Assigned key is one complete down/up.
            device.pressKeyCode(KeyEvent.KEYCODE_F8)
            assertFalse(device.wait(Until.hasObject(By.text("Lighting · Hue")),500))
            device.pressKeyCode(KeyEvent.KEYCODE_F9)
            assertTrue("global side overlay not visible",device.wait(Until.hasObject(By.text("Lighting · Hue")),5000))
            assertTrue(device.hasObject(By.text("Shortcuts")))
            assertTrue(device.hasObject(By.text("TV")))
            assertTrue(device.hasObject(By.text("Soundbar")))
            device.pressBack()
            assertTrue(device.wait(Until.gone(By.text("Lighting · Hue")),5000))
            device.waitForIdle()
            assertEquals(previous,device.currentPackageName)
        } finally {
            if(priorServices=="null" || priorServices.isBlank()) command("settings delete secure enabled_accessibility_services")
            else command("settings put secure enabled_accessibility_services '$priorServices'")
            if(priorEnabled=="null" || priorEnabled.isBlank()) command("settings delete secure accessibility_enabled")
            else command("settings put secure accessibility_enabled '$priorEnabled'")
            // Config belongs to this isolated test installation; clear only its private test file.
            java.io.File(context.noBackupFilesDir,"smart-home.json").delete()
            configurator.setUiAutomationFlags(previousFlags)
        }
    }
}
