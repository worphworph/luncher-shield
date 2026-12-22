package com.luncher.domain.apps

/** Selected app for the optional VPN shortcut. */
interface VpnShortcut {
    fun read(): LaunchableApp?
    fun save(app: LaunchableApp?)
    fun addListener(listener: () -> Unit)
    fun removeListener(listener: () -> Unit)
}

object NoVpnShortcut : VpnShortcut {
    override fun read(): LaunchableApp? = null
    override fun save(app: LaunchableApp?) = Unit
    override fun addListener(listener: () -> Unit) = Unit
    override fun removeListener(listener: () -> Unit) = Unit
}

/** Whether a VPN transport is visible to this application; null before it can be checked. */
interface VpnStatus {
    fun start(listener: (Boolean?) -> Unit)
    fun stop()
}

object NoVpnStatus : VpnStatus {
    override fun start(listener: (Boolean?) -> Unit) = listener(null)
    override fun stop() = Unit
}
