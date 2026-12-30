package com.luncher.launcher.settings.smarthome

import android.os.Handler
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

/** Only the relevant Shield display/decoder lifecycle messages are admitted by both logcat's
 * own regex and this tag-aware filter. No payload is retained or reported. */
internal object PlaybackEventFilter {
    const val LOGCAT_REGEX="HDR: (Flip new (SMPTE 2086|Luminance Level) metadata|Clear cached SMPTE 2086 metadata)|makeComponentInstance\\(OMX\\.Nvidia\\.[A-Za-z0-9_.-]*decode\\)|setting surface generation to [0-9]+|Setting Dolby Vision Specific attributes to Video Decoder|(addResource|removeResource|markClientForPendingRemoval)\\(pid [0-9]+"
    private val epoch=Regex("^([0-9]{10})\\.[0-9]{3,6}\\s+\\d+\\s+\\d+\\s+[VDIWEF]\\s+([^:]+):\\s*(.*)$")
    private val resource=Regex("^(?:addResource|removeResource|markClientForPendingRemoval)\\(pid (\\d+)(?:,|\\)).*$")
    fun invalidates(line:String,ownerPid:Int?,watchUnknownRemoval:Boolean=false):Boolean {
        val match=epoch.matchEntire(line.trim()) ?: return false
        val tag=match.groupValues[2].trim()
        val message=match.groupValues[3]
        return when(tag) {
            "hwcomposer" -> message=="HDR: Flip new SMPTE 2086 metadata" ||
                message=="HDR: Flip new Luminance Level metadata" || message=="HDR: Clear cached SMPTE 2086 metadata"
            "OMXMaster" -> message.startsWith("makeComponentInstance(OMX.Nvidia.") && message.substringBefore(')').endsWith("decode")
            "MediaCodec" -> message.startsWith("[") && message.contains("] setting surface generation to ")
            "ACodec" -> message=="Setting Dolby Vision Specific attributes to Video Decoder"
            "ResourceManagerService" -> resource.matchEntire(message)?.let {
                message.contains("video-codec") || (ownerPid!=null && it.groupValues[1].toIntOrNull()==ownerPid) ||
                    (watchUnknownRemoval && (message.startsWith("removeResource(") || message.startsWith("markClientForPendingRemoval(")))
            }==true
            else -> false
        }
    }
}

/** A single blocking, regex-filtered child command scoped to the interactive display
 * session, not a daemon or a timer. Closing the pipe kills the child and reader. */
internal class FilteredPlaybackEvents(
    private val handler:Handler,
    private val ready:()->Unit,
    private val changed:()->Unit,
    private val ended:()->Unit
) {
    private val stopped=AtomicBoolean(false)
    private val posted=AtomicBoolean(false)
    private val sequence=AtomicLong(0)
    @Volatile private var process:Process?=null
    @Volatile private var live=false
    @Volatile var ownerPid:Int?=null
    @Volatile var snapshotInProgress=false
    private val startTime=SimpleDateFormat("MM-dd HH:mm:ss.SSS",Locale.US).format(Date())
    private val thread=Thread({
        try {
            // AOSP logcat -T starts from a timestamp, so lines arriving during child start
            // are replayed too. -e limits the output to actual mode/lifecycle messages.
            val p=ProcessBuilder("logcat","-b","main","-b","system","-v","epoch","-T",startTime,
                "-e",PlaybackEventFilter.LOGCAT_REGEX,"hwcomposer:V","OMXMaster:I","MediaCodec:I",
                "ACodec:I","ResourceManagerService:I","*:S").redirectErrorStream(true).start()
            process=p
            if(!stopped.get()) {
                live=true
                handler.post {if(isLive()) ready()}
                p.inputStream.bufferedReader().use {reader ->
                    while(!stopped.get()) {
                        val line=reader.readLine() ?: break
                        if(line.length>16384) break // malformed output is not a valid stream
                        if(PlaybackEventFilter.invalidates(line,ownerPid,snapshotInProgress)) {
                            sequence.incrementAndGet() // revoke proof before posting to UI
                            if(posted.compareAndSet(false,true)) handler.post {
                                posted.set(false)
                                if(isLive()) changed()
                            }
                        }
                    }
                }
            }
        } catch(_:Exception) {
            // Failure revokes the proof; opening falls back to its existing bounded read.
        } finally {
            live=false
            process?.let {p -> runCatching {p.destroyForcibly()};runCatching {p.inputStream.close()}}
            process=null
            if(!stopped.get()) handler.post {if(!stopped.get()) ended()}
        }
    },"control-center-playback-events").apply {isDaemon=true}
    fun start() {thread.start()}
    fun isLive():Boolean=live && !stopped.get() && process?.isAlive==true
    fun epoch():Long=sequence.get()
    fun stop() {
        stopped.set(true);live=false
        process?.let {runCatching {it.destroyForcibly()}}
        thread.interrupt()
    }
}
