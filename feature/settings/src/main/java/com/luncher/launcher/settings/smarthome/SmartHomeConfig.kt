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
internal fun profileColor(icon:ProfileIcon)=when(icon) {
    ProfileIcon.POWER,ProfileIcon.TV->0xffb1c8d9.toInt()
    ProfileIcon.BRIGHTNESS->0xffffd47b.toInt()
    ProfileIcon.LIGHT,ProfileIcon.TIMER->0xffc8bdec.toInt()
    ProfileIcon.SCENE,ProfileIcon.COLOR->0xffb5a7de.toInt()
    ProfileIcon.SURROUND,ProfileIcon.SPEAKER,ProfileIcon.INPUT->0xff99ddd6.toInt()
    else->0xffb1d7de.toInt()
}

internal data class HomeProfile(
    val name:String,val actions:List<HomeAction>,val icon:ProfileIcon=ProfileIcon.STAR,
    val materialIcon:String="",val iconColor:Int?=null,val iconOpacity:Int=100
) {
    fun encode()=obj("name" to name,"actions" to JSONArray(actions.map { it.encode() }),"icon" to icon.key,"materialIcon" to materialIcon,"iconColor" to (iconColor ?: JSONObject.NULL),"iconOpacity" to iconOpacity)
    companion object {
        fun decode(j:JSONObject)=HomeProfile(j.getString("name").take(80),j.getJSONArray("actions").let { a ->
            (0 until minOf(a.length(),20)).mapNotNull { HomeAction.decode(a.getJSONObject(it)) }
        },ProfileIcon.from(j.optString("icon")),j.optString("materialIcon").takeIf { it.matches(Regex("[a-z0-9_]{1,100}")) } ?: "",
            if(j.has("iconColor") && !j.isNull("iconColor")) j.optInt("iconColor") or 0xff000000.toInt() else null,j.optInt("iconOpacity",100).coerceIn(0,100))
    }
}
internal enum class QuickAction(val title:String) {
    SYSTEM_SETTINGS("System Settings"), DEVICE_STATUS("Device Status"), RESTART_SHIELD("Restart Shield"),
    FIND_REMOTE("Find My Remote"), DEVICE_CONTROLS("Device controls"), APPEARANCE("Appearance"), LAUNCHER_SETUP("Launcher setup"),
    HIDE_APPS("Hide apps"), FOLDERS("Create folder tile"), LAYOUTS("Layouts"), GRAPHICS("Graphics optimization"),
    SMART_HOME("Smart Home configuration");
    fun availableOn(manufacturer:String)=when(this) {
        RESTART_SHIELD,FIND_REMOTE->manufacturer.equals("NVIDIA",true)
        else->true
    }
    companion object {
        val defaults=listOf(SYSTEM_SETTINGS,DEVICE_STATUS,RESTART_SHIELD,FIND_REMOTE,DEVICE_CONTROLS,APPEARANCE,LAUNCHER_SETUP)
        fun decode(a:JSONArray?)=if(a==null) defaults else (0 until minOf(a.length(),entries.size)).mapNotNull { i ->
            entries.firstOrNull { it.name==a.optString(i) }
        }.distinct()
    }
}
/** Stable identity operations are always applied inside SmartHomeStore.edit to the latest list. */
internal object QuickActionEdit {
    fun move(current:List<QuickAction>,id:QuickAction,delta:Int):List<QuickAction> {
        if(delta!=1 && delta!=-1) return current
        val list=current.distinct().toMutableList();val i=list.indexOf(id);val to=i+delta
        if(i<0 || to !in list.indices) return current
        list.add(to,list.removeAt(i));return list
    }
    fun hide(current:List<QuickAction>,id:QuickAction):List<QuickAction> = current.filterNot { it==id }.distinct()
    fun replace(current:List<QuickAction>,id:QuickAction,new:QuickAction,manufacturer:String):List<QuickAction> {
        val list=current.distinct().toMutableList();val i=list.indexOf(id)
        if(i<0 || new in list || !new.availableOn(manufacturer)) return current
        list[i]=new;return list
    }
    fun add(current:List<QuickAction>,new:QuickAction,manufacturer:String):List<QuickAction> {
        if(new in current || !new.availableOn(manufacturer)) return current
        return (current+new).distinct()
    }
}
internal data class ControlCenterAppearance(
    val radius:Int=6,val opacity:Int=87,
    val panel:Int=0xff18212b.toInt(),val surface:Int=0xff242b36.toInt(),
    val accent:Int=0xffb1e6e4.toInt(),
    val widthPercent:Int=20,val shortcutTextPercent:Int=100,val shortcutIconPercent:Int=100,val listTextPercent:Int=100,
    val surfaceOpacity:Int=100,val focusOpacity:Int=100,val textColor:Int?=null,
    val sdrBrightness:Int=100,val hdr10Brightness:Int=100,val dolbyBrightness:Int=100,
    val shortcutVerticalPadding:Int=4,val shortcutIconLabelGap:Int=3,
    val moveFocusColor:Int=0xffffffff.toInt(),
    val frameFocusColor:Int=0xffb1e6e4.toInt(),val frameFocusOpacity:Int=100,
    val movingItemColor:Int=0xffb1e6e4.toInt(),val movingItemOpacity:Int=100,val textOpacity:Int=100,
    val panelBorderColor:Int?=null,val panelBorderOpacity:Int=27,val rightEdgeOpacity:Int=0
) {
    fun encode()=obj("radius" to radius,"opacity" to opacity,"panel" to panel,"surface" to surface,"accent" to accent,
        "widthPercent" to widthPercent,"shortcutTextPercent" to shortcutTextPercent,"shortcutIconPercent" to shortcutIconPercent,"listTextPercent" to listTextPercent,"surfaceOpacity" to surfaceOpacity,"focusOpacity" to focusOpacity,"textColor" to (textColor ?: JSONObject.NULL),"sdrBrightness" to sdrBrightness,"hdr10Brightness" to hdr10Brightness,"dolbyBrightness" to dolbyBrightness,
        "shortcutVerticalPadding" to shortcutVerticalPadding,"shortcutIconLabelGap" to shortcutIconLabelGap,
        "moveFocusColor" to (moveFocusColor or 0xff000000.toInt()),"frameFocusColor" to (frameFocusColor or 0xff000000.toInt()),
        "frameFocusOpacity" to frameFocusOpacity,"movingItemColor" to (movingItemColor or 0xff000000.toInt()),"movingItemOpacity" to movingItemOpacity,"textOpacity" to textOpacity,
        "panelBorderColor" to (panelBorderColor?.or(0xff000000.toInt()) ?: JSONObject.NULL),
        "panelBorderOpacity" to panelBorderOpacity,"rightEdgeOpacity" to rightEdgeOpacity)
    companion object {
        private fun legacyAccent(j:JSONObject?)=(j?.optInt("accent",0xffb1e6e4.toInt()) ?: 0xffb1e6e4.toInt()) or 0xff000000.toInt()
        private fun legacyStroke(j:JSONObject?):Int {
            val accent=legacyAccent(j)
            val opacity=j?.optInt("focusOpacity",100)?.coerceIn(0,100) ?: 100
            if(opacity==100) return accent
            val silver=0xffd3dce5.toInt();val f=opacity/100f
            fun channel(shift:Int)=((((silver ushr shift) and 255)*(1-f)+((accent ushr shift) and 255)*f).toInt() shl shift)
            return 0xff000000.toInt() or channel(16) or channel(8) or channel(0)
        }
        fun decode(j:JSONObject?)=ControlCenterAppearance(
            j?.optInt("radius",6)?.coerceIn(0,24) ?: 6,j?.optInt("opacity",87)?.coerceIn(0,100) ?: 87,
            (j?.optInt("panel",0xff18212b.toInt()) ?: 0xff18212b.toInt()) or 0xff000000.toInt(),
            (j?.optInt("surface",0xff242b36.toInt()) ?: 0xff242b36.toInt()) or 0xff000000.toInt(),
            (j?.optInt("accent",0xffb1e6e4.toInt()) ?: 0xffb1e6e4.toInt()) or 0xff000000.toInt(),
            j?.optInt("widthPercent",20)?.coerceIn(18,28) ?: 20,
            j?.optInt("shortcutTextPercent",100)?.coerceIn(25,200) ?: 100,
            j?.optInt("shortcutIconPercent",100)?.coerceIn(25,200) ?: 100,
            j?.optInt("listTextPercent",100)?.coerceIn(25,200) ?: 100,
            j?.optInt("surfaceOpacity",100)?.coerceIn(0,100) ?: 100,
            j?.optInt("focusOpacity",100)?.coerceIn(0,100) ?: 100,
            j?.takeIf { it.has("textColor") && !it.isNull("textColor") }?.optInt("textColor")?.or(0xff000000.toInt()),
            j?.optInt("sdrBrightness",100)?.coerceIn(10,200) ?: 100,
            j?.optInt("hdr10Brightness",100)?.coerceIn(10,200) ?: 100,
            j?.optInt("dolbyBrightness",100)?.coerceIn(10,200) ?: 100,
            j?.optInt("shortcutVerticalPadding",4)?.coerceIn(0,50) ?: 4,
            j?.optInt("shortcutIconLabelGap",3)?.coerceIn(0,50) ?: 3,
            (j?.optInt("moveFocusColor",0xffffffff.toInt()) ?: 0xffffffff.toInt()) or 0xff000000.toInt(),
            (j?.optInt("frameFocusColor",legacyStroke(j)) ?: legacyStroke(j)) or 0xff000000.toInt(),
            j?.optInt("frameFocusOpacity",100)?.coerceIn(0,100) ?: 100,
            (j?.optInt("movingItemColor",legacyAccent(j)) ?: legacyAccent(j)) or 0xff000000.toInt(),
            j?.optInt("movingItemOpacity",100)?.coerceIn(0,100) ?: 100,
            j?.optInt("textOpacity",100)?.coerceIn(0,100) ?: 100,
            j?.takeIf {it.has("panelBorderColor") && !it.isNull("panelBorderColor")}?.optInt("panelBorderColor")?.or(0xff000000.toInt()),
            j?.optInt("panelBorderOpacity",27)?.coerceIn(0,100) ?: 27,
            j?.optInt("rightEdgeOpacity",0)?.coerceIn(0,100) ?: 0
        )
    }
}
internal enum class WakeTvGesture(val title:String) {
    SHORT("Short press"), LONG("Long press"), DOUBLE("Double press")
}
internal data class WakeTvShortcut(val key:Int=0,val gesture:WakeTvGesture=WakeTvGesture.LONG,
    val holdMillis:Int=500,val screenOn:Boolean=false) {
    fun validFor(controlKey:Int):Boolean = SafeRemoteKeys.allowed(key) && (key!=controlKey || gesture==WakeTvGesture.LONG)
    fun encode()=obj("key" to key,"gesture" to gesture.name,"holdMillis" to holdMillis,"screenOn" to screenOn)
    companion object {
        fun decode(j:JSONObject?):WakeTvShortcut {
            if(j==null) return WakeTvShortcut()
            val gesture=WakeTvGesture.entries.firstOrNull { it.name==j.optString("gesture") } ?: return WakeTvShortcut()
            val key=j.optInt("key").takeIf(SafeRemoteKeys::allowed) ?: 0
            return WakeTvShortcut(key,gesture,j.optInt("holdMillis",500).coerceIn(500,2000),j.optBoolean("screenOn"))
        }
    }
}

