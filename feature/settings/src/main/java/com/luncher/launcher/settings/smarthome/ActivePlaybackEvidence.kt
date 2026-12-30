package com.luncher.launcher.settings.smarthome

import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale
import kotlin.math.abs

internal data class ActiveVideoClient(val pid:Int,val id:Long,val count:Int)
internal data class VideoResourceEvent(val pid:Int,val id:Long,val at:Long)
internal data class ActiveVideoSnapshot(val clients:List<ActiveVideoClient>,val videoWithoutCodec:Boolean,val events:List<VideoResourceEvent>) {
    val empty:Boolean get()=clients.isEmpty() && !videoWithoutCodec
}

/** Parse only the active resource-manager section and exact codec allocation event records.
 * Never return app names, activity history, or the raw dump. Format verified against Android
 * ResourceManagerService::dump and Nvidia's observed resource strings. */
internal object ActivePlaybackEvidence {
    private val process=Regex("^Pid:\\s*(\\d+)$")
    private val id=Regex("^Id:\\s*(\\d+)$")
    private val codec=Regex("^(?:non-secure-codec|secure-codec)/video-codec:\\[[^]]*]:(\\d+)$")
    private val event=Regex("^([0-9]{2}-[0-9]{2} [0-9]{2}:[0-9]{2}:[0-9]{2})(?:\\.[0-9]{3})?\\s+addResource\\(pid (\\d+), clientId (\\d+), resources (?:non-secure-codec|secure-codec)/video-codec:[^)]*\\)$")
    private fun eventTime(date:String,now:Long):Long? {
        val year=Calendar.getInstance().apply {timeInMillis=now}.get(Calendar.YEAR)
        val format=SimpleDateFormat("yyyy-MM-dd HH:mm:ss",Locale.US).apply {isLenient=false}
        return listOf(year,year-1).mapNotNull {runCatching {format.parse("$it-$date")?.time}.getOrNull()}
            .filter {it<=now+1000 && it>=now-6L*60*60*1000}.maxOrNull()
    }
    fun parseResources(lines:Sequence<String>,now:Long):ActiveVideoSnapshot? {
        val clients=mutableListOf<ActiveVideoClient>();val events=mutableListOf<VideoResourceEvent>()
        var header=false;var active=false;var ended=false;var pid=0;var clientId=0L;var codecs=0;var battery=false;var unrecognized=false;var readingResources=false
        var failed=false
        fun finish() {
            if(codecs>0) {
                if(pid<=0 || clientId<=0) failed=true else clients.add(ActiveVideoClient(pid,clientId,codecs))
            } else if(battery) unrecognized=true
            clientId=0;codecs=0;battery=false;readingResources=false
        }
        for(raw in lines) {
            val line=raw.trim()
            if(line.contains("Permission Denial") || line.contains("DUMP TIMEOUT")) return null
            if(line.startsWith("ResourceManagerService:")) header=true
            if(line=="Processes:") { if(!header || active || ended) return null;active=true;continue }
            if(line.startsWith("Events logs")) { if(!active || ended) return null;finish();active=false;ended=true;continue }
            if(active) {
                val p=process.matchEntire(line)
                if(p!=null) {finish();pid=p.groupValues[1].toIntOrNull() ?: return null;continue}
                if(line=="Client:") {finish();continue}
                id.matchEntire(line)?.let {clientId=it.groupValues[1].toLongOrNull() ?: return null}
                if(line=="Resources:") {readingResources=true;continue}
                if(readingResources && line.contains("/video-codec:")) {
                    val m=codec.matchEntire(line)
                    if(m!=null) codecs+=m.groupValues[1].toIntOrNull() ?: return null
                    else if(line.startsWith("battery/video-codec:")) battery=true
                    else unrecognized=true
                }
            } else if(ended) {
                val m=event.matchEntire(line) ?: continue
                val ts=eventTime(m.groupValues[1],now) ?: continue
                val owner=m.groupValues[2].toIntOrNull() ?: continue
                val cid=m.groupValues[3].toLongOrNull() ?: continue
                events.add(VideoResourceEvent(owner,cid,ts))
            }
        }
        if(!header || !ended || failed || clients.map {it.pid to it.id}.distinct().size!=clients.size) return null
        return ActiveVideoSnapshot(clients,unrecognized,events)
    }
    fun corroboratesDolby(snapshot:HdrSnapshot,active:ActiveVideoSnapshot):Boolean {
        if(snapshot.invalidLog || active.videoWithoutCodec) return false
        val played=active.clients.singleOrNull() ?: return false
        val start=snapshot.dvStartMs ?: return false
        if(played.count!=1 || played.pid!=snapshot.dvPid) return false
        // A start of the same PID is insufficient: the allocation event must name the exact
        // active client ID and no competing client allocation may overlap the decoder start.
        val candidates=active.events.filter {it.pid==played.pid && abs(it.at-start)<=2500}.map {it.id}.distinct()
        return candidates==listOf(played.id)
    }
    /** Match a retained metadata Flip to the actual unique active video client, rather than
     * treating the age of a playback-start log as the lifetime of its HDR metadata. */
    fun corroboratesHdr10(snapshot:HdrSnapshot,active:ActiveVideoSnapshot):Boolean {
        if(snapshot.invalidLog || active.videoWithoutCodec ||
            snapshot.composerEvidence!=HdrEvidence.HDR10_METADATA_RECENT) return false
        val flip=snapshot.composerAtMs ?: return false
        val current=active.clients.singleOrNull() ?: return false
        if(current.count!=1) return false
        val allocation=active.events.filter {it.pid==current.pid && it.id==current.id && it.at<=flip}
            .maxByOrNull {it.at} ?: return false
        // Do not reuse a prior film's metadata: another recorded video allocation at or after this
        // one makes the relationship ambiguous, even if that codec has since been released.
        return active.events.none {it.at>=allocation.at && (it.pid!=current.pid || it.id!=current.id)}
    }
    fun knownOwnHome(lines:Sequence<String>,packageName:String):Boolean {
        val component="$packageName/com.luncher.launcher.home.HomeActivity"
        val resumed=Regex("(?:mResumedActivity:|topResumedActivity=|mTopResumedActivity:)\\s*ActivityRecord\\{.*?\\s(u\\d+)\\s([^\\s}]+)")
        var found=false
        for(line in lines) {
            if(line.contains("Permission Denial") || line.contains("DUMP TIMEOUT")) return false
            val match=resumed.find(line) ?: continue
            if(match.groupValues[2]!=component) return false
            found=true
        }
        return found
    }
}
