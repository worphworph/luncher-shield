package com.luncher.launcher.settings

/** Fixed, testable gate and readback around the narrowly scoped Shizuku uninstall. */
internal object TileUninstallPolicy {
    fun eligible(name:String,own:String,input:String?,home:String?,vpn:String?=null):Boolean =
        !input.isNullOrBlank() && !home.isNullOrBlank() &&
            ProcessManagement.validPackage(name,own) &&
            name!="com.luncher.launcher" && name!="com.luncher.launcher.shield" &&
            name!="com.luncher.virtual.folder" &&
            ProcessManagement.playbackState(true,true,name,own,input,vpn,name==home).eligible

    fun execute(name:String,uid:Int,own:String,input:String?,home:String?,
                eligiblePackages:()->String?,uninstall:()->Boolean?,installedPackages:()->String?):TileUninstallAccess.Result {
        if(uid<10_000 || !eligible(name,own,input,home)) return TileUninstallAccess.Result.UNAVAILABLE
        // Exact package and UID; the list is restricted to enabled third-party apps for the current user.
        val listed=eligiblePackages() ?: return TileUninstallAccess.Result.UNAVAILABLE
        val match=Regex("""^package:([^\s]+)\s+uid:(\d+)$""")
        if(listed.lineSequence().mapNotNull { match.matchEntire(it.trim()) }.none {
            it.groupValues[1]==name && it.groupValues[2].toIntOrNull()==uid
        }) return TileUninstallAccess.Result.UNAVAILABLE
        val completed=uninstall()
        val after=installedPackages() ?: return TileUninstallAccess.Result.UNCONFIRMED
        val present=after.lineSequence().map { it.trim() }.filter { it.startsWith("package:") }.toSet()
        // Android always has other packages; an empty or unavailable inventory is not proof.
        if(present.isEmpty()) return TileUninstallAccess.Result.UNCONFIRMED
        if("package:"+name !in present) return TileUninstallAccess.Result.REMOVED
        return if(completed==false) TileUninstallAccess.Result.FAILED else TileUninstallAccess.Result.UNCONFIRMED
    }
}
