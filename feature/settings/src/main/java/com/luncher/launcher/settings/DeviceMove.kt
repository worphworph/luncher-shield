package com.luncher.launcher.settings

/** Exact installed private volumes only; portable/public partitions are never move targets. */
internal object DeviceMove {
    fun mountedPrivateVolumes(output:String):Set<String> = output.lineSequence().mapNotNull { line ->
        val parts=line.trim().split(Regex("""\s+"""))
        if(parts.size<3 || !(parts[0]=="private" || parts[0].startsWith("private:")) || parts[1]!="mounted") return@mapNotNull null
        if(parts[2]=="null") "internal" else canonicalUuid(parts[2])
    }.toSet()
    fun canonicalUuid(value:String):String? = runCatching { java.util.UUID.fromString(value).toString() }.getOrNull()?.takeIf { it.equals(value,true) }
    fun volumeFromPmPath(output:String?):String? = output?.lineSequence()?.firstOrNull { it.startsWith("package:") }?.substringAfter("package:")?.let(DeviceInventory::volumeForApk)
    fun allowedTarget(target:String,mounted:Set<String>,current:String?):Boolean = target!=current && (target=="internal" || canonicalUuid(target)!=null) && target in mounted
}
