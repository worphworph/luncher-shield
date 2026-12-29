package com.luncher.launcher.settings

import android.app.Dialog
import android.view.KeyEvent
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import androidx.test.core.app.ActivityScenario
import androidx.test.espresso.Espresso.onView
import androidx.test.espresso.action.ViewActions.pressKey
import androidx.test.espresso.matcher.RootMatchers.isDialog
import androidx.test.espresso.matcher.ViewMatchers.hasFocus
import androidx.test.espresso.matcher.ViewMatchers.isRoot
import androidx.test.espresso.matcher.ViewMatchers.isDisplayed
import androidx.test.espresso.matcher.ViewMatchers.withTagValue
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.luncher.launcher.testing.waitForFocus
import com.luncher.launcher.testing.waitForHomeScreen
import com.luncher.launcher.testing.waitUntilMatches
import org.hamcrest.Matchers.equalTo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class DeviceStatusFreeRamFocusTest {
    private fun tagged(tag: String) = withTagValue(equalTo<Any>(tag))
    private fun focused(tag: String, dialog: Boolean = false) =
        waitUntilMatches(tagged(tag), hasFocus(), 5_000L, root = if (dialog) isDialog() else null)
    private fun key(code: Int, dialog: Boolean = false) {
        val view = onView(isRoot())
        if (dialog) view.inRoot(isDialog()).perform(pressKey(code)) else view.perform(pressKey(code))
    }

    @Test
    fun actualDeviceStatus_freeRamReachableInBothModesAndAfterRefresh() {
        waitForHomeScreen()
        ActivityScenario.launch(DeviceStatusActivity::class.java).use { screen ->
            waitForFocus(DeviceStatusActivity::class.java)
            fun focus(tag: String) {
                screen.onActivity { check(it.window.decorView.findViewWithTag<View>(tag).requestFocus()) }
            }
            focus("toolbar-1")
            key(KeyEvent.KEYCODE_DPAD_CENTER)
            waitUntilMatches(tagged("free-ram"),isDisplayed(),5_000L)
            fun traverse() {
                focus("process-uninstall-protection")
                key(KeyEvent.KEYCODE_DPAD_DOWN)
                focused("free-ram")
                key(KeyEvent.KEYCODE_DPAD_UP)
                focused("process-uninstall-protection")
            }
            traverse() // All processes, no real Shizuku/force stop involved.
            focus("playback-toggle")
            key(KeyEvent.KEYCODE_DPAD_CENTER)
            traverse() // Cached processes; refresh may still be running.
            // Switch off and on again, navigating immediately, then ensure a queued rebuild does not steal focus.
            focus("playback-toggle")
            key(KeyEvent.KEYCODE_DPAD_CENTER)
            focus("playback-toggle")
            key(KeyEvent.KEYCODE_DPAD_CENTER)
            focus("process-uninstall-protection")
            key(KeyEvent.KEYCODE_DPAD_DOWN)
            focused("free-ram")
            android.os.SystemClock.sleep(1500)
            focused("free-ram")
            // Unavailable on an isolated emulator: OK must not enter a process-stopping confirmation.
            key(KeyEvent.KEYCODE_DPAD_CENTER)
            focused("free-ram")
        }
    }

    @Test
    fun realDpadLinks_allCachedReadyBusyAndEmpty_doNotSkipFreeRam() {
        waitForHomeScreen()
        ActivityScenario.launch(DeviceStatusActivity::class.java).use { screen ->
            waitForFocus(DeviceStatusActivity::class.java)
            // Same production linking/availability implementation, with fake process states:
            // no privileged device calls and no actual processes can be stopped.
            for (cached in listOf(false,true)) for ((busy,authorized,eligible) in listOf(
                Triple(false,true,3), Triple(true,true,3), Triple(false,true,0), Triple(false,false,3)
            )) {
                lateinit var dialog: Dialog
                screen.onActivity { activity ->
                    val panel=LinearLayout(activity).apply { orientation=LinearLayout.VERTICAL }
                    fun button(name:String)=Button(activity).apply { text=name; tag=name; isFocusable=true }
                    val above=LinearLayout(activity).apply { orientation=LinearLayout.HORIZONTAL }
                    val exit=button("exit"); val auto=button("auto")
                    above.addView(exit); above.addView(auto); panel.addView(above)
                    val protection=button("protection"); val free=button("free")
                    panel.addView(protection); panel.addView(free)
                    val select=if(cached) button("select").apply { isEnabled=eligible>0 && !busy } else null
                    val stop=if(cached) button("stop").apply { isEnabled=false } else null
                    if(cached) {
                        panel.addView(LinearLayout(activity).apply { orientation=LinearLayout.HORIZONTAL
                            addView(checkNotNull(select)); addView(checkNotNull(stop)) })
                    }
                    val process=button("process"); panel.addView(process)
                    ProcessPanelFocus.link(exit,auto,protection,free,select,stop,process)
                    val expected=if(busy) ProcessPanelFocus.FreeRamAvailability.REFRESHING
                        else if(!authorized) ProcessPanelFocus.FreeRamAvailability.NEED_SHIZUKU
                        else if(eligible==0) ProcessPanelFocus.FreeRamAvailability.NO_ELIGIBLE
                        else ProcessPanelFocus.FreeRamAvailability.READY
                    var confirmations=0
                    assertEquals(expected,ProcessPanelFocus.request(busy,authorized,eligible) { confirmations++ })
                    assertEquals(if(expected==ProcessPanelFocus.FreeRamAvailability.READY) 1 else 0,confirmations)
                    dialog=Dialog(activity).apply { setContentView(panel); show() }
                    assertTrue(protection.requestFocus())
                }
                try {
                    focused("protection",true)
                    key(KeyEvent.KEYCODE_DPAD_DOWN,true); focused("free",true)
                    key(KeyEvent.KEYCODE_DPAD_DOWN,true)
                    focused(if(cached && eligible>0 && !busy) "select" else "process",true)
                    key(KeyEvent.KEYCODE_DPAD_UP,true); focused("free",true)
                    key(KeyEvent.KEYCODE_DPAD_UP,true); focused("protection",true)
                } finally { screen.onActivity { dialog.dismiss() } }
            }
        }
    }
}
