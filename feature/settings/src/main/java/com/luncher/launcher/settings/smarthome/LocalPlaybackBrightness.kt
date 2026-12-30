package com.luncher.launcher.settings.smarthome

import android.content.Context
import android.content.pm.PackageManager
import android.hardware.display.DisplayManager
import android.os.Build
import android.view.Display
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit

internal enum class PanelPlaybackMode { UNKNOWN, SDR, HDR10, DOLBY_VISION }

internal fun ControlCenterAppearance.needsPlaybackBrightnessDetection()=
    sdrBrightness!=100 || hdr10Brightness!=100 || dolbyBrightness!=100

/** Opening only samples the already prepared value. Neutral profiles skip even that. */
internal fun ControlCenterAppearance.openingPlaybackMode(cached:()->PanelPlaybackMode?):PanelPlaybackMode =
    if(needsPlaybackBrightnessDetection()) cached() ?: PanelPlaybackMode.UNKNOWN else PanelPlaybackMode.UNKNOWN

internal fun ControlCenterAppearance.brightnessFor(mode:PanelPlaybackMode):Int=when(mode) {
    PanelPlaybackMode.SDR -> sdrBrightness
    PanelPlaybackMode.HDR10 -> hdr10Brightness
    PanelPlaybackMode.DOLBY_VISION -> dolbyBrightness
    PanelPlaybackMode.UNKNOWN -> 100
}

/** Static linear dimming before composition; preserve all alpha bits including zero opacity. */
internal fun scalePanelRgb(color:Int,percent:Int):Int {
    val p=percent.coerceIn(10,100)
    if(p==100) return color
    fun channel(shift:Int)=((((color ushr shift) and 0xff)*p+50)/100) shl shift
    return (color and 0xff000000.toInt()) or channel(16) or channel(8) or channel(0)
}
internal fun brightnessMatrix(percent:Int):FloatArray {
    val factor=percent.coerceIn(10,200)/100f
    // RGB multiplier only. Alpha stays precisely unchanged, including a transparent panel.
    return floatArrayOf(factor,0f,0f,0f,0f, 0f,factor,0f,0f,0f, 0f,0f,factor,0f,0f, 0f,0f,0f,1f,0f)
}

/** Operational correlation, not a claim of reading the TV's HDMI output mode. */
internal fun trustedPlaybackMode(evidence:HdrEvidence,displaySupportsHdr:Boolean?):PanelPlaybackMode=when {
    displaySupportsHdr==false && (evidence==HdrEvidence.UNKNOWN || evidence==HdrEvidence.HDR10_METADATA_CLEARED) -> PanelPlaybackMode.SDR
    displaySupportsHdr==true && evidence==HdrEvidence.HDR10_METADATA_RECENT -> PanelPlaybackMode.HDR10
    else -> PanelPlaybackMode.UNKNOWN
}
internal fun corroboratedPlaybackMode(snapshot:HdrSnapshot,displaySupportsHdr:Boolean?,active:ActiveVideoSnapshot?,ownHome:Boolean):PanelPlaybackMode {
    if(snapshot.invalidLog) return PanelPlaybackMode.UNKNOWN
    if(displaySupportsHdr==true && active!=null) {
        val dv=ActivePlaybackEvidence.corroboratesDolby(snapshot,active)
        val hdr=ActivePlaybackEvidence.corroboratesHdr10(snapshot,active)
        // A luminance-only marker does not distinguish Dolby Vision. A uniquely matched DV
        // decoder is stronger evidence in that case. A positive SMPTE/DV conflict remains unknown.
        // A stale decoder or stale metadata can be ignored only after active ID correlation.
        if(dv && hdr) return if(snapshot.composerMarker==HdrComposerMarker.LUMINANCE) PanelPlaybackMode.DOLBY_VISION else PanelPlaybackMode.UNKNOWN
        if(dv) return PanelPlaybackMode.DOLBY_VISION
        if(hdr) return PanelPlaybackMode.HDR10
    }
    val hasHdrCandidate=snapshot.composerEvidence==HdrEvidence.HDR10_METADATA_RECENT ||
        snapshot.evidence==HdrEvidence.HDR10_METADATA_RECENT
    val hasDvCandidate=snapshot.dvStartMs!=null || snapshot.evidence==HdrEvidence.DOLBY_DECODER_RECENT
    val recentConflict=(hasHdrCandidate && (snapshot.composerAgeMs ?: 0)<=30_000) ||
        (hasDvCandidate && (snapshot.dvAgeMs ?: 0)<=30_000)
    if(active?.empty==true && ownHome && !snapshot.contradictory && !recentConflict) return PanelPlaybackMode.SDR
    if(snapshot.contradictory || hasHdrCandidate || hasDvCandidate) return PanelPlaybackMode.UNKNOWN
    return trustedPlaybackMode(snapshot.evidence,displaySupportsHdr)
}

/** Android 11 AOSP MediaSessionRecord.dump: only the owner, package, active and state
 * fields are inspected. Titles, queue and metadata lines are never retained. */
internal fun playingSessionOwner(lines:Sequence<String>,expectedPackage:String):Int? {
    val ownerPattern=Regex("^ownerPid=(\\d+), ownerUid=\\d+, userId=\\d+$")
    val statePattern=Regex("^state=PlaybackState \\{state=(\\d+),.*$")
    var owner:Int?=null;var name:String?=null;var active:Boolean?=null
    val matches=mutableSetOf<Pair<String,Int>>()
    for(raw in lines) {
        val line=raw.trim()
        if(line.contains("Permission Denial") || line.contains("DUMP TIMEOUT")) return null
        val record=ownerPattern.matchEntire(line)
        if(record!=null) {
            owner=record.groupValues[1].toIntOrNull();name=null;active=null
            continue
        }
        if(owner==null) continue
        if(line.startsWith("package=")) name=line.substringAfter('=')
        if(line=="active=true") active=true else if(line=="active=false") active=false
        val state=statePattern.matchEntire(line)
        if(state!=null || line=="state=null") {
            if(state?.groupValues?.get(1)=="3" && active==true && name!=null)
                matches.add(checkNotNull(name) to checkNotNull(owner))
            owner=null;name=null;active=null
        }
    }
    return matches.singleOrNull()?.takeIf {it.first==expectedPackage}?.second
}

