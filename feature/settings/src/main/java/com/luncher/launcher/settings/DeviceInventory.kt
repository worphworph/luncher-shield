package com.luncher.launcher.settings

/** Current-user inventory from fixed pm commands. Unknown metadata remains unknown. */
internal object DeviceInventory {
    data class Package(val name:String,val uid:Int?,val system:Boolean?,val enabled:Boolean?,val volume:String?)
    private val namePattern by lazy { Regex("""[A-Za-z][A-Za-z0-9_]*(?:\.[A-Za-z0-9_]+)*""") }
    fun names(output:String?):Set<String>?=output?.lineSequence()?.mapNotNull {
        it.trim().takeIf { line -> line.startsWith("package:") }?.substringAfter("package:")?.trim()?.takeIf { name -> namePattern.matches(name) }
    }?.toSet()

    fun volumeForApk(path:String?):String?=when {
        path?.startsWith("/mnt/expand/")==true -> path.substringAfter("/mnt/expand/").substringBefore('/').takeIf { it.isNotEmpty() }
        path!=null && listOf("/data/","/system/","/system_ext/","/vendor/","/product/","/odm/","/apex/").any { prefix -> path.startsWith(prefix) } -> "internal"
        else -> null
    }

    fun parse(all:String,systemOutput:String?,disabledOutput:String?):List<Package> {
        val system=names(systemOutput)
        val disabled=names(disabledOutput)
        return all.lineSequence().mapNotNull { line ->
            val stripped=line.trim().takeIf { it.startsWith("package:") }?.substringAfter("package:") ?: return@mapNotNull null
            val packagePart=stripped.substringBefore(" uid:").trim()
            val name=packagePart.substringAfterLast('=')
            if(!namePattern.matches(name)) return@mapNotNull null
            val path=if('=' in packagePart) packagePart.substringBeforeLast('=') else null
            val uid=stripped.substringAfter(" uid:","").trim().toIntOrNull()?.takeIf { it>=0 }
            val volume=volumeForApk(path)
            Package(name,uid,system?.contains(name),disabled?.contains(name)?.not(),volume)
        }.distinctBy { it.name }.toList()
    }
}
