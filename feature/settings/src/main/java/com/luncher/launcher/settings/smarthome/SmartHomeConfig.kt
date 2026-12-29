package com.luncher.launcher.settings.smarthome

import android.content.Context
import android.util.AtomicFile
import java.io.File
import org.json.JSONArray
import org.json.JSONObject

internal enum class DeviceArea { LIGHTING, TV, SOUNDBAR }
internal enum class ActionKind(val area:DeviceArea,val title:String) {
    HUE_ON(DeviceArea.LIGHTING,"On"), HUE_OFF(DeviceArea.LIGHTING,"Off"), HUE_TOGGLE(DeviceArea.LIGHTING,"Toggle"),
    HUE_BRIGHTNESS(DeviceArea.LIGHTING,"Brightness"), HUE_SCENE(DeviceArea.LIGHTING,"Scene"),
    TV_SCREEN_ON(DeviceArea.TV,"Screen on"), TV_SCREEN_OFF(DeviceArea.TV,"Screen off"),
    TV_VOLUME(DeviceArea.TV,"Volume"), TV_MUTE(DeviceArea.TV,"Mute"), TV_UNMUTE(DeviceArea.TV,"Unmute"),
    TV_AMBILIGHT_ON(DeviceArea.TV,"Ambilight on"), TV_AMBILIGHT_OFF(DeviceArea.TV,"Ambilight off"),
    TV_AMBILIGHT_STYLE(DeviceArea.TV,"Ambilight style"),
    TV_AMBILIGHT_MENU(DeviceArea.TV,"Ambilight setting"),
    TV_AMBILIGHT_HUE_ON(DeviceArea.TV,"Ambilight + Hue on"), TV_AMBILIGHT_HUE_OFF(DeviceArea.TV,"Ambilight + Hue off"),
    SOUNDBAR_POWER_ON(DeviceArea.SOUNDBAR,"Power on"), SOUNDBAR_POWER_OFF(DeviceArea.SOUNDBAR,"Power off"),
    SOUNDBAR_VOLUME(DeviceArea.SOUNDBAR,"Volume"), SOUNDBAR_MUTE(DeviceArea.SOUNDBAR,"Mute"),
    SOUNDBAR_UNMUTE(DeviceArea.SOUNDBAR,"Unmute"), SOUNDBAR_INPUT(DeviceArea.SOUNDBAR,"Input"), SOUNDBAR_MODE(DeviceArea.SOUNDBAR,"Sound mode"),
    SOUNDBAR_NEXT_MODE(DeviceArea.SOUNDBAR,"Next sound mode"),
}
internal data class HomeAction(val kind:ActionKind,val target:String="",val value:Int=0,val fade:Int=0,val detail:String="",val name:String="") {
    fun pretty()=kind.title+(if(name.isNotBlank()) " · "+name else "")+(when(kind) {
        ActionKind.HUE_BRIGHTNESS,ActionKind.TV_VOLUME,ActionKind.SOUNDBAR_VOLUME -> " · $value"
        ActionKind.TV_AMBILIGHT_MENU -> if(target in listOf("ambilight_brightness","ambilight_saturation")) " · $value" else ""
        else -> ""
    })
    fun defaultProfileName():String=when(kind) {
        ActionKind.HUE_SCENE,ActionKind.TV_AMBILIGHT_MENU,ActionKind.TV_AMBILIGHT_STYLE,
        ActionKind.SOUNDBAR_MODE,ActionKind.SOUNDBAR_INPUT -> name.trim().ifBlank { kind.title }
        ActionKind.HUE_ON,ActionKind.HUE_OFF,ActionKind.HUE_TOGGLE,ActionKind.HUE_BRIGHTNESS ->
            if(name.isBlank()) kind.title else name.trim()+" · "+kind.title
        else -> kind.title
    }.take(80)
    fun encode()=obj("kind" to kind.name,"target" to target,"value" to value,"fade" to fade,"detail" to detail,"name" to name)
    companion object {
        fun decode(j:JSONObject):HomeAction?=runCatching { HomeAction(ActionKind.valueOf(j.getString("kind")),
            j.optString("target"),j.optInt("value"),j.optInt("fade"),j.optString("detail"),j.optString("name")) }.getOrNull()
    }
}
internal fun defaultNameOnFirstAction(current:String,isNew:Boolean,firstSelection:Boolean,action:HomeAction):String =
    if(isNew && firstSelection && current.isBlank()) action.defaultProfileName() else current

