package com.luncher.launcher.settings

/** Explicitly selected ordinary apps and noncritical system apps. */
internal object AutoStopPolicy {
    private val packageName=Regex("""[A-Za-z][A-Za-z0-9_]*(?:\.[A-Za-z0-9_]+)+""")
    enum class BlockReason(val label:String) { CRITICAL("Critical"), PROTECTED("Protected"), DISABLED("Disabled"), UNAVAILABLE("Unavailable") }

    fun isAllowed(name:String,own:String):Boolean =
        packageName.matches(name) && name!=own && name!="com.android.systemui"

    // No app-type exclusions. Only the current Home/launcher and Android core are protected.
    fun blockedReason(name:String,own:String,home:String?,enabled:Boolean,uid:Int,persistent:Boolean):BlockReason? =
        when {
            name==own || name==home -> BlockReason.PROTECTED
            name=="com.android.systemui" || uid<10000 || persistent -> BlockReason.CRITICAL
            !enabled -> BlockReason.DISABLED
            !isAllowed(name,own) -> BlockReason.UNAVAILABLE
            else -> null
        }

    /** Accept only this launcher's actual Home activity, never an app or its settings panel. */
    fun homeInForeground(line:String,own:String):Boolean {
        val component=Regex("""\bu0\s+([A-Za-z0-9_.]+/[^ }\s]+)""").find(line)?.groupValues?.get(1) ?: return false
        return component == own+"/com.luncher.launcher.home.HomeActivity" || component == own+"/.home.HomeActivity"
    }

    fun targets(selected:Set<String>,boot:Boolean,returned:String?):Set<String> =
        if(boot) selected else if(returned!=null && returned in selected) setOf(returned) else emptySet()
}
