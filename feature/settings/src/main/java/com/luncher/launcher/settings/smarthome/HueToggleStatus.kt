package com.luncher.launcher.settings.smarthome

internal enum class HueToggleState(val glyph:String,val color:Int,val description:String) {
    ON("toggle_on",0xffa9d7ce.toInt(),"Lights on"),
    OFF("toggle_off",0xff9e9e9e.toInt(),"Lights off"),
    UNKNOWN("lightbulb",0xff9aa7b4.toInt(),"Light status unknown");
    fun colorFor(profile:HomeProfile):Int = if(this==ON) profile.iconColor ?: color else color
    companion object {
        fun fromOn(value:Boolean?)=when(value) { true->ON;false->OFF;null->UNKNOWN }
        fun fromLights(lights:List<FadeLight>):HueToggleState=when {
            lights.any { it.reachable && it.on } -> ON
            lights.isNotEmpty() && lights.all { it.reachable && !it.on } -> OFF
            else -> UNKNOWN
        }
    }
}
internal fun HomeProfile.singleHueToggleTarget():String? =
    actions.singleOrNull()?.takeIf { it.kind==ActionKind.HUE_TOGGLE }?.target

internal data class HueToggleSnapshot(
    val bridge:String,val revision:Long,val states:Map<String,HueToggleState>,
    val memberships:Map<String,Set<String>>
)
internal data class HueFadeObservation(
    val bridge:String,val revision:Long,val target:String,val lights:List<FadeLight>?
)

/** Main-thread-only state for a panel. Stale network snapshots/finish events never
 * replace a newer verified state; a partial overlapping group needs one fresh read. */
internal class HueToggleStatus {
    private var bridge=""
    private var revision=-1L
    private var targets:Set<String> = emptySet()
    private var states=emptyMap<String,HueToggleState>()
    private var memberships=emptyMap<String,Set<String>>()
    fun reset(bridge:String,targets:Set<String>) {
        this.bridge=bridge;this.targets=targets;revision=-1L;states=emptyMap();memberships=emptyMap()
    }
    fun state(target:String)=states[target] ?: HueToggleState.UNKNOWN
    fun apply(snapshot:HueToggleSnapshot):Boolean {
        if(snapshot.bridge!=bridge || snapshot.revision<revision) return false
        revision=snapshot.revision
        states=targets.associateWith { snapshot.states[it] ?: HueToggleState.UNKNOWN }
        memberships=snapshot.memberships.filterKeys { it in targets }
        return true
    }
    /** null = stale/nonmatching observation; true = some overlapping status uncertain. */
    fun completed(event:HueFadeObservation):Boolean? {
        if(event.bridge!=bridge || event.revision<revision) return null
        revision=event.revision
        val next=states.toMutableMap()
        val actual=event.lights?.associateBy { it.id }
        val knownMembers=memberships.toMutableMap()
        if(actual!=null && event.target.startsWith("groups/") && event.target in targets)
            knownMembers[event.target]=actual.keys
        val eventMembers=actual?.keys ?: when {
            event.target.startsWith("lights/")->setOf(event.target.substringAfter('/'))
            else->knownMembers[event.target].orEmpty()
        }
        var refresh=false
        targets.forEach { target ->
            val members=if(target.startsWith("lights/")) setOf(target.substringAfter('/')) else knownMembers[target].orEmpty()
            when {
                target==event.target -> next[target]=actual?.values?.toList()?.let { HueToggleState.fromLights(it) } ?: HueToggleState.UNKNOWN
                members.isNotEmpty() && members.any { it in eventMembers } -> {
                    if(actual!=null && members.all { it in actual })
                        next[target]=HueToggleState.fromLights(members.map { actual.getValue(it) })
                    else { next[target]=HueToggleState.UNKNOWN;refresh=true }
                }
                target.startsWith("groups/") && members.isEmpty() && eventMembers.isNotEmpty() -> refresh=true
            }
        }
        states=next;memberships=knownMembers
        return refresh
    }
}
