package com.luncher.launcher.home

import android.app.Notification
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

    override fun onListenerConnected() {
        super.onListenerConnected()
        onMain { HomeNotifications.connected(source) }
    }

    override fun onListenerDisconnected() {
        onMain { HomeNotifications.disconnected(source) }
        super.onListenerDisconnected()
    }

    override fun onDestroy() {
        onMain { HomeNotifications.disconnected(source) }
        super.onDestroy()
    }

    override fun onNotificationPosted(sbn: StatusBarNotification) = onMain { HomeNotifications.changed(source) }
    override fun onNotificationRemoved(sbn: StatusBarNotification) = onMain { HomeNotifications.changed(source) }

    @Suppress("DEPRECATION")
    private fun entries(): List<HomeNotification> = try {
        activeNotifications.orEmpty()
            .filter { showNotificationFlags(it.notification.flags) }
            .sortedByDescending { it.postTime }.map { sbn ->
            val extras = sbn.notification.extras
            val app = try {
                packageManager.getApplicationLabel(packageManager.getApplicationInfo(sbn.packageName, 0)).toString()
            } catch (_: PackageManager.NameNotFoundException) {
                sbn.packageName
            }
            val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty()
            val body = extras.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString()
                ?: extras.getCharSequence(Notification.EXTRA_TEXT)?.toString().orEmpty()
            HomeNotification(sbn.key, app, title, body, sbn.isClearable)
        }
    } catch (_: SecurityException) {
        emptyList()
    }

    private fun dismissEntry(key: String) {
        try { cancelNotification(key) } catch (_: SecurityException) { /* access revoked */ }
    }
}

internal data class HomeNotification(val key: String, val app: String, val title: String, val text: String, val clearable: Boolean)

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
