package com.luncher.launcher.home

import android.graphics.Color
import android.os.Looper
import android.widget.LinearLayout
import android.widget.TextView
import com.luncher.domain.apps.AppCustomization
import com.luncher.domain.apps.FakeAppCustomizations
import com.luncher.domain.apps.FakeInstalledApps
import com.luncher.domain.apps.FakeInstalledApps.Companion.app
import com.luncher.domain.apps.LaunchableApp
import com.luncher.launcher.testing.TV_1080P
import com.luncher.launcher.ui.AdaptiveTheme
import com.luncher.launcher.ui.PopupAppearance
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowAlertDialog

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = TV_1080P)
class HomeFolderTextTest {
    @Test fun `folder app labels have no static dark shadow when focus inverts the text`() {
        val application=RuntimeEnvironment.getApplication() as HomeTestApplication
        val alpha=app("Alpha")
        val beta=app("Beta")
        val folder=LaunchableApp.folder("test-folder-text")
        application.graph=object:TestHomeGraph(application) {
            override val installedApps=FakeInstalledApps(listOf(alpha,beta))
            override val appCustomizations=FakeAppCustomizations(mapOf(folder to AppCustomization(
                name="Apps",groupMembers=listOf(alpha.launchable,beta.launchable))))
        }
        val previous=PopupAppearance.readStored(application)
        val adaptive=AdaptiveTheme.isEnabled(application)
        AdaptiveTheme.setEnabled(application,false)
        PopupAppearance.save(application,previous.copy(color=Color.BLACK,opacity=100))
        val controller=Robolectric.buildActivity(HomeActivity::class.java).setup()
        try {
            val tiles=controller.get().findViewById<AppTilesView>(R.id.home_apps)
            val tile=(0 until tiles.childCount).map { tiles.getChildAt(it) as AppTileView }
                .first { it.app.launchable==folder }
            assertTrue(tile.performClick())
            shadowOf(Looper.getMainLooper()).idle()
            val dialog=ShadowAlertDialog.getLatestAlertDialog()
            assertTrue(dialog.isShowing)
            val list=dialog.listView
            val row=list.adapter.getView(0,null,list) as LinearLayout
            val label=row.getChildAt(1) as TextView
            assertEquals(0f,label.shadowRadius,0f)
            assertEquals(0f,label.shadowDx,0f)
            assertEquals(0f,label.shadowDy,0f)
            dialog.dismiss()
        } finally {
            controller.pause().stop().destroy()
            PopupAppearance.save(application,previous)
            AdaptiveTheme.setEnabled(application,adaptive)
        }
    }
}
