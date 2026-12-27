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

    @Test fun onlyExactShellBridgeNotificationCanOfferSafeBasename() {
        val tag = "termux_bridge_file_123e4567-e89b-12d3-a456-426614174000"
        fun parse(file: String, pkg: String = "com.android.shell", uid: Int = 2000, title: String = "Termux Bridge", id: String = tag, opPkg: String = "com.android.shell") =
            BridgeFileNotification.filename(pkg, uid, id, title, file, opPkg)
        assertEquals("Luncher 1.0.29.apk", parse("Luncher 1.0.29.apk"))
        for (file in listOf("", ".", "..", "../a.apk", "a/b.apk", "a\\b.apk", "a\n.apk", " a.apk")) assertEquals(null, parse(file))
        assertEquals(null, parse("a.apk", pkg = "android"))
        assertEquals(null, parse("a.apk", uid = 1000))
        assertEquals(null, parse("a.apk", opPkg = "other"))
        assertEquals(com.luncher.domain.settings.NotificationKind.RECEIVED_FILES,
            com.luncher.domain.settings.notificationKind(null, true, parse("a.apk") != null))
        assertEquals(com.luncher.domain.settings.NotificationKind.SYSTEM,
            com.luncher.domain.settings.notificationKind(null, true, parse("a.apk", opPkg = "other") != null))
        assertEquals(null, parse("a.apk", title = "Other"))
        assertEquals(null, parse("a.apk", id = "termux_bridge_file_not-a-uuid"))
    }

    @Test fun receivedFilesDefaultOnForExistingFiltersAndRestoreDefault() {
        val context = RuntimeEnvironment.getApplication()
        val prefs = com.luncher.launcher.ui.NotificationFilterPreferences
        val received = com.luncher.domain.settings.NotificationKind.RECEIVED_FILES
        val system = com.luncher.domain.settings.NotificationKind.SYSTEM
        val stored = prefs.preferences(context)
        stored.edit().clear().putStringSet("kinds", setOf(system.name)).commit()
        try {
            val initial = prefs.read(context)
            assertEquals(setOf(system, received), initial.kinds)
            prefs.save(context, initial.copy(kinds = initial.kinds - received))
            assertEquals(setOf(system), prefs.read(context).kinds)
            prefs.save(context, com.luncher.domain.settings.NotificationFilters())
            assertTrue(received in prefs.read(context).kinds)
        } finally { stored.edit().clear().commit() }
    }

    @Test fun receivedFileRowsShowFilenameAndIconButOrdinaryRowsRemainUnchanged() {
        val application = RuntimeEnvironment.getApplication() as HomeTestApplication
        application.graph = TestHomeGraph(application)
        val active = listOf(
            HomeNotification("file", "Shell", "Termux Bridge", "document.pdf", true, "document.pdf"),
            HomeNotification("ordinary", "Android", "Battery", "15%", false)
        )
        val source = object : NotificationSource {
            override fun read() = active
            override fun dismiss(key: String) = Unit
        }
        val controller = Robolectric.buildActivity(HomeActivity::class.java).setup()
        try {
            HomeNotifications.connected(source)
            controller.get().findViewById<View>(R.id.home_notifications).performClick()
            val list = ShadowAlertDialog.getLatestAlertDialog().listView
            val file = list.adapter.getView(0, null, list) as android.widget.TextView
            assertEquals("document.pdf", file.text.toString())
            assertTrue(file.compoundDrawablesRelative[0] != null)
            val ordinary = list.adapter.getView(1, file, list) as android.widget.TextView
            assertEquals("Android — Battery", ordinary.text.toString())
            assertEquals(null, ordinary.compoundDrawablesRelative[0])
        } finally {
            HomeNotifications.disconnected(source)
            controller.pause().stop().destroy()
        }
    }

    @Test fun receivedFileDetailHasLargeIconAndWrapsCompleteFilename() {
        val context = RuntimeEnvironment.getApplication()
        val name = "long_".repeat(40) + "document.pdf"
        val detail = receivedFileDetailView(context, name)
        val row = detail.getChildAt(0) as android.widget.LinearLayout
        val icon = row.getChildAt(0) as android.widget.ImageView
        val text = row.getChildAt(1) as android.widget.TextView
        val expected = (56 * context.resources.displayMetrics.density).toInt()
        assertEquals(expected, icon.layoutParams.width)
        assertEquals(expected, icon.layoutParams.height)
        assertEquals(name, text.text.toString())
        assertTrue(text.maxLines > 1)
        assertEquals(null, text.ellipsize)
        assertEquals(1f, (text.layoutParams as android.widget.LinearLayout.LayoutParams).weight)
    }

    @Test fun receivedFileTypesHaveDistinctIconsAndUnknownTypesUseGeneric() {
        val expected = mapOf(
            "document.PDF" to R.drawable.home_file_pdf, "photo.jpg" to R.drawable.home_file_picture,
            "app.APK" to R.drawable.home_file_apk, "archive.tar.gz" to R.drawable.home_file_archive,
            "music.flac" to R.drawable.home_file_audio, "movie.mkv" to R.drawable.home_file_video,
            "notes.txt" to R.drawable.home_file_text, "readme" to R.drawable.home_file_generic,
            "file.unknown" to R.drawable.home_file_generic)
        for ((filename, icon) in expected) assertEquals(icon, receivedFileIconRes(filename))
        assertEquals(8, expected.values.toSet().size)
    }

    @Test fun bridgeFileActionsUseReadOnlyViewerAndNeverGenericApkFallback() {
        val uri = android.net.Uri.parse("content://com.android.externalstorage.documents/document/test")
        val apk = BridgeFileOpener.viewIntent(uri, "Luncher.APK", "application/octet-stream")
        assertEquals(android.content.Intent.ACTION_VIEW, apk.action)
        assertEquals("application/vnd.android.package-archive", apk.type)
        assertEquals(uri, apk.data)
        assertEquals(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION, apk.flags)
        assertEquals(null, BridgeFileOpener.fallbackChooser(apk))

        val picture = BridgeFileOpener.viewIntent(uri, "picture.png", "image/png")
        assertEquals("image/png", picture.type)
        val generic = BridgeFileOpener.viewIntent(uri, "archive.unknownextension", null)
        assertEquals("application/octet-stream", generic.type)
        val fallback = BridgeFileOpener.fallbackChooser(picture)!!
        assertEquals(android.content.Intent.ACTION_CHOOSER, fallback.action)
        @Suppress("DEPRECATION")
        val target = fallback.getParcelableExtra<android.content.Intent>(android.content.Intent.EXTRA_INTENT)!!
        assertEquals("*/*", target.type)
        assertEquals(uri, target.data)
        assertEquals(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION, target.flags)
    }

    @Test fun bridgeAcceptsOnlyExactPrimaryDownloadsOrLegacyTree() {
        fun uri(id: String, authority: String = "com.android.externalstorage.documents") =
            android.provider.DocumentsContract.buildTreeDocumentUri(authority, id)
        assertTrue(BridgeFileOpener.validTree(uri("primary:Download/TV Bridge")))
        assertTrue(BridgeFileOpener.validTree(uri("primary:Download")))
        for (id in listOf("primary:", "primary:Download/TV Bridge/other", "USB:Download/TV Bridge")) {
            assertFalse(BridgeFileOpener.validTree(uri(id)))
        }
        assertFalse(BridgeFileOpener.validTree(uri("primary:Download/TV Bridge", "example.invalid")))
    }
    @Test fun receivedFileResolvesRootFirstAndLegacyOnlyWhenMissing() {
        val root=java.nio.file.Files.createTempDirectory("received-test").toFile().canonicalFile
        try {
            val legacy=java.io.File(root,"TV Bridge").apply { mkdir() }
            val old=java.io.File(legacy,"file.apk").apply { writeText("old") }
            val current=java.io.File(root,"file.apk").apply { writeText("new") }
            assertEquals(current,BridgeFileOpener.resolveDownload(root,"file.apk"))
            val rootUri=BridgeReceivedFileProvider.uri("com.example",root,current)
            assertEquals(listOf("file","root","file.apk"),rootUri.pathSegments)
            current.delete()
            assertEquals(old,BridgeFileOpener.resolveDownload(root,"file.apk"))
            val legacyUri=BridgeReceivedFileProvider.uri("com.example",root,old)
            assertEquals(listOf("file","legacy","file.apk"),legacyUri.pathSegments)
            assertEquals(null,BridgeFileOpener.resolveDownload(root,"../file.apk"))
            assertEquals(null,BridgeFileOpener.resolveDownload(root,"TV Bridge"))
            assertEquals(null,BridgeFileOpener.resolveDownload(root,"missing.apk"))
        } finally { root.deleteRecursively() }
    }
    @Test fun progressReceiptsAreStrictAndMonotonicWithoutFileActions() {
        val id="4c535b68-011b-4cb6-aa8d-6abeaa1f4c34"
        val other="5c535b68-011b-4cb6-aa8d-6abeaa1f4c34"
        fun event(written:Long,state:String="progress",name:String="exact.apk",request:String=id,total:Long=100L)=
            BridgeTransferProgress.Event.parse(request,name,written,total,state)
        assertEquals(null,event(1,name="../secret"))
        assertEquals(null,event(101))
        assertTrue(event(10,"finished")!=null)
        assertEquals(null,event(10,total=0)!!.percent)
        assertEquals(null,event(10,"unknown"))
        assertEquals(null,event(1,request="invalid"))
        val tracker=BridgeTransferProgress.Tracker()
        assertTrue(tracker.accept(event(0)!!,1000))
        assertTrue(tracker.accept(event(10)!!,1100))
        assertEquals(10,tracker.active!!.percent!!)
        assertFalse(tracker.accept(event(9)!!,1200))
        assertFalse(tracker.accept(event(10)!!,1201))
        assertFalse(tracker.accept(event(20,name="other.apk")!!,1202))
        assertFalse(tracker.accept(event(20,request=other)!!,1203))
        assertFalse(tracker.expired(1100+BridgeTransferProgress.IDLE_MS-1))
        assertTrue(tracker.expired(1100+BridgeTransferProgress.IDLE_MS))
        assertTrue(tracker.accept(event(40)!!,50000))
        assertTrue(tracker.accept(event(0,"failed")!!,51000))
        assertEquals(null,tracker.active)
        assertFalse(tracker.accept(event(50)!!,52000))
        assertTrue(tracker.accept(event(1,request=other,total=0)!!,52000))
        assertEquals(null,tracker.active!!.percent)
        assertTrue(tracker.accept(event(1,request=other,total=100)!!,52100))
        assertEquals(1,tracker.active!!.percent!!)
        assertTrue(tracker.accept(event(98,"finished",request=other,total=0)!!,53000))
        assertEquals(null,tracker.active)
        assertFalse(tracker.accept(event(90,request=other)!!,54000))
    }
    @Test fun transferOverlayAnchorsToVisibleIconNotTallClockOrLogo() {
        // 32dp top, 40dp control, 8dp internal padding, 3dp visual gap.
        assertEquals(67,BridgeTransferOverlay.iconEdgeY(32,40,8,3,16))
        // Scaled icon and a different actual screen position use the same optical edge.
        assertEquals(89,BridgeTransferOverlay.iconEdgeY(46,50,10,3,16))
        assertEquals(16,BridgeTransferOverlay.iconEdgeY(-40,40,8,3,16))
    }
    @Test fun transferOverlayDefersOnlyMatchingProgressAndTrustedCompletion() {
        val id="4c535b68-011b-4cb6-aa8d-6abeaa1f4c34"
        val event=BridgeTransferProgress.Event.parse(id,"received.apk",10,100,"progress")!!
        val tag="termux_bridge_file_"+id
        fun defer(active:BridgeTransferProgress.Event?,pkg:String,notificationTag:String?,title:String,
            text:String?,trusted:String?,progress:Boolean)=
            TransferNotificationVisibility.defer(active,pkg,notificationTag,title,text,trusted,progress)
        assertTrue(defer(event,"com.android.shell",tag,"Termux Bridge","received.apk","received.apk",false))
        assertTrue(defer(event,"com.termux",null,"received.apk",null,null,true))
        assertTrue(defer(event,"org.tvbridge.browser.gecko.dev",id,"Downloading",null,null,true))
        assertFalse(defer(event,"com.termux",null,"Termux running",null,null,false))
        assertFalse(defer(event,"com.termux",null,"another.apk",null,null,true))
        assertFalse(defer(event,"android",null,"Battery","15%",null,true))
        assertFalse(defer(event,"com.other",id,"received.apk",null,null,true))
        assertFalse(defer(event,"com.android.shell",tag,"Termux Bridge","received.apk",null,false))
        assertFalse(defer(null,"com.android.shell",tag,"Termux Bridge","received.apk","received.apk",false))
        val received=com.luncher.domain.settings.NotificationKind.RECEIVED_FILES
        val filters=com.luncher.domain.settings.NotificationFilters()
        val disabled=filters.copy(kinds=filters.kinds-received)
        assertTrue(filters.allows("com.android.shell",received,false,false))
        assertFalse(disabled.allows("com.android.shell",received,false,false))
        // Completion after the overlay is gone obeys identical filter logic.
        assertFalse(disabled.allows("com.android.shell",received,true,true))
        assertTrue(disabled.allows("android",com.luncher.domain.settings.NotificationKind.SYSTEM,true,false))
    }
    @Test fun browserForegroundEvidenceOnlySuppressesExactBrowserAndNeverStaleEvents() {
        val policy=TransferBrowserForeground
        val unknown=TransferBrowserForeground.Evidence()
        val browser=policy.reduce(unknown,policy.PACKAGE,1,100)
        assertTrue(browser.browser)
        assertEquals(browser,policy.reduce(browser,"com.other",2,101))
        assertEquals(browser,policy.reduce(browser,"com.other",1,99))
        val other=policy.reduce(browser,"com.other",1,102)
        assertFalse(other.browser)
        assertEquals(other,policy.reduce(other,policy.PACKAGE,1,100))
        assertFalse(policy.reduce(browser,policy.PACKAGE,2,103).browser)
        assertFalse(policy.reduce(browser,policy.PACKAGE,23,104).browser)
        val home=TransferBrowserForeground.Evidence(false,200)
        assertEquals(home,policy.reduce(home,policy.PACKAGE,1,199))
        assertTrue(policy.reduce(home,policy.PACKAGE,1,201).browser)
        assertFalse(policy.reduce(unknown,policy.PACKAGE+".other",1,100).browser)
    }
    @Test fun onlyExactOwnAndroidOverlayWarningIsExcludedFromEnvelope() {
        val own="com.luncher.launcher.shield"
        val tag="com.android.server.wm.AlertWindowNotification - "+own
        val other="com.android.server.wm.AlertWindowNotification - com.other"
        assertTrue(OwnOverlayNotice.matches(own,"android",1000,0,tag,tag,true))
        assertFalse(OwnOverlayNotice.matches(own,"android",1000,0,other,other,true))
        assertFalse(OwnOverlayNotice.matches(own,"android",1000,0,tag,other,true))
        assertFalse(OwnOverlayNotice.matches(own,"android",1000,0,other,tag,true))
        assertFalse(OwnOverlayNotice.matches(own,"android",1000,1,tag,tag,true))
        assertFalse(OwnOverlayNotice.matches(own,"android",1000,0,tag,tag,false))
        assertFalse(OwnOverlayNotice.matches(own,"android",2000,0,tag,tag,true))
        assertFalse(OwnOverlayNotice.matches(own,"com.other",1000,0,tag,tag,true))
    }
}