/** Bounded opt-in snapshot, on a relevant playback event or opening. Never persists raw
 * lines or changes playback/system settings. */
internal object LocalPlaybackBrightness {
    internal data class Reading(val mode:PanelPlaybackMode,val sessionVerified:Boolean=false,val sessionPid:Int?=null,val videoPid:Int?=null)
    private const val PERMISSION="android.permission.READ_LOGS"
    // Android TV 11/Shield exposes supported types through HdrCapabilities; do not use API 34-only methods.
    fun supported(context:Context):Boolean = Build.VERSION.SDK_INT>=26 &&
        context.checkSelfPermission(PERMISSION)==PackageManager.PERMISSION_GRANTED &&
        Build.MANUFACTURER.equals("NVIDIA",true) && Build.MODEL.contains("SHIELD",true)

    /** expectedSessionPackage is only used for the optional event preflight, never required
     * for an ordinary on-demand read. A same-PID video must belong to the sole playing session. */
    fun detect(context:Context):PanelPlaybackMode=read(context,null).mode
    @Suppress("DEPRECATION")
    fun read(context:Context,expectedSessionPackage:String?):Reading {
        if(!supported(context)) return Reading(PanelPlaybackMode.UNKNOWN)
        val supportsHdr=runCatching {
            val display=(context.getSystemService(Context.DISPLAY_SERVICE) as DisplayManager).getDisplay(Display.DEFAULT_DISPLAY)
            display?.hdrCapabilities?.supportedHdrTypes?.isNotEmpty()
        }.getOrNull()
        val now=System.currentTimeMillis()
        val snapshot=readOnce(arrayOf("logcat","-d","-b","main","-b","system","-v","epoch","-t","6000",
            "hwcomposer:V","OMXMaster:I","MediaCodec:I","ACodec:I","ResourceManagerService:I","*:S")) { lines ->
            HdrLogEvidence.inspect(lines,now,6L*60*60*1000)
        } ?: return Reading(PanelPlaybackMode.UNKNOWN)
        if(snapshot.invalidLog) return Reading(PanelPlaybackMode.UNKNOWN)
        val dumpGranted=context.checkSelfPermission("android.permission.DUMP")==PackageManager.PERMISSION_GRANTED
        val resources=if(dumpGranted) readOnce(arrayOf("dumpsys","-t","1","media.resource_manager")) { lines ->
            ActivePlaybackEvidence.parseResources(lines,System.currentTimeMillis())
        } else null
        // If the already granted DUMP query failed, do not silently treat its missing output as absence.
        if(dumpGranted && resources==null) return Reading(PanelPlaybackMode.UNKNOWN)
        val ownHome=if(resources?.empty==true) {
            readOnce(arrayOf("dumpsys","-t","1","activity","activities")) { lines ->
                ActivePlaybackEvidence.knownOwnHome(lines,context.packageName)
            }==true
        } else false
        val mode=corroboratedPlaybackMode(snapshot,supportsHdr,resources,ownHome)
        val video=resources?.takeUnless {it.videoWithoutCodec}?.clients?.singleOrNull()
        val videoPid=video?.takeIf {it.count==1}?.pid
        if(expectedSessionPackage==null || video==null) return Reading(mode,videoPid=videoPid)
        if(video.count!=1 || !expectedSessionPackage.matches(Regex("[A-Za-z0-9_]+(?:\\.[A-Za-z0-9_]+)+"))) return Reading(mode,videoPid=videoPid)
        // Android 11 can restrict /proc visibility even to a DUMP-granted app. The existing
        // permission exposes MediaSessionRecord ownerPid; inspect ONLY owner/package/state.
        val owner=readOnce(arrayOf("dumpsys","-t","1","media_session")) { lines ->
            playingSessionOwner(lines,expectedSessionPackage)
        }
        return Reading(mode,owner==video.pid,owner?.takeIf {it==video.pid},videoPid)
    }
    @android.annotation.TargetApi(26)
    private fun <T> readOnce(command:Array<String>,parse:(Sequence<String>)->T?):T? {
        // No shell, files, network or persistent service. Each supported command exits after one
        // bounded snapshot. Parser extracts only mode/client correlation or own-home boolean.
        val process=try { ProcessBuilder(*command).redirectErrorStream(true).start() } catch(_:Exception) {return null}
        val result=FutureTask<T?> {
            process.inputStream.bufferedReader().use { reader ->
                var characters=0;var count=0
                val filtered=reader.lineSequence().onEach {
                    characters+=it.length;count++
                    require(characters<=196608 && count<=3000) { "Snapshot limit" }
                }
                parse(filtered)
            }
        }
        val reader=Thread(result,"control-center-playback-read").apply {isDaemon=true;start()}
        return try {
            if(!process.waitFor(750,TimeUnit.MILLISECONDS) || process.exitValue()!=0) null
            else result.get(150,TimeUnit.MILLISECONDS)
        } catch(_:Exception) {null}
        finally {
            if(process.isAlive) process.destroyForcibly()
            if(!result.isDone) result.cancel(true)
            runCatching {process.inputStream.close()}
            runCatching {reader.join(50)}
        }
    }
}
