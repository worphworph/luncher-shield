package com.luncher.launcher.settings

import android.content.Context

/** Local opt-in only. Never claims to control the global Shizuku server. */
internal class DeviceShizukuPreference(context:Context) {
    private val store=context.applicationContext.getSharedPreferences("device_diagnostics",Context.MODE_PRIVATE)
    var enabled:Boolean
        get()=store.getBoolean("shizuku_enabled",true)
        set(value) { store.edit().putBoolean("shizuku_enabled",value).apply() }

    var autoStart:Boolean
        get()=store.getBoolean("shizuku_auto_start",false)
        set(value) { store.edit().putBoolean("shizuku_auto_start",value).apply() }
    var lastBoot:Int
        get()=store.getInt("shizuku_boot_count",-1)
        set(value) { store.edit().putInt("shizuku_boot_count",value).apply() }

    companion object {
        const val MANAGER_PACKAGE="moe.shizuku.privileged.api"
        const val MANAGER_ACTIVITY="moe.shizuku.manager.MainActivity"
    }
}
