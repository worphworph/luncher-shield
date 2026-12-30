package com.luncher.launcher.settings.smarthome

import android.content.Context
import android.content.pm.PackageManager
import android.hardware.display.DisplayManager
import android.os.Build
import android.view.Display
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit

internal enum class PanelPlaybackMode { UNKNOWN, SDR, HDR10, DOLBY_VISION }

internal fun ControlCenterAppearance.brightnessFor(mode:PanelPlaybackMode):Int=when(mode) {
    PanelPlaybackMode.SDR -> sdrBrightness
    PanelPlaybackMode.HDR10 -> hdr10Brightness
    PanelPlaybackMode.DOLBY_VISION -> dolbyBrightness
    PanelPlaybackMode.UNKNOWN -> 100
}

internal fun brightnessMatrix(percent:Int):FloatArray {
    val factor=percent.coerceIn(40,100)/100f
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
    if(snapshot.contradictory) return PanelPlaybackMode.UNKNOWN
    if(displaySupportsHdr==true && snapshot.evidence==HdrEvidence.DOLBY_DECODER_RECENT &&
        active!=null && ActivePlaybackEvidence.corroboratesDolby(snapshot,active)) return PanelPlaybackMode.DOLBY_VISION
    if(snapshot.evidence==HdrEvidence.HDR10_METADATA_RECENT && (snapshot.composerAgeMs ?: Long.MAX_VALUE)<=30_000 &&
        displaySupportsHdr==true && (active==null || (active.clients.singleOrNull()?.count==1 && !active.videoWithoutCodec))) return PanelPlaybackMode.HDR10
    val recentConflict=(snapshot.evidence==HdrEvidence.HDR10_METADATA_RECENT && (snapshot.composerAgeMs ?: 0)<=30_000) ||
        (snapshot.evidence==HdrEvidence.DOLBY_DECODER_RECENT && (snapshot.dvAgeMs ?: 0)<=30_000)
    if(active?.empty==true && ownHome && !recentConflict) return PanelPlaybackMode.SDR
    if(snapshot.evidence==HdrEvidence.DOLBY_DECODER_RECENT || snapshot.evidence==HdrEvidence.HDR10_METADATA_RECENT) return PanelPlaybackMode.UNKNOWN
    return trustedPlaybackMode(snapshot.evidence,displaySupportsHdr)
}

/** One local, bounded, opt-in read on opening a non-default panel. Never collects general
 * logcat, persists raw lines, starts a watcher, or changes playback/system settings. */
internal object LocalPlaybackBrightness {
    private const val PERMISSION="android.permission.READ_LOGS"
    // Android TV 11/Shield exposes supported types through HdrCapabilities; do not use API 34-only methods.
    @Suppress("DEPRECATION")
    fun detect(context:Context):PanelPlaybackMode {
        if(Build.VERSION.SDK_INT<26 ||
            context.checkSelfPermission(PERMISSION)!=PackageManager.PERMISSION_GRANTED ||
            !Build.MANUFACTURER.equals("NVIDIA",true) || !Build.MODEL.contains("SHIELD",true)) return PanelPlaybackMode.UNKNOWN
        val supportsHdr=runCatching {
            val display=(context.getSystemService(Context.DISPLAY_SERVICE) as DisplayManager).getDisplay(Display.DEFAULT_DISPLAY)
            display?.hdrCapabilities?.supportedHdrTypes?.isNotEmpty()
        }.getOrNull()
        val now=System.currentTimeMillis()
        val snapshot=readOnce(arrayOf("logcat","-d","-b","main","-b","system","-v","epoch","-t","6000",
            "hwcomposer:V","OMXMaster:I","MediaCodec:I","ACodec:I","ResourceManagerService:I","*:S")) { lines ->
            HdrLogEvidence.inspect(lines,now,6L*60*60*1000)
        } ?: return PanelPlaybackMode.UNKNOWN
        if(snapshot.contradictory) return PanelPlaybackMode.UNKNOWN
        val dumpGranted=context.checkSelfPermission("android.permission.DUMP")==PackageManager.PERMISSION_GRANTED
        val resources=if(dumpGranted) readOnce(arrayOf("dumpsys","-t","1","media.resource_manager")) { lines ->
            ActivePlaybackEvidence.parseResources(lines,System.currentTimeMillis())
        } else null
        // If the already granted DUMP query failed, do not silently treat its missing output as absence.
        if(dumpGranted && resources==null) return PanelPlaybackMode.UNKNOWN
        val ownHome=if(resources?.empty==true) {
            readOnce(arrayOf("dumpsys","-t","1","activity","activities")) { lines ->
                ActivePlaybackEvidence.knownOwnHome(lines,context.packageName)
            }==true
        } else false
        return corroboratedPlaybackMode(snapshot,supportsHdr,resources,ownHome)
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
