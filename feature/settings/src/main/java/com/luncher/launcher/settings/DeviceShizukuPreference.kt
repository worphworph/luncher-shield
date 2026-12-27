package com.luncher.launcher.settings

import android.content.Context

/** Desired mode; actual server availability is always checked separately. */
internal class DeviceShizukuPreference(context:Context) {
    private val store=context.applicationContext.getSharedPreferences("device_diagnostics",Context.MODE_PRIVATE)
    enum class Mode(val title:String) { AUTO("Auto"), OFF("Off"), ALWAYS("Always on") }
    var mode:Mode
        get()=store.getString("shizuku_mode",null)?.let { stored -> Mode.entries.firstOrNull { it.name==stored } }
            ?: migrate(store.getBoolean("shizuku_enabled",true),store.getBoolean("shizuku_auto_start",false))
        set(value) { store.edit().putString("shizuku_mode",value.name).apply() }
    val enabled:Boolean get()=mode!=Mode.OFF
    var lastBoot:Int
        get()=store.getInt("shizuku_boot_count",-1)
        set(value) { store.edit().putInt("shizuku_boot_count",value).apply() }

    companion object {
        internal fun migrate(enabled:Boolean,autoStart:Boolean):Mode = when {
            !enabled -> Mode.OFF
            autoStart -> Mode.ALWAYS
            else -> Mode.AUTO
        }
        const val MANAGER_PACKAGE="moe.shizuku.privileged.api"
        const val MANAGER_ACTIVITY="moe.shizuku.manager.MainActivity"
    }
}
