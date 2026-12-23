package com.luncher.launcher.settings

/** Only app details intent targets, never command strings or raw PIDs. */
internal object ProcessManagement {
    enum class Route { OWN_RESTART, APP_INFO, NONE }

    fun route(name:String,own:String)=when {
        name==own -> Route.OWN_RESTART
        validPackage(name,own) -> Route.APP_INFO
        else -> Route.NONE
    }

    private val packageName=Regex("""[A-Za-z][A-Za-z0-9_]*(?:\.[A-Za-z0-9_]+)+""")
    fun validPackage(name:String,own:String)=name!=own && packageName.matches(name) &&
        name!="com.android.systemui" && name!="com.android.settings"

    /** Stable partition after selected sort; protected rows remain visible. */
    fun <T> actionableFirst(sorted:List<T>,eligible:(T)->Boolean):List<T> {
        val (actionable,protected)=sorted.partition(eligible)
        return actionable+protected
    }
    fun eligibleSelection(approved:Set<String>,freshEligible:Set<String>):Set<String> = approved.intersect(freshEligible)

    /** Visibility is actual measured state; action eligibility has separate explicit safety reasons. */
    data class PlaybackState(val visible:Boolean,val eligible:Boolean,val reason:String?)
    fun playbackState(cached:Boolean,ordinary:Boolean,name:String,own:String,keyboard:String?,vpn:String?,home:Boolean=false):PlaybackState {
        if(!cached) return PlaybackState(false,false,null)
        val reason=when {
            name==own || home -> "Current launcher"
            name==keyboard -> "Current input"
            name==vpn -> "Configured VPN"
            name=="moe.shizuku.privileged.api" -> "Shizuku connection"
            name=="com.termux" || name.startsWith("com.termux.") -> "Termux infrastructure"
            name.startsWith("org.tvbridge.") -> "TV Bridge connection"
            !ordinary -> "System / read-only"
            else -> null
        }
        return PlaybackState(true,reason==null,reason)
    }
}
