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

/** A decoder is not the same as a confirmed HDMI output mode. HDR metadata clear does not prove
 * SDR on an HDR-capable display. Do not apply either user profile on that ambiguous evidence. */
internal fun trustedPlaybackMode(evidence:HdrEvidence,displaySupportsHdr:Boolean?):PanelPlaybackMode=when {
    displaySupportsHdr==false && (evidence==HdrEvidence.UNKNOWN || evidence==HdrEvidence.HDR10_METADATA_CLEARED) -> PanelPlaybackMode.SDR
    displaySupportsHdr==true && evidence==HdrEvidence.HDR10_METADATA_RECENT -> PanelPlaybackMode.HDR10
    else -> PanelPlaybackMode.UNKNOWN
}

/** One local, bounded, opt-in read on opening a non-default panel. Never collects general
 * logcat, persists raw lines, starts a watcher, or changes playback/system settings. */
internal object LocalPlaybackBrightness {
    private const val PERMISSION="android.permission.READ_LOGS"
    fun detect(context:Context):PanelPlaybackMode {
        if(Build.VERSION.SDK_INT<26 ||
            androidx.core.content.ContextCompat.checkSelfPermission(context,PERMISSION)!=PackageManager.PERMISSION_GRANTED ||
            !Build.MANUFACTURER.equals("NVIDIA",true) || !Build.MODEL.contains("SHIELD",true)) return PanelPlaybackMode.UNKNOWN
        val supportsHdr=runCatching {
            val display=(context.getSystemService(Context.DISPLAY_SERVICE) as DisplayManager).getDisplay(Display.DEFAULT_DISPLAY)
            display?.hdrCapabilities?.supportedHdrTypes?.isNotEmpty()
        }.getOrNull()
        val evidence=readFiltered() ?: return PanelPlaybackMode.UNKNOWN
        return trustedPlaybackMode(evidence,supportsHdr)
    }
    @android.annotation.TargetApi(26)
    private fun readFiltered():HdrEvidence? {
        // No shell, broad dumps, files, network, or persistent service. Logcat exits after one dump.
        val process=try {
            ProcessBuilder("logcat","-d","-b","main","-b","system","-v","epoch","-t","6000",
                "hwcomposer:V","OMXMaster:I","MediaCodec:I","ACodec:I","ResourceManagerService:I","*:S")
                .redirectErrorStream(true).start()
        } catch(_:Exception) { return null }
        val result=FutureTask<HdrEvidence> {
            process.inputStream.bufferedReader().use { reader ->
                var characters=0;var count=0
                val filtered=reader.lineSequence().onEach {
                    characters+=it.length;count++
                    require(characters<=131072 && count<=1500) { "Snapshot limit" }
                }
                HdrLogEvidence.classify(filtered,System.currentTimeMillis())
            }
        }
        val reader=Thread(result,"control-center-hdr-read").apply { isDaemon=true;start() }
        return try {
            if(!process.waitFor(750,TimeUnit.MILLISECONDS) || process.exitValue()!=0) null
            else result.get(150,TimeUnit.MILLISECONDS)
        } catch(_:Exception) { null }
        finally {
            if(process.isAlive) process.destroyForcibly()
            if(!result.isDone) result.cancel(true)
            runCatching { process.inputStream.close() }
            // Reader exits on EOF after the process terminates; no periodic task is retained.
            runCatching { reader.join(50) }
        }
    }
}
