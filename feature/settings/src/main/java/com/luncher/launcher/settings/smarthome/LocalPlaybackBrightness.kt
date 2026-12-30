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

/** One local, bounded, opt-in read on opening a non-default panel. Never collects general
 * logcat, persists raw lines, starts a watcher, or changes playback/system settings. */
internal object LocalPlaybackBrightness {
    internal data class Reading(val mode:PanelPlaybackMode,val sessionVerified:Boolean=false)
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
        if(expectedSessionPackage==null || mode==PanelPlaybackMode.UNKNOWN) return Reading(mode)
        val video=resources?.takeUnless {it.videoWithoutCodec}?.clients?.singleOrNull()
            ?: return Reading(mode)
        if(video.count!=1 || !expectedSessionPackage.matches(Regex("[A-Za-z0-9_]+(?:\\.[A-Za-z0-9_]+)+"))) return Reading(mode)
        // pidof reads only the selected playing package, no shell/general process enumeration.
        // An inaccessible process or a remote decoder is not proof of this session.
        val pids=readOnce(arrayOf("pidof",expectedSessionPackage)) { lines ->
            lines.flatMap {it.trim().split(Regex("\\s+")).asSequence()}.mapNotNull {it.toIntOrNull()}.toSet()
        } ?: return Reading(mode)
        return Reading(mode,video.pid in pids)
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
