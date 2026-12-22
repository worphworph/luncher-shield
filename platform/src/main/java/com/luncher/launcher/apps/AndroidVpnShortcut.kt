package com.luncher.launcher.apps

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.Handler
import android.os.Looper
import com.luncher.domain.apps.LaunchableApp
import com.luncher.domain.apps.VpnShortcut
import com.luncher.domain.apps.VpnStatus

class PreferencesVpnShortcut(context: Context) : VpnShortcut {
    private val preferences = context.getSharedPreferences("vpn_shortcut", Context.MODE_PRIVATE)
    private val listeners = mutableListOf<() -> Unit>()
    override fun read(): LaunchableApp? {
        val pkg = preferences.getString("package", null) ?: return null
        val activity = preferences.getString("activity", null) ?: return null
        return LaunchableApp(pkg, activity)
    }
    override fun save(app: LaunchableApp?) {
        preferences.edit().clear().apply {
            app?.let { putString("package", it.packageName).putString("activity", it.activityName) }
        }.apply()
        listeners.toList().forEach { it() }
    }
    override fun addListener(listener: () -> Unit) { listeners += listener }
    override fun removeListener(listener: () -> Unit) { listeners -= listener }
}

/** Listens while Home is visible, without a service, a polling loop or internet requests. */
class AndroidVpnStatus(context: Context) : VpnStatus {
    private val manager = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
    private val main = Handler(Looper.getMainLooper())
    private var callback: ConnectivityManager.NetworkCallback? = null

    @Suppress("DEPRECATION")
    private fun active(): Boolean = manager.allNetworks.any {
        manager.getNetworkCapabilities(it)?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true
    }

    override fun start(listener: (Boolean?) -> Unit) {
        stop()
        val observer = object : ConnectivityManager.NetworkCallback() {
            private fun changed() {
                main.post { if (callback === this) listener(runCatching { active() }.getOrNull()) }
            }
            override fun onAvailable(network: Network) = changed()
            override fun onLost(network: Network) = changed()
            override fun onCapabilitiesChanged(network: Network, networkCapabilities: NetworkCapabilities) = changed()
        }
        callback = observer
        try {
            manager.registerNetworkCallback(NetworkRequest.Builder()
                .removeCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)
                .addTransportType(NetworkCapabilities.TRANSPORT_VPN).build(), observer)
            listener(active())
        } catch (_: SecurityException) {
            callback = null
            listener(null)
        }
    }

    override fun stop() {
        callback?.let { runCatching { manager.unregisterNetworkCallback(it) } }
        callback = null
    }
}