internal enum class ProfileIcon(val key:String,val title:String,val drawable:Int) {
    STAR("star","Star",com.luncher.launcher.settings.R.drawable.smart_home_star),
    LIGHT("light","Light bulb",com.luncher.launcher.settings.R.drawable.smart_home_lightbulb),
    TV("tv","TV screen",com.luncher.launcher.settings.R.drawable.smart_home_tv),
    SPEAKER("speaker","Speaker",com.luncher.launcher.settings.R.drawable.smart_home_speaker),
    POWER("power","Power",com.luncher.launcher.settings.R.drawable.smart_home_power_settings_new),
    VOLUME("volume","Volume",com.luncher.launcher.settings.R.drawable.smart_home_volume_up),
    MUTE("mute","Mute",com.luncher.launcher.settings.R.drawable.smart_home_volume_off),
    BRIGHTNESS("brightness","Brightness",com.luncher.launcher.settings.R.drawable.smart_home_brightness_6),
    COLOR("color","Colors",com.luncher.launcher.settings.R.drawable.smart_home_palette),
    SCENE("scene","Scene",com.luncher.launcher.settings.R.drawable.smart_home_scene),
    TIMER("timer","Timer",com.luncher.launcher.settings.R.drawable.smart_home_timer),
    SURROUND("surround","Surround sound",com.luncher.launcher.settings.R.drawable.smart_home_surround_sound),
    INPUT("input","Input",com.luncher.launcher.settings.R.drawable.smart_home_input),
    SETTINGS("settings","Settings",com.luncher.launcher.settings.R.drawable.smart_home_tune);
    companion object { fun from(key:String)=entries.firstOrNull { it.key==key } ?: STAR }
}
internal data class HomeProfile(val name:String,val actions:List<HomeAction>,val icon:ProfileIcon=ProfileIcon.STAR) {
    fun encode()=obj("name" to name,"actions" to JSONArray(actions.map { it.encode() }),"icon" to icon.key)
    companion object {
        fun decode(j:JSONObject)=HomeProfile(j.getString("name").take(80),j.getJSONArray("actions").let { a ->
            (0 until minOf(a.length(),20)).mapNotNull { HomeAction.decode(a.getJSONObject(it)) }
        },ProfileIcon.from(j.optString("icon")))
    }
}
internal data class SmartHomeConfig(
    val enabled:Boolean=false,val key:Int=0,val hueIp:String="",val huePin:String="",val hueToken:String="",
    val tvIp:String="",val soundbarIp:String="",val soundbarPin:String="",val profiles:List<HomeProfile> = emptyList()
) {
    fun hueEndpoint():LocalEndpoint?=if(LocalEndpoint.isPrivateAddress(hueIp) && huePin.matches(Regex("[0-9a-f]{64}")) && hueToken.matches(Regex("[A-Za-z0-9_-]{8,80}"))) LocalEndpoint(hueIp,443,huePin) else null
    fun tvEndpoint():LocalEndpoint?=if(LocalEndpoint.isPrivateAddress(tvIp)) LocalEndpoint(tvIp,1925) else null
    fun soundbarEndpoint():LocalEndpoint?=if(LocalEndpoint.isPrivateAddress(soundbarIp) && soundbarPin.matches(Regex("[0-9a-f]{64}"))) LocalEndpoint(soundbarIp,1516,soundbarPin) else null
    fun encode()=obj("enabled" to enabled,"key" to key,"hueIp" to hueIp,"huePin" to huePin,"hueToken" to hueToken,
        "tvIp" to tvIp,"soundbarIp" to soundbarIp,"soundbarPin" to soundbarPin,"profiles" to JSONArray(profiles.map { it.encode() }))
    companion object {
        fun decode(j:JSONObject)=SmartHomeConfig(j.optBoolean("enabled"),j.optInt("key"),j.optString("hueIp"),j.optString("huePin"),
            j.optString("hueToken"),j.optString("tvIp"),j.optString("soundbarIp"),j.optString("soundbarPin"),j.optJSONArray("profiles")?.let { a ->
                (0 until minOf(a.length(),100)).mapNotNull { runCatching { HomeProfile.decode(a.getJSONObject(it)) }.getOrNull() }
            } ?: emptyList())
    }
}

/** Device identity and token are private, excluded from Android cloud backup and never in logs. */
internal class SmartHomeStore(context:Context) {
    private val file=AtomicFile(File(context.noBackupFilesDir,"smart-home.json"))
    fun read():SmartHomeConfig=synchronized(lock) {
        runCatching { SmartHomeConfig.decode(JSONObject(file.readFully().toString(Charsets.UTF_8))) }.getOrDefault(SmartHomeConfig(key=SafeRemoteKeys.defaultForDevice(android.os.Build.MANUFACTURER,android.os.Build.MODEL)))
    }
    fun edit(transform:(SmartHomeConfig)->SmartHomeConfig):SmartHomeConfig=synchronized(lock) {
        val next=transform(read())
        val stream=file.startWrite()
        try { stream.write(next.encode().toString().toByteArray(Charsets.UTF_8)); file.finishWrite(stream) }
        catch(e:Exception) { file.failWrite(stream); throw e }
        next
    }
    companion object { private val lock=Any() }
}
