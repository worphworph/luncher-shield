package com.luncher.launcher.settings.smarthome

import android.os.SystemClock
import org.json.JSONObject

internal data class SoundbarModeResult(val message:String,val actual:String?)

internal data class SoundbarSnapshot(val power:Boolean?,val volume:Int?,val muted:Boolean?,val input:String?,val mode:String?,val codec:String?)

/** Samsung local IP Control JSON-RPC over pinned TLS, port 1516.
 * Protocol independently documented by c-kick/ha-smartthings-soundbar-extras (MIT).
 * Tokens live only in the process; no account login, cloud API, background polling, or replay of writes.
 */
internal class SoundbarClient(private val transport:LanTransport=DirectLanTransport(),
    private val modePause:(Long)->Unit={Thread.sleep(it)}) {
    private data class Session(var token:String?=null,var requested:Long=0,var deniedUntil:Long=0)
    private val sessions=mutableMapOf<LocalEndpoint,Session>()
    private fun endpoint(c:SmartHomeConfig)=requireNotNull(c.soundbarEndpoint()) { "Connect and trust the soundbar first." }
    private fun post(ep:LocalEndpoint,method:String,params:JSONObject?=null):JSONObject {
        val payload=obj("jsonrpc" to "2.0","method" to method,"id" to 1)
        if(params!=null) payload.put("params",params)
        return json(transport.request(ep,"POST","/",payload)).optJSONObject("result")
            ?: throw IllegalStateException("Soundbar rejected local request")
    }
    private fun token(ep:LocalEndpoint,s:Session):String {
        s.token?.let { return it }
        require(SystemClock.elapsedRealtime()>=s.deniedUntil) {"Soundbar local session unavailable."}
        val since=SystemClock.elapsedRealtime()-s.requested
        if(s.requested>0 && since<4000) Thread.sleep(4000-since)
        s.requested=SystemClock.elapsedRealtime()
        return (try { post(ep,"createAccessToken").optString("AccessToken") }
            catch(e:Exception) { s.deniedUntil=SystemClock.elapsedRealtime()+8000;throw e }).also {
            if(it.length !in 1..512 || it.any { c -> c.isISOControl() }) {
                s.deniedUntil=SystemClock.elapsedRealtime()+8000;throw IllegalStateException("No local access token")
            }
            s.token=it
        }
    }
    private fun call(config:SmartHomeConfig,method:String,params:JSONObject=JSONObject()):JSONObject {
        val ep=endpoint(config)
        // Shared session for the actual local transport; test transports receive isolated tokens.
        val cache=if(transport is DirectLanTransport) shared else sessions
        return synchronized(lock) {
            if(ep !in cache && cache.size>=4) cache.clear()
            val session=cache.getOrPut(ep){Session()}
            val p=JSONObject(params.toString()).put("AccessToken",token(ep,session))
            try { post(ep,method,p) } catch(e:Exception) {
                // Never replay an uncertain or denied command. A later explicit user request can
                // establish a new local session after the device's token spacing interval.
                session.token=null;session.deniedUntil=SystemClock.elapsedRealtime()+8000
                throw e
            }
        }
    }
    private fun text(result:JSONObject,key:String):String?=
        result.optString(key).takeIf { it.matches(Regex("[A-Za-z0-9_ .-]{1,64}")) }
    fun identify(c:SmartHomeConfig):String=text(call(c,"getIdentifier"),"identifier") ?: throw IllegalStateException("Unknown soundbar identity")
    /** Read only the current mode; used once on panel open and after a user action. */
    fun currentMode(c:SmartHomeConfig):String?=text(call(c,"soundModeControl"),"soundMode")
    fun snapshot(c:SmartHomeConfig):SoundbarSnapshot {
        val power=runCatching { when(text(call(c,"powerControl"),"power")) { "powerOn"->true; "powerOff"->false;else->null } }.getOrNull()
        val input=runCatching { text(call(c,"inputSelectControl"),"inputSource") }.getOrNull()
        val mode=runCatching { currentMode(c) }.getOrNull()
        val volume=runCatching { call(c,"getVolume").optString("volume").toIntOrNull()?.takeIf { it in 0..100 } }.getOrNull()
        val muted=runCatching { call(c,"getMute").opt("mute") as? Boolean }.getOrNull()
        val codec=runCatching { text(call(c,"getCodec"),"codec") }.getOrNull()
        require(power!=null || input!=null || mode!=null || volume!=null || muted!=null || codec!=null) {"Soundbar unavailable"}
        return SoundbarSnapshot(power,volume,muted,input,mode,codec)
    }
    /** At most three readbacks, and only for the latest request. Never replay a write. */
    fun applyMode(c:SmartHomeConfig,a:HomeAction,isLatest:()->Boolean={true}):SoundbarModeResult=synchronized(lock) {
        require(a.kind==ActionKind.SOUNDBAR_MODE || a.kind==ActionKind.SOUNDBAR_NEXT_MODE)
        if(!isLatest() && a.kind==ActionKind.SOUNDBAR_MODE) return@synchronized SoundbarModeResult("Accepted · superseded",null)
        val desired=if(a.kind==ActionKind.SOUNDBAR_NEXT_MODE) {
            val current=requireNotNull(currentMode(c)) {"Unknown current sound mode; no change made."}
            val index=modes.indexOf(current)
            require(index>=0) {"Unknown current sound mode; no change made."}
            modes[(index+1)%modes.size]
        } else a.detail.also { require(it in modes) }
        val result=call(c,"soundModeControl",obj("soundMode" to desired))
        if(result.opt("success")==false) throw IllegalStateException("Soundbar rejected command")
        var actual:String?=null
        repeat(3) { attempt ->
            if(!isLatest()) return@synchronized SoundbarModeResult("Accepted · superseded",actual)
            if(attempt>0) modePause(120)
            if(!isLatest()) return@synchronized SoundbarModeResult("Accepted · superseded",actual)
            val read=runCatching { currentMode(c) }
            if(read.isFailure) return@synchronized SoundbarModeResult("Accepted · sound mode not confirmed",null)
            actual=read.getOrNull()
            if(actual==desired) return@synchronized SoundbarModeResult("Verified · "+desired,actual)
        }
        SoundbarModeResult("Accepted · sound mode not confirmed",actual)
    }
    fun apply(c:SmartHomeConfig,a:HomeAction):String {
        if(a.kind==ActionKind.SOUNDBAR_NEXT_MODE || a.kind==ActionKind.SOUNDBAR_MODE) return applyMode(c,a).message
        val triple=when(a.kind) {
            ActionKind.SOUNDBAR_POWER_ON,ActionKind.SOUNDBAR_POWER_OFF -> Triple("powerControl","powerControl",obj("power" to if(a.kind==ActionKind.SOUNDBAR_POWER_ON) "powerOn" else "powerOff"))
            ActionKind.SOUNDBAR_VOLUME -> { require(a.value in 0..100);Triple("volumeControl","getVolume",obj("volume" to a.value)) }
            ActionKind.SOUNDBAR_MUTE,ActionKind.SOUNDBAR_UNMUTE -> Triple("muteControl","getMute",obj("mute" to (a.kind==ActionKind.SOUNDBAR_MUTE)))
            ActionKind.SOUNDBAR_INPUT -> { require(a.detail in inputs);Triple("inputSelectControl","inputSelectControl",obj("inputSource" to a.detail)) }
            else -> throw IllegalArgumentException("Unsupported local soundbar action")
        }
        val result=call(c,triple.first,triple.third)
        if(result.opt("success")==false) throw IllegalStateException("Soundbar rejected command")
        val readback=runCatching { call(c,triple.second) }.getOrNull()
        val verified=readback!=null && triple.third.keysList().all { readback.opt(it)?.toString()==triple.third.opt(it)?.toString() }
        return if(verified) "Verified" else "Accepted · readback not matched"
    }
    companion object {
        private val lock=Any()
        private val shared=mutableMapOf<LocalEndpoint,Session>()
        fun forget(endpoint:LocalEndpoint?) { synchronized(lock) { if(endpoint!=null) shared.remove(endpoint) } }
        val inputs=listOf("HDMI_IN1","HDMI_IN2","E_ARC","ARC","D_IN","BT","WIFI_IDLE")
        val modes=listOf("STANDARD","SURROUND","ADAPTIVE","GAME")
    }
}
