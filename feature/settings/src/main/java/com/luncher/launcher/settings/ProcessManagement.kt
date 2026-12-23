package com.luncher.launcher.settings

import java.util.Locale

/** Only app details intent targets, never command strings or raw PIDs. */
internal object ProcessManagement {
    private val packageName=Regex("""[A-Za-z][A-Za-z0-9_]*(?:\.[A-Za-z0-9_]+)+""")
    fun validPackage(name:String,own:String)=name!=own && packageName.matches(name) &&
        name!="com.android.systemui" && name!="com.android.settings"

    fun protectedForPlayback(name:String,keyboard:String?,vpn:String?):Boolean {
        if(name==keyboard || name==vpn) return true
        val lower=name.lowercase(Locale.ROOT)
        return listOf("stremio","termux","bridge","vpn","keyboard","launcher").any { it in lower }
    }
}
