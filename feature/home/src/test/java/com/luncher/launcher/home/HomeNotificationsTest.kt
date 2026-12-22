package com.luncher.launcher.home

import android.app.Notification
import android.view.View
import com.luncher.launcher.testing.TV_1080P
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowAlertDialog

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = TV_1080P)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class HomeNotificationsTest {
    @Test fun `background service status is hidden but ongoing system alerts remain`() {
        val serviceStatus = Notification.FLAG_FOREGROUND_SERVICE or Notification.FLAG_ONGOING_EVENT or Notification.FLAG_NO_CLEAR
        assertFalse(showNotificationFlags(serviceStatus))
        assertTrue(showNotificationFlags(Notification.FLAG_ONGOING_EVENT or Notification.FLAG_NO_CLEAR))
        assertTrue(showNotificationFlags(0))
    }

    @Test fun `envelope follows active notifications rather than reading them`() {
        val application = RuntimeEnvironment.getApplication() as HomeTestApplication
        application.graph = TestHomeGraph(application)
        var active = emptyList<HomeNotification>()
        val source = object : NotificationSource {
            override fun read() = active
            override fun dismiss(key: String) { active = active.filterNot { it.key == key } }
        }
        val controller = Robolectric.buildActivity(HomeActivity::class.java).setup()
        val envelope = controller.get().findViewById<View>(R.id.home_notifications)
        try {
            HomeNotifications.connected(source)
            assertEquals(View.GONE, envelope.visibility)
            active = listOf(HomeNotification("test", "Android", "Battery", "Test 15%", false))
            HomeNotifications.changed(source)
            assertEquals(View.VISIBLE, envelope.visibility)
            assertTrue(envelope.performClick())
            assertTrue(ShadowAlertDialog.getLatestAlertDialog().isShowing)
            assertEquals(View.VISIBLE, envelope.visibility)
            active = emptyList()
            HomeNotifications.changed(source)
            assertEquals(View.GONE, envelope.visibility)
        } finally {
            HomeNotifications.disconnected(source)
            controller.pause().stop().destroy()
        }
    }
}
