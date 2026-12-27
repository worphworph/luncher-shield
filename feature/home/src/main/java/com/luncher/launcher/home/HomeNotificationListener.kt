package com.luncher.launcher.home

import android.app.Notification
import android.content.SharedPreferences
import android.content.pm.ApplicationInfo
import com.luncher.domain.settings.notificationKind
import com.luncher.launcher.ui.NotificationFilterPreferences
import android.content.pm.PackageManager
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.os.Handler
import android.os.Looper

/** No polling or notification history: only Android's currently active notifications are read,
 * and only while a home screen is observing them. Nothing is persisted or transmitted. */
class HomeNotificationListener : NotificationListenerService() {
    private val main = Handler(Looper.getMainLooper())
    private val source = object : NotificationSource {
        override fun read() = entries()
        override fun dismiss(key: String) = dismissEntry(key)
    }

    private fun onMain(action: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) action() else main.post { action() }
    }

    private val filtersChanged = SharedPreferences.OnSharedPreferenceChangeListener { _, _ ->
        onMain { HomeNotifications.changed(source) }
    }

    override fun onCreate() {
        super.onCreate()
        NotificationFilterPreferences.preferences(this).registerOnSharedPreferenceChangeListener(filtersChanged)
    }

    override fun onListenerConnected() {
        super.onListenerConnected()
        onMain { HomeNotifications.connected(source) }
    }

    override fun onListenerDisconnected() {
        onMain { HomeNotifications.disconnected(source) }
        super.onListenerDisconnected()
    }

    override fun onDestroy() {
        NotificationFilterPreferences.preferences(this).unregisterOnSharedPreferenceChangeListener(filtersChanged)
        onMain { HomeNotifications.disconnected(source) }
        super.onDestroy()
    }

    override fun onNotificationPosted(sbn: StatusBarNotification) = onMain { HomeNotifications.changed(source) }
    override fun onNotificationRemoved(sbn: StatusBarNotification) = onMain { HomeNotifications.changed(source) }

    @Suppress("DEPRECATION")
    private fun entries(): List<HomeNotification> = try {
        val filters = NotificationFilterPreferences.read(this)
        activeNotifications.orEmpty().sortedByDescending { it.postTime }.mapNotNull { sbn ->
            val flags = sbn.notification.flags
            val ongoing = flags and Notification.FLAG_ONGOING_EVENT != 0
            val foreground = flags and Notification.FLAG_FOREGROUND_SERVICE != 0
            // Android itself retains this security notice. Do not duplicate Luncher's
            // own transfer overlay warning in its envelope, including async cancellation.
            if(android.os.Build.VERSION.SDK_INT>=29 && OwnOverlayNotice.matches(packageName,sbn.packageName,
                    sbn.uid,sbn.id,sbn.tag,sbn.notification.channelId,ongoing)) return@mapNotNull null
            if (sbn.packageName in filters.blockedPackages) return@mapNotNull null
            val info = try { packageManager.getApplicationInfo(sbn.packageName, 0) }
                catch (_: PackageManager.NameNotFoundException) { null }
            val system = sbn.packageName == "android" || (info?.flags ?: 0) and
                (ApplicationInfo.FLAG_SYSTEM or ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) != 0
            val extras = sbn.notification.extras
            val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty()
            val bridgeFilename = if (android.os.Build.VERSION.SDK_INT >= 29)
                BridgeFileNotification.filename(sbn.packageName, sbn.uid, sbn.tag, title,
                    extras.getCharSequence(Notification.EXTRA_TEXT)?.toString(), sbn.opPkg)
                else null
            val text = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString()
            val progress = sbn.notification.category==Notification.CATEGORY_PROGRESS ||
                extras.getInt(Notification.EXTRA_PROGRESS_MAX,0)>0 || extras.getBoolean(Notification.EXTRA_PROGRESS_INDETERMINATE,false)
            if(TransferNotificationVisibility.defer(BridgeTransferOverlay.displayedTransfer(),sbn.packageName,
                    sbn.tag,title,text,bridgeFilename,progress)) return@mapNotNull null
            val kind = notificationKind(sbn.notification.category, system, trustedReceivedFile = bridgeFilename != null)
            if (!filters.allows(sbn.packageName, kind, ongoing, foreground)) return@mapNotNull null
            val app = info?.let { packageManager.getApplicationLabel(it).toString() } ?: sbn.packageName
            val body = extras.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString()
                ?: extras.getCharSequence(Notification.EXTRA_TEXT)?.toString().orEmpty()
            HomeNotification(sbn.key, app, title, body, sbn.isClearable, bridgeFilename)
        }
    } catch (_: SecurityException) {
        emptyList()
    }

    private fun dismissEntry(key: String) {
        try { cancelNotification(key) } catch (_: SecurityException) { /* access revoked */ }
    }
}

internal data class HomeNotification(val key: String, val app: String, val title: String, val text: String, val clearable: Boolean, val bridgeFilename: String? = null)

internal interface NotificationSource {
    fun read(): List<HomeNotification>
    fun dismiss(key: String)
}

internal object HomeNotifications {
    private var service: NotificationSource? = null
    private val listeners = linkedSetOf<() -> Unit>()

    fun connected(source: NotificationSource) {
        service = source
        notifyListeners()
    }

    fun disconnected(source: NotificationSource) {
        if (service !== source) return
        service = null
        notifyListeners()
    }

    fun changed(source: NotificationSource) {
        if (service === source) notifyListeners()
    }

    /** Transfer begin/end changes the local envelope without synthesizing Android notifications. */
    fun transferChanged() = notifyListeners()

    fun read(): List<HomeNotification> = service?.read().orEmpty()
    fun dismiss(key: String) = service?.dismiss(key)
    fun addListener(listener: () -> Unit) { listeners.add(listener); listener() }
    fun removeListener(listener: () -> Unit) { listeners.remove(listener) }
    private fun notifyListeners() = listeners.toList().forEach { it() }
}

/** Service status is not an alert. Ongoing alerts without a foreground-service flag (for
 * example a low remote battery or a pending system update) remain visible until Android removes them. */
internal fun showNotificationFlags(flags: Int): Boolean =
    flags and Notification.FLAG_FOREGROUND_SERVICE == 0 || flags and Notification.FLAG_ONGOING_EVENT == 0

/** Match exact transfer identity; never hide unrelated ongoing, system or completed alerts. */
internal object TransferNotificationVisibility {
    private val producers=setOf("com.termux","org.tvbridge.browser.gecko.dev")
    fun defer(active:BridgeTransferProgress.Event?,pkg:String,tag:String?,title:String,text:String?,
        trustedFilename:String?,progress:Boolean):Boolean {
        active ?: return false
        val exactId=tag?.equals("termux_bridge_file_"+active.id,ignoreCase=true)==true ||
            tag?.equals(active.id,ignoreCase=true)==true
        if(pkg=="com.android.shell" && trustedFilename!=null && exactId && trustedFilename==active.name) return true
        if(pkg !in producers || !progress) return false
        return exactId || title==active.name || text==active.name
    }
}

/** AOSP AlertWindowNotification Android 11 uses a per-package tag AND channel, id 0.
 * Never hide another app's overlay warning or any other Android System notification. */
internal object OwnOverlayNotice {
    private const val PREFIX="com.android.server.wm.AlertWindowNotification - "
    fun matches(ownPackage:String,pkg:String,uid:Int,id:Int,tag:String?,channel:String?,ongoing:Boolean):Boolean {
        val expected=PREFIX+ownPackage
        return pkg=="android" && uid==1000 && id==0 && ongoing && tag==expected && channel==expected
    }
}
