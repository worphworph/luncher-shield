package com.luncher.launcher.settings.smarthome

import org.json.JSONArray
import org.json.JSONObject

internal enum class TvMenuType { SLIDER, CHOICE }
internal data class TvMenuChoice(val id:Int,val stableId:String,val title:String)
internal data class TvMenuControl(
    val context:String,val nodeId:Int,val title:String,val type:TvMenuType,
    val min:Int=0,val max:Int=0,val step:Int=1,val value:Int=0,
    val selectedId:Int=0,val choices:List<TvMenuChoice> = emptyList(),val active:Boolean=false
)

/** Philips menu lookups use the TV's context strings, never fixed per-model node IDs.
 * Only the verified Ambilight contexts are admitted and only current Controllable/Available
 * values are surfaced. Empty or inaccessible settings are not offered. */
internal class PhilipsAmbilightMenu(private val transport:LanTransport=DirectLanTransport()) {
    private val labels=mapOf(
        "ambilight_brightness" to "Brightness",
        "ambilight_saturation" to "Saturation",
        "ambilight_follow_video" to "Follow video",
        "ambilight_follow_audio" to "Follow audio",
        "ambilight_follow_color" to "Follow color",
    )
    private fun endpoint(c:SmartHomeConfig)=requireNotNull(c.tvEndpoint())
    private fun structure(c:SmartHomeConfig)=json(transport.request(endpoint(c),"GET","/6/menuitems/settings/structure"))
    private fun current(c:SmartHomeConfig,ids:List<Int>):Map<Int,JSONObject> {
        if(ids.isEmpty()) return emptyMap()
        val body=obj("nodes" to JSONArray(ids.distinct().map { obj("nodeid" to it) }))
        val values=json(transport.request(endpoint(c),"POST","/6/menuitems/settings/current",body)).optJSONArray("values") ?: return emptyMap()
        return (0 until values.length()).mapNotNull { i ->
            val v=values.optJSONObject(i)?.optJSONObject("value") ?: return@mapNotNull null
            val id=v.optInt("Nodeid",-1)
            if(id<0 || !v.optBoolean("Controllable") || !v.optBoolean("Available")) null else id to v
        }.toMap()
    }
    private fun allNodes(value:Any?,depth:Int=0):List<JSONObject> {
        if(depth>24) return emptyList()
        return when(value) {
            is JSONObject -> listOf(value)+value.keysList().flatMap { allNodes(value.opt(it),depth+1) }
            is JSONArray -> (0 until value.length()).flatMap { allNodes(value.opt(it),depth+1) }
            else -> emptyList()
        }
    }
    private fun choiceTitle(key:String,fallback:Int):String {
        val known=mapOf(
            "MLM_PHM_KEY_MAIN_AMBILIGHT_STANDARD" to "Standard","MLM_PHM_KEY_MAIN_AMBILIGHT_NATURAL" to "Natural",
            "MLM_PHM_KEY_MAIN_AMBILIGHT_VIVID" to "Vivid","MLM_PHM_KEY_MAIN_AMBILIGHT_GAME" to "Game",
            "MLM_PHM_KEY_MAIN_AMBILIGHT_COMFORT" to "Comfort","MLM_PHM_KEY_MAIN_AMBILIGHT_RELAX" to "Relax",
            "MLM_PHM_KEY_MAIN_WARM_WHITE" to "Warm white","MLM_PHM_KEY_MAIN_COOL_WHITE" to "Cool white",
        )
        known[key]?.let { return it }
        if(key.startsWith("MLM_PHM_KEY_MAIN_FOLLOW_AUDIO_STYLE_")) return "Audio style "+key.substringAfterLast('_')
        if(key.startsWith("MLM_PHM_KEY_MAIN_LOUNGE_LIGHT_MODE_")) return "Color style "+key.substringAfterLast('_')
        return if(key.startsWith("MLM_") || key.isBlank()) "Style $fallback" else key.take(80)
    }
    fun controls(c:SmartHomeConfig):List<TvMenuControl> {
        val nodes=allNodes(structure(c)).filter { it.optString("context") in labels || it.optString("context")=="ambilight_style" }
            .filter { it.optInt("node_id",-1)>0 }.distinctBy { it.optString("context") }
        val values=current(c,nodes.map { it.getInt("node_id") })
        val active=nodes.firstOrNull { it.optString("context")=="ambilight_style" }?.let { values[it.getInt("node_id")]?.optJSONObject("data")?.optInt("activenode_id",-1) }
        return nodes.mapNotNull nodeMap@ { node ->
            val context=node.optString("context")
            val title=labels[context] ?: return@nodeMap null
            val id=node.getInt("node_id")
            val data=values[id]?.optJSONObject("data") ?: return@nodeMap null
            val original=node.optJSONObject("data") ?: JSONObject()
            when {
                context=="ambilight_brightness" || context=="ambilight_saturation" -> {
                    val slider=original.optJSONObject("slider_data") ?: return@nodeMap null
                    if(!slider.has("min") || !slider.has("max") || !data.has("value")) return@nodeMap null
                    val min=slider.optInt("min",Int.MIN_VALUE);val max=slider.optInt("max",Int.MAX_VALUE)
                    val step=slider.optInt("step_size",1);val value=data.optInt("value",Int.MIN_VALUE)
                    if(min !in -1000..1000 || max !in min..1000 || step !in 1..1000 || value !in min..max) return@nodeMap null
                    TvMenuControl(context,id,title,TvMenuType.SLIDER,min,max,step,value)
                }
                else -> {
                    val enums=data.optJSONArray("enum_values") ?: return@nodeMap null
                    val declared=original.optJSONArray("enums") ?: JSONArray()
                    val declaredNames=(0 until declared.length()).mapNotNull declaredMap@ { i ->
                        val e=declared.optJSONObject(i) ?: return@declaredMap null
                        e.optInt("enum_id",-1) to e.optString("string_id")
                    }.toMap()
                    val choices=(0 until enums.length()).mapNotNull enumMap@ { i ->
                        val e=enums.optJSONObject(i) ?: return@enumMap null
                        val enumId=e.optInt("enum_id",-1)
                        if(enumId<0 || !e.optBoolean("controllable") || !e.optBoolean("available")) return@enumMap null
                        val stable=e.optString("string_id",declaredNames[enumId].orEmpty())
                        if(stable.isBlank()) return@enumMap null
                        TvMenuChoice(enumId,stable,choiceTitle(stable,i+1))
                    }
                    if(choices.isEmpty() || !data.has("selected_item")) return@nodeMap null
                    TvMenuControl(context,id,title,TvMenuType.CHOICE,selectedId=data.optInt("selected_item"),choices=choices,active=active==id)
                }
            }
        }
    }
    fun apply(c:SmartHomeConfig,action:HomeAction):String {
        require(action.target in labels) {"Unsupported TV menu context"}
        val control=controls(c).singleOrNull { it.context==action.target } ?: throw IllegalStateException("TV menu item unavailable")
        val data=when(control.type) {
            TvMenuType.SLIDER -> { require(action.value in control.min..control.max && (action.value-control.min)%control.step==0);obj("value" to action.value) }
            TvMenuType.CHOICE -> { val choice=control.choices.singleOrNull { it.stableId==action.detail } ?: error("TV style unavailable");obj("selected_item" to choice.id) }
        }
        val payload=obj("values" to JSONArray(listOf(obj("value" to obj("Nodeid" to control.nodeId,"data" to data)))))
        transport.request(endpoint(c),"POST","/6/menuitems/settings/update",payload)
        val after=current(c,listOf(control.nodeId))[control.nodeId]?.optJSONObject("data")
        val verified=after!=null && data.keysList().all { after.opt(it)?.toString()==data.opt(it)?.toString() }
        return if(verified) "Verified · TV menu value" else "Accepted · readback not matched"
    }
}
