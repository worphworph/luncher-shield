package com.luncher.launcher.settings

/** Only explicitly selected launchable third-party apps, plus the Play Store. */
internal object AutoStopPolicy {
    private val packageName=Regex("""[A-Za-z][A-Za-z0-9_]*(?:\.[A-Za-z0-9_]+)+""")
    fun isAllowed(name:String,own:String,ordinary:Boolean):Boolean =
        packageName.matches(name) && name!=own &&
            name!="com.luncher.launcher" && name!="com.luncher.launcher.shield" &&
            name!="com.android.systemui" && name!="com.android.settings" &&
            name!="com.android.tv.settings" && name!="com.google.android.gms" &&
            name!="com.google.android.katniss" && name!="com.google.android.tts" &&
            name!="moe.shizuku.privileged.api" &&
            name!="com.termux" && !name.startsWith("com.termux.") &&
            !name.startsWith("org.tvbridge.") && (ordinary || name=="com.android.vending")

    /** Accept only this launcher's actual Home activity, never an app or its settings panel. */
    fun homeInForeground(line:String,own:String):Boolean {
        val component=Regex("""\bu0\s+([A-Za-z0-9_.]+/[^ }\s]+)""").find(line)?.groupValues?.get(1) ?: return false
        return component == own+"/com.luncher.launcher.home.HomeActivity" || component == own+"/.home.HomeActivity"
    }

    fun targets(selected:Set<String>,boot:Boolean,returned:String?):Set<String> =
        if(boot) selected else if(returned!=null && returned in selected) setOf(returned) else emptySet()
}