internal data class SmartHomeConfig(
    val enabled:Boolean=false,val key:Int=0,val hueIp:String="",val huePin:String="",val hueToken:String="",
    val tvIp:String="",val soundbarIp:String="",val soundbarPin:String="",val profiles:List<HomeProfile> = emptyList(),
    val quickActions:List<QuickAction> = QuickAction.defaults,val appearance:ControlCenterAppearance=ControlCenterAppearance(),
    val wakeTv:WakeTvShortcut=WakeTvShortcut(),
    val menuOrders:Map<String,List<String>> = emptyMap()
) {
    fun hueEndpoint():LocalEndpoint?=if(LocalEndpoint.isPrivateAddress(hueIp) && huePin.matches(Regex("[0-9a-f]{64}")) && hueToken.matches(Regex("[A-Za-z0-9_-]{8,80}"))) LocalEndpoint(hueIp,443,huePin) else null
    fun tvEndpoint():LocalEndpoint?=if(LocalEndpoint.isPrivateAddress(tvIp)) LocalEndpoint(tvIp,1925) else null
    fun soundbarEndpoint():LocalEndpoint?=if(LocalEndpoint.isPrivateAddress(soundbarIp) && soundbarPin.matches(Regex("[0-9a-f]{64}"))) LocalEndpoint(soundbarIp,1516,soundbarPin) else null
    fun encode()=obj("enabled" to enabled,"key" to key,"hueIp" to hueIp,"huePin" to huePin,"hueToken" to hueToken,
        "tvIp" to tvIp,"soundbarIp" to soundbarIp,"soundbarPin" to soundbarPin,"profiles" to JSONArray(profiles.map { it.encode() }),
        "quickActions" to JSONArray(quickActions.map { it.name }),"appearance" to appearance.encode(),"wakeTv" to wakeTv.encode(),"menuOrders" to MenuOrder.encode(menuOrders))
    companion object {
        fun decode(j:JSONObject)=SmartHomeConfig(j.optBoolean("enabled"),j.optInt("key"),j.optString("hueIp"),j.optString("huePin"),
            j.optString("hueToken"),j.optString("tvIp"),j.optString("soundbarIp"),j.optString("soundbarPin"),j.optJSONArray("profiles")?.let { a ->
                (0 until minOf(a.length(),100)).mapNotNull { runCatching { HomeProfile.decode(a.getJSONObject(it)) }.getOrNull() }
            } ?: emptyList(),QuickAction.decode(j.optJSONArray("quickActions")),ControlCenterAppearance.decode(j.optJSONObject("appearance")),WakeTvShortcut.decode(j.optJSONObject("wakeTv")),MenuOrder.decode(j.optJSONObject("menuOrders")))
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
