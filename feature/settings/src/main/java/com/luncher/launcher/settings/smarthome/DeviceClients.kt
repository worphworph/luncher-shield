package com.luncher.launcher.settings.smarthome

import org.json.JSONArray
import org.json.JSONObject

internal data class HueTarget(val id:String,val name:String,val kind:String,val on:Boolean,val brightness:Int?,val scenes:List<HueScene>,
    val memberIds:List<String> = emptyList())
internal data class HueScene(val id:String,val name:String)
internal data class HueInventory(val targets:List<HueTarget>) {
    val rooms get()=targets.filter { it.kind=="Room" }.distinctBy { it.id }
    val zonesAndGroups get()=targets.filter { it.kind in listOf("Zone","LightGroup","Entertainment") }.distinctBy { it.id }
    fun members(group:HueTarget):List<HueTarget> =
        targets.filter { it.kind=="Light" && it.id in group.memberIds }.distinctBy { it.id }
    val otherLights get():List<HueTarget> {
        val grouped=(rooms+zonesAndGroups).flatMap { it.memberIds }.toSet()
        return targets.filter { it.kind=="Light" && it.id !in grouped }.distinctBy { it.id }
    }
}
internal class HueClient(private val transport:LanTransport=DirectLanTransport(),
    private val fadeCoordinator:HueFadeCoordinator=HueFadeCoordinator.transient) {
    fun identify(ip:String,pin:String):JSONObject = json(transport.request(LocalEndpoint(ip,443,pin),"GET","/api/config"))
    /** POST occurs only after the user has selected a pinned bridge and pressed its physical link button. */
    fun pair(ip:String,pin:String):String {
        val r=JSONArray(transport.request(LocalEndpoint(ip,443,pin),"POST","/api",obj("devicetype" to "luncher#shield")))
        val status=r.getJSONObject(0)
        val error=status.optJSONObject("error")
        if(error!=null) throw IllegalStateException(if(error.optInt("type")==101) "Press the Hue bridge link button, then try again." else "Hue pairing refused.")
        return status.getJSONObject("success").getString("username").also { require(it.matches(Regex("[A-Za-z0-9_-]{8,80}"))) }
    }
    private fun base(config:SmartHomeConfig):String { require(config.hueEndpoint()!=null) {"Connect Hue first."}; return "/api/"+config.hueToken }
    private fun get(config:SmartHomeConfig,path:String)=json(transport.request(checkNotNull(config.hueEndpoint()),"GET",base(config)+path))
    private fun validId(s:String)=s.matches(Regex("[A-Za-z0-9_-]{1,80}"))
    fun inventory(config:SmartHomeConfig):HueInventory {
        val groupResult=runCatching { get(config,"/groups") }
        val lightResult=runCatching { get(config,"/lights") }
        if(groupResult.isFailure && lightResult.isFailure) throw IllegalStateException("Hue devices unavailable.")
        val groups=groupResult.getOrDefault(JSONObject())
        val lights=lightResult.getOrDefault(JSONObject())
        val scenes=runCatching { get(config,"/scenes") }.getOrDefault(JSONObject())
        val targets=mutableListOf<HueTarget>()
        for(id in groups.keysList()) {
            if(!validId(id)) continue
            val item=groups.optJSONObject(id) ?: continue
            val type=item.optString("type")
            if(type !in listOf("Room","Zone","LightGroup","Entertainment")) continue
            val action=item.optJSONObject("action") ?: JSONObject()
            val available=scenes.keysList().mapNotNull { sceneId ->
                val sc=scenes.optJSONObject(sceneId)
                if(validId(sceneId) && sc?.optString("group")==id) HueScene(sceneId,sc.optString("name",sceneId)) else null
            }
            val memberIds=item.optJSONArray("lights")?.let { list ->
                (0 until list.length()).map { list.optString(it) }.filter(::validId).map { "lights/$it" }.distinct()
            } ?: emptyList()
            targets.add(HueTarget("groups/$id",item.optString("name",id),type,item.optJSONObject("state")?.optBoolean("any_on") ?: action.optBoolean("on"),
                action.optInt("bri",-1).takeIf { it in 1..254 },available,memberIds))
        }
        for(id in lights.keysList()) {
            if(!validId(id)) continue
            val item=lights.optJSONObject(id) ?: continue
            val st=item.optJSONObject("state") ?: JSONObject()
            targets.add(HueTarget("lights/$id",item.optString("name",id),"Light",st.optBoolean("on"),
                st.optInt("bri",-1).takeIf { it in 1..254 },emptyList()))
        }
        return HueInventory(targets.sortedWith(compareBy<HueTarget>{ it.kind=="Light" }.thenBy { it.name.lowercase() }))
    }
    /** At most one group and one light read, targeted to a single resource when possible. */
    fun toggleStatus(config:SmartHomeConfig,targets:Set<String>):HueToggleSnapshot {
        val selected=targets.filter { target ->
            val pair=target.split('/')
            pair.size==2 && pair[0] in listOf("groups","lights") && validId(pair[1])
        }.toSet()
        val (version,read)=fadeCoordinator.readToggleStatus {
            val memberships=mutableMapOf<String,Set<String>>()
            val allLights by lazy { runCatching { get(config,"/lights") }.getOrNull() }
            val states=mutableMapOf<String,HueToggleState>()
            for(kind in listOf("groups","lights")) {
                val relevant=selected.filter { it.startsWith("$kind/") }
                if(relevant.isEmpty()) continue
                val useBatch=relevant.size>1 || kind=="lights" && selected.any { it.startsWith("groups/") }
                val batch=if(useBatch) { if(kind=="lights") allLights else runCatching { get(config,"/$kind") }.getOrNull() } else null
                for(target in relevant) {
                    val id=target.substringAfter('/')
                    val item=if(useBatch) batch?.optJSONObject(id) else runCatching { get(config,"/$target") }.getOrNull()
                    val state=item?.optJSONObject("state")
                    if(kind=="groups") {
                        val ids=item?.optJSONArray("lights")
                        val members=ids?.let { list -> (0 until list.length()).mapNotNull { i -> list.optString(i).takeIf(::validId) }.toSet() }.orEmpty()
                        memberships[target]=members
                        val lights=members.map { member ->
                            val st=allLights?.optJSONObject(member)?.optJSONObject("state")
                            FadeLight(member,st?.optBoolean("on")==true,st?.optInt("bri",-1) ?: -1,
                                st?.opt("reachable")==true && st.opt("on") is Boolean)
                        }
                        states[target]=HueToggleState.fromLights(lights)
                    } else {
                        val on=if(state?.opt("reachable")==true) state.opt("on") as? Boolean else null
                        states[target]=HueToggleState.fromOn(on)
                    }
                }
            }
            states.toMap() to memberships.toMap()
        }
        return HueToggleSnapshot(config.huePin,version,read.first,read.second)
    }
    private fun fadeIo(config:SmartHomeConfig)=object:HueFadeIo {
        override val bridge=config.huePin
        private fun light(id:String,item:JSONObject):FadeLight {
            val state=item.getJSONObject("state")
            return FadeLight(id,state.getBoolean("on"),state.optInt("bri",-1),state.optBoolean("reachable",false))
        }
        override fun lights(target:String):List<FadeLight> {
            if(target.startsWith("lights/")) {
                val id=target.substringAfter('/')
                return listOf(light(id,get(config,"/lights/$id")))
            }
            val group=get(config,"/$target")
            val ids=group.getJSONArray("lights")
            val all=get(config,"/lights")
            require(ids.length() in 1..100) {"Hue room membership unavailable."}
            return (0 until ids.length()).map { i ->
                val id=ids.getString(i)
                require(validId(id)) {"Invalid Hue light."}
                light(id,all.getJSONObject(id))
            }.distinctBy { it.id }
        }
        override fun write(id:String,on:Boolean?,brightness:Int?,transition:Int) {
            require(validId(id))
            val body=JSONObject()
            if(on!=null) body.put("on",on)
            if(brightness!=null) body.put("bri",brightness)
            body.put("transitiontime",transition)
            put(config,"/lights/$id/state",body)
        }
    }
    private fun put(config:SmartHomeConfig,path:String,body:JSONObject) {
        val result=JSONArray(transport.request(checkNotNull(config.hueEndpoint()),"PUT",base(config)+path,body))
        require(result.length()>0) { "No Hue acknowledgement" }
        for(i in 0 until result.length()) if(result.getJSONObject(i).has("error")) throw IllegalStateException("Hue rejected part of the command.")
    }
    fun apply(config:SmartHomeConfig,a:HomeAction):String {
        val pair=a.target.split('/')
        require(pair.size==2 && pair[0] in listOf("groups","lights") && validId(pair[1])) {"Choose a Hue light or group."}
        val io=fadeIo(config)
        val fade=a.fade.coerceIn(0,300)
        if(a.kind==ActionKind.HUE_TOGGLE && fade>0) return fadeCoordinator.toggle(io,a.target,fade)
        return fadeCoordinator.ordinary(io,a.target,a.kind,fade) { applyOrdinary(config,a,pair) }
    }
    private fun applyOrdinary(config:SmartHomeConfig,a:HomeAction,pair:List<String>):String {
        val group=pair[0]=="groups"; val path="/"+a.target
        val body=JSONObject()
        val expectedOn=when(a.kind) {
            ActionKind.HUE_ON -> true
            ActionKind.HUE_OFF -> false
            ActionKind.HUE_TOGGLE -> {
                val before=get(config,path)
                !(if(group) before.getJSONObject("state").getBoolean("any_on") else before.getJSONObject("state").getBoolean("on"))
            }
            else -> null
        }
        if(expectedOn!=null) body.put("on",expectedOn)
        if(a.kind==ActionKind.HUE_BRIGHTNESS) {
            require(a.value in 1..254); body.put("bri",a.value)
        }
        if(a.kind==ActionKind.HUE_SCENE) {
            require(group && validId(a.detail)); body.put("scene",a.detail)
        }
        require(body.length()>0)
        // Transitions are supported by v1 light/group state commands; 1 unit = 100 ms.
        if(a.kind!=ActionKind.HUE_SCENE) body.put("transitiontime",a.fade.coerceIn(0,300))
        put(config,path+if(group) "/action" else "/state",body)
        if(a.kind==ActionKind.HUE_SCENE) return "Accepted · scene recall"
        // Avoid polling or delaying a profile for a long fade. When a fade is requested, report
        // acknowledgement rather than claiming that the eventual physical result was verified.
        if(a.fade>0) return "Accepted · transition requested"
        val after=get(config,path)
        val state=if(group) after.optJSONObject("state") ?: JSONObject() else after.optJSONObject("state") ?: JSONObject()
        val value=if(group) after.optJSONObject("action") ?: JSONObject() else state
        val verified=if(expectedOn!=null) state.optBoolean(if(group) "any_on" else "on",!expectedOn)==expectedOn
            else value.optInt("bri",-1)==a.value
        return if(verified) "Verified" else "Accepted · readback not yet matched"
    }
}
internal data class TvSnapshot(val screen:String?,val volume:Int?,val min:Int?,val max:Int?,val muted:Boolean?,
    val ambilightPower:String?,val ambilightMode:String?,val styles:List<String>,
    val menu:List<TvMenuControl> = emptyList(),val huePower:String?=null)
