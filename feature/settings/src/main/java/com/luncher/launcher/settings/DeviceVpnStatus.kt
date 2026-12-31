package com.luncher.launcher.settings

/** Only live Android 11 NetworkAgentInfo records, never historical logs or NetworkRequests. */
internal object DeviceVpnStatus {
    enum class State { ACTIVE, SPLIT, INACTIVE }
    data class Observation(val state:State,val ranges:List<IntRange>?=null,val owners:Set<Int> = emptySet())
    data class Installed(val packageName:String,val uid:Int?,val ordinary:Boolean?)
    /** Only a positive live observation of INACTIVE makes the configured VPN eligible.
     * A missing/ambiguous observation, active or split VPN remains protected. */
    fun safeToStopConfiguredVpn(observation:Observation?):Boolean = observation?.state==State.INACTIVE

    fun protectedConfiguredVpn(packageName:String?,observation:Observation?):String? =
        packageName?.takeUnless { safeToStopConfiguredVpn(observation) }

    fun parse(output:String):State?=inspect(output)?.state
    fun inspect(output:String):Observation? {
        val lines=output.lineSequence().toList()
        val start=lines.indexOfFirst { it.trim()=="Current Networks:" }
        if(start<0) return null
        val current=lines.drop(start+1).takeWhile {
            val text=it.trim()
            !(text.startsWith("Network Requests:") || text.startsWith("NetworkRequests:") || text.startsWith("Network Request Info:") || text.startsWith("Network request logs:") || text.startsWith("NetworkFactory:") || text.startsWith("Network Factories:"))
        }
        val agents=current.map { it.trim() }.filter { it.startsWith("NetworkAgentInfo{") }
        if(agents.isEmpty()) return null
        val connected=agents.filter { it.contains("state: CONNECTED/CONNECTED") && it.contains("Transports:") }
        if(connected.isEmpty()) return null
        val vpn=connected.filter { line ->
            val transports=line.substringAfter("Transports:").trimStart().substringBefore(' ')
            transports.split('|').contains("VPN")
        }
        if(vpn.isEmpty()) {
            // A live VPN agent that is transitioning is not confirmed disconnected.
            // In that case fail closed rather than allow a cached stop during connect.
            val transitioning=agents.any { line ->
                line.contains("Transports:") &&
                    line.substringAfter("Transports:").trimStart().substringBefore(' ').split('|').contains("VPN")
            }
            return if(transitioning) null else Observation(State.INACTIVE)
        }
        val owner=Regex("""(?:^|\s)OwnerUid:\s*(\d+)\b""")
        val owners=vpn.mapNotNull { owner.find(it)?.groupValues?.get(1)?.toIntOrNull() }.toSet()
        val scopes=vpn.map(::parseRanges)
        val ranges=if(scopes.all { it!=null }) scopes.filterNotNull().flatten() else null
        val split=ranges?.takeIf { it.isNotEmpty() }?.all { it.first==it.last && it.first !in owners }==true
        return Observation(if(split) State.SPLIT else State.ACTIVE,ranges,owners)
    }

    /** Android 11 NetworkCapabilities prints single Uid or ArraySet<UidRange> in angle brackets. */
    fun parseRanges(line:String):List<IntRange>? {
        val single=Regex("""(?:^|\s)Uid:\s*(\d+)\b""").find(line)?.groupValues?.get(1)?.toIntOrNull()
        if(single!=null) return listOf(single..single)
        val raw=Regex("""(?:^|\s)Uids:\s*<([^>]+)>""").find(line)?.groupValues?.get(1)?.trim() ?: return null
        if(raw.length<2 || !(raw.first()=='{' && raw.last()=='}' || raw.first()=='[' && raw.last()==']')) return null
        val inner=raw.substring(1,raw.length-1).trim()
        if(inner.isEmpty()) return emptyList()
        val range=Regex("""^(\d+)(?:\s*-\s*(\d+))?$""")
        return inner.split(',').map { part ->
            val match=range.matchEntire(part.trim()) ?: return null
            val start=match.groupValues[1].toIntOrNull() ?: return null
            val end=match.groupValues[2].takeIf { it.isNotEmpty() }?.toIntOrNull() ?: start
            if(end<start) return null
            start..end
        }
    }

    /** Scope counts installed packages, not packets. Shared UIDs count each package once.
     * VPN owner is excluded because its protected transport sockets are not scoped app traffic. */
    fun count(observation:Observation?,installed:List<Installed>,complete:Boolean):Int? {
        val ranges=observation?.ranges ?: return null
        if(!complete || installed.any { it.uid==null }) return null
        return installed.distinctBy { it.packageName }.count { app ->
            app.uid?.let { uid -> uid !in observation.owners && ranges.any { uid in it } }==true
        }
    }

    fun label(observation:Observation?,localVpn:String,installed:List<Installed> = emptyList(),complete:Boolean=false):String {
        val observed=observation ?: return if(localVpn=="Connected") "active" else "not visible"
        val state=observed.state
        if(state==State.INACTIVE) return if(localVpn=="Connected") "active" else "not active"
        val count=count(observation,installed,complete)
        val scope=observed.ranges
        val visible=if(count==null && scope!=null) installed.distinctBy { it.packageName }.count { app ->
            app.uid?.let { uid -> uid !in observed.owners && scope.any { uid in it } }==true
        }.takeIf { it>0 } else null
        val ordinary=installed.filter { it.ordinary==true && it.uid?.let { uid -> uid !in observed.owners }==true }
        val partial=complete && scope!=null && ordinary.any { app -> app.uid?.let { uid -> scope.none { uid in it } }==true }
        val split=state==State.SPLIT || partial
        return when {
            count!=null && split -> "Split ($count)"
            count!=null -> "active · "+count+(if(count==1) " app" else " apps")
            visible!=null && split -> "Split (≥$visible)"
            visible!=null -> "active · ≥$visible apps"
            split -> "active · Split"
            else -> "active"
        }
    }
    fun label(state:State?,localVpn:String):String=label(state?.let { Observation(it) },localVpn)
}
