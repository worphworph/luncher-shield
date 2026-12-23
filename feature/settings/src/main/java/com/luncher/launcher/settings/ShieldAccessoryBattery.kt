package com.luncher.launcher.settings

/** Live NVIDIA monitor only; never interpret historic CircleLog entries as current battery. */
internal object ShieldAccessoryBattery {
    fun parse(output:String?):Int? {
        if(output.isNullOrEmpty()) return null
        val live=output.substringBefore("CircleLog")
        val monitor=Regex("""Monitor\s*\{[^\r\n]*?mAccessory=Accessory\s*\{([^\r\n\}]+)\}[^\r\n]*?mIsRemote=true\b""")
        val remote=monitor.findAll(live).mapNotNull { match ->
            val fields=match.groupValues[1]
            fun field(name:String)=Regex("""(?:^|[\s,])"""+name+"""=([^\s,]+)""").find(fields)?.groupValues?.get(1)
            if(field("category")!="REMOTE" || field("connection")!="CONNECTED") return@mapNotNull null
            val state=field("batteryState") ?: return@mapNotNull null
            if(!state.endsWith("%")) return@mapNotNull null
            state.removeSuffix("%").toIntOrNull()?.takeIf { it in 0..100 }
        }.distinct().toList()
        return remote.singleOrNull()
    }
}