internal enum class WakeTvOutcome { BACK_SENT, SCREEN_ON_VERIFIED, SCREEN_ON_UNCONFIRMED }
internal class PhilipsClient(private val transport:LanTransport=DirectLanTransport()) {
    private fun endpoint(config:SmartHomeConfig)=requireNotNull(config.tvEndpoint()) { "Connect the television first." }
    private fun get(config:SmartHomeConfig,path:String)=json(transport.request(endpoint(config),"GET","/6/$path"))
    private fun post(config:SmartHomeConfig,path:String,body:JSONObject)=transport.request(endpoint(config),"POST","/6/$path",body)
    /** Actual Philips Back first; screen-on is a separate, explicit user option. */
    fun wakeTv(config:SmartHomeConfig):WakeTvOutcome {
        post(config,"input/key",obj("key" to "Back"))
        if(!config.wakeTv.screenOn) return WakeTvOutcome.BACK_SENT
        val result=runCatching { apply(config,HomeAction(ActionKind.TV_SCREEN_ON)) }.getOrNull()
        return if(result=="Verified") WakeTvOutcome.SCREEN_ON_VERIFIED else WakeTvOutcome.SCREEN_ON_UNCONFIRMED
    }
    fun snapshot(config:SmartHomeConfig):TvSnapshot {
        val screen=runCatching { get(config,"screenstate").optString("screenstate").takeIf { it=="On" || it=="Off" } }.getOrNull()
        val audio=runCatching { get(config,"audio/volume") }.getOrNull()
        val power=runCatching { get(config,"ambilight/power").optString("power").takeIf { it.isNotBlank() } }.getOrNull()
        val mode=runCatching { get(config,"ambilight/mode").optString("current").takeIf { it.isNotBlank() } }.getOrNull()
        val styles=runCatching { get(config,"ambilight/supportedstyles").optJSONArray("supportedStyles")?.let { a ->
            (0 until a.length()).mapNotNull { a.optJSONObject(it)?.optString("styleName")?.takeIf { n -> n.matches(Regex("[A-Z_]{2,40}")) } }
        } ?: emptyList() }.getOrDefault(emptyList())
        val menu=runCatching { PhilipsAmbilightMenu(transport).controls(config) }.getOrDefault(emptyList())
        val huePower=runCatching { get(config,"HueLamp/power").optString("power").takeIf { it=="On" || it=="Off" } }.getOrNull()
        return TvSnapshot(screen,audio?.optInt("current",-1)?.takeIf { it>=0 },audio?.optInt("min",-1)?.takeIf { it>=0 },
            audio?.optInt("max",-1)?.takeIf { it>=0 },audio?.takeIf { it.has("muted") }?.optBoolean("muted"),power,mode,styles,menu,huePower)
    }
    fun apply(config:SmartHomeConfig,a:HomeAction):String {
        if(a.kind==ActionKind.TV_AMBILIGHT_MENU) return PhilipsAmbilightMenu(transport).apply(config,a)
        val pair=when(a.kind) {
            ActionKind.TV_SCREEN_ON,ActionKind.TV_SCREEN_OFF -> "screenstate" to obj("screenstate" to if(a.kind==ActionKind.TV_SCREEN_ON) "On" else "Off")
            ActionKind.TV_VOLUME -> {
                val st=get(config,"audio/volume"); require(st.has("min") && st.has("max") && a.value in st.getInt("min")..st.getInt("max"))
                "audio/volume" to obj("current" to a.value)
            }
            ActionKind.TV_MUTE,ActionKind.TV_UNMUTE -> "audio/volume" to obj("muted" to (a.kind==ActionKind.TV_MUTE))
            ActionKind.TV_AMBILIGHT_ON,ActionKind.TV_AMBILIGHT_OFF -> "ambilight/power" to obj("power" to if(a.kind==ActionKind.TV_AMBILIGHT_ON) "On" else "Off")
            ActionKind.TV_AMBILIGHT_HUE_ON,ActionKind.TV_AMBILIGHT_HUE_OFF -> "HueLamp/power" to obj("power" to if(a.kind==ActionKind.TV_AMBILIGHT_HUE_ON) "On" else "Off")
            ActionKind.TV_AMBILIGHT_STYLE -> {
                val styles=get(config,"ambilight/supportedstyles").getJSONArray("supportedStyles")
                require((0 until styles.length()).any { styles.optJSONObject(it)?.optString("styleName")==a.detail })
                "ambilight/currentconfiguration" to obj("styleName" to a.detail,"isExpert" to false)
            }
            else -> throw IllegalArgumentException("This TV capability is not verified.")
        }
        post(config,pair.first,pair.second)
        val actual=get(config,pair.first)
        val verified=pair.second.keysList().all { actual.opt(it)?.toString()==pair.second.opt(it)?.toString() }
        return if(verified) "Verified" else "Accepted · readback not matched"
    }
}
internal data class ActionResult(val action:HomeAction,val message:String,val success:Boolean)
internal class ProfileRunner(private val hue:HueClient=HueClient(),private val tv:PhilipsClient=PhilipsClient(),private val soundbar:SoundbarClient=SoundbarClient()) {
    fun run(config:SmartHomeConfig,actions:List<HomeAction>):List<ActionResult> {
        // TV screen off must be last; never turn it off if a preceding command failed.
        val ordered=actions.filter { it.kind!=ActionKind.TV_SCREEN_OFF }+actions.filter { it.kind==ActionKind.TV_SCREEN_OFF }.takeLast(1)
        val out=mutableListOf<ActionResult>()
        var lastHueGroup=0L
        for(a in ordered.take(20)) {
            if(Thread.currentThread().isInterrupted) break
            if(a.kind.area==DeviceArea.LIGHTING && a.target.startsWith("groups/")) {
                val wait=1000L-(android.os.SystemClock.elapsedRealtime()-lastHueGroup)
                if(lastHueGroup>0 && wait>0) Thread.sleep(wait)
                lastHueGroup=android.os.SystemClock.elapsedRealtime()
            }
            if(a.kind==ActionKind.TV_SCREEN_OFF && out.any { !it.success }) {
                out.add(ActionResult(a,"Skipped after earlier failure",false)); continue
            }
            val result=runCatching {
                when(a.kind.area) {
                    DeviceArea.LIGHTING -> hue.apply(config,a)
                    DeviceArea.TV -> tv.apply(config,a)
                    DeviceArea.SOUNDBAR -> soundbar.apply(config,a)
                }
            }
            // Do not expose raw paths, credentials, or exception strings in UI/logs.
            val message=result.getOrNull() ?: "Local command failed; check connection or capability."
            out.add(ActionResult(a,message,result.isSuccess && !message.startsWith("Partial ·")))
        }
        return out
    }
}
