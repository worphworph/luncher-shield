package com.luncher.launcher.settings

/** Live NVIDIA monitor only; never interpret historic CircleLog entries as current battery. */
internal object ShieldAccessoryBattery {
    /** Read at most 32 KiB, stopping at the historical log marker even across read boundaries. */
    fun readLive(reader:java.io.Reader):Int? {
        val output=StringBuilder()
        val buffer=CharArray(1024)
        while(output.length<32*1024 && !Thread.currentThread().isInterrupted) {
            val count=reader.read(buffer,0,minOf(buffer.size,32*1024-output.length))
            if(count<0) return parse(output.toString())
            if(count==0) continue
            val from=(output.length-"CircleLog".length).coerceAtLeast(0)
            output.append(buffer,0,count)
            val marker=output.indexOf("CircleLog",from)
            if(marker>=0) return parse(output.substring(0,marker))
        }
        // Without a marker or EOF, do not trust a potentially incomplete live inventory.
        return null
    }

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
