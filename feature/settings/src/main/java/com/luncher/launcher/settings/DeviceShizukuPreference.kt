package com.luncher.launcher.settings

import android.content.Context

/** Local opt-in only. Never claims to control the global Shizuku server. */
internal class DeviceShizukuPreference(context:Context) {
    private val store=context.applicationContext.getSharedPreferences("device_diagnostics",Context.MODE_PRIVATE)
    var enabled:Boolean
        get()=store.getBoolean("shizuku_enabled",true)
        set(value) { store.edit().putBoolean("shizuku_enabled",value).apply() }

    companion object {
        const val MANAGER_PACKAGE="moe.shizuku.privileged.api"
        const val MANAGER_ACTIVITY="moe.shizuku.manager.MainActivity"
    }
}
