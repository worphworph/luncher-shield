package com.luncher.launcher.settings.smarthome

/** Local playback evidence prototype, not a claim about the display's commanded output mode.
 * Raw log records are never persisted, returned, or sent anywhere. No color correction is applied.
 */
internal enum class HdrEvidence { UNKNOWN, HDR10_METADATA_RECENT, HDR10_METADATA_CLEARED, DOLBY_DECODER_RECENT }
internal enum class HdrComposerMarker { SMPTE2086, LUMINANCE }
internal data class HdrSnapshot(val evidence:HdrEvidence,val dvPid:Int?=null,val dvStartMs:Long?=null,val dvAgeMs:Long?=null,val composerAgeMs:Long?=null,val contradictory:Boolean=false,val invalidLog:Boolean=false,
    val composerEvidence:HdrEvidence?=null,val composerAtMs:Long?=null,val composerMarker:HdrComposerMarker?=null)
internal object HdrLogEvidence {
    private val epoch=Regex("^([0-9]{10})\\.([0-9]{3,6})\\s+(\\d+)\\s+(\\d+)\\s+[VDIWEF]\\s+([^:]+):\\s*(.*)$")
    private val resource=Regex("(?:removeResource|markClientForPendingRemoval)\\(pid\\s+(\\d+)(?:,|\\))")
    private data class Record(val at:Long,val pid:Int,val kind:Kind,val owner:Int=pid)
    private enum class Kind { FLIP,FLIP_LUMINANCE,CLEAR,DOVI_COMPONENT,DOVI_SURFACE,DOVI_ATTRIBUTES,REMOVED }
    private fun record(line:String):Record? {
        val match=epoch.matchEntire(line.trim()) ?: return null
        val (seconds,fraction,pidString,_,tag,message)=match.destructured
        val at=(seconds.toLongOrNull() ?: return null)*1000 + fraction.take(3).toLong()
        val pid=pidString.toIntOrNull() ?: return null
        val type=when(tag.trim()) {
            "hwcomposer" -> when {
                message=="HDR: Flip new SMPTE 2086 metadata" -> Kind.FLIP
                message=="HDR: Flip new Luminance Level metadata" -> Kind.FLIP_LUMINANCE
                message=="HDR: Clear cached SMPTE 2086 metadata" -> Kind.CLEAR
                else -> return null
            }
            "OMXMaster" -> if(message.startsWith("makeComponentInstance(OMX.Nvidia.DOVI.decode)")) Kind.DOVI_COMPONENT else return null
            "MediaCodec" -> if(message.startsWith("[OMX.Nvidia.DOVI.decode] setting surface generation to ")) Kind.DOVI_SURFACE else return null
            "ACodec" -> if(message=="Setting Dolby Vision Specific attributes to Video Decoder") Kind.DOVI_ATTRIBUTES else return null
            "ResourceManagerService" -> {
                val owner=resource.find(message)?.groupValues?.get(1)?.toIntOrNull() ?: return null
                return Record(at,pid,Kind.REMOVED,owner)
            }
            else -> return null
        }
        return Record(at,pid,type)
    }
    /** Only fresh, consistent events qualify; a removed resource invalidates decoder evidence
     * rather than proving SDR. Metadata clear likewise does not distinguish SDR from DV. */
    fun classify(lines:Sequence<String>,nowMillis:Long,freshMillis:Long=30_000L):HdrEvidence =
        inspect(lines,nowMillis,freshMillis).evidence

    /** Keep fresh-only classification for stand-alone readback. The caller may inspect a longer
     * retained window solely when an independently active client ID corroborates decoder start. */
    fun inspect(lines:Sequence<String>,nowMillis:Long,retainedMillis:Long=30_000L):HdrSnapshot {
        val records=lines.mapNotNull(::record).filter { it.at in (nowMillis-retainedMillis)..nowMillis }.toList()
        if(records.isEmpty()) return HdrSnapshot(HdrEvidence.UNKNOWN)
        if(records.zipWithNext().any { (a,b)->b.at<a.at }) return HdrSnapshot(HdrEvidence.UNKNOWN,contradictory=true,invalidLog=true)
        val composer=records.filter {it.kind==Kind.FLIP || it.kind==Kind.FLIP_LUMINANCE || it.kind==Kind.CLEAR}
        if(composer.map {it.pid}.distinct().size>1) return HdrSnapshot(HdrEvidence.UNKNOWN,contradictory=true,invalidLog=true)
        val lastComposer=composer.lastOrNull()
        val age=lastComposer?.let {nowMillis-it.at}
        val attributes=records.lastOrNull {it.kind==Kind.DOVI_ATTRIBUTES}
        val dv=attributes?.let { a ->
            val surface=records.lastOrNull { it.kind==Kind.DOVI_SURFACE && it.pid==a.pid && it.at in (a.at-2000)..a.at }
            val component=surface?.let { sf -> records.lastOrNull {it.kind==Kind.DOVI_COMPONENT && it.at in (sf.at-2000)..sf.at} }
            a.takeIf { surface!=null && component!=null && records.none {it.kind==Kind.REMOVED && it.owner==a.pid && it.at>=a.at} }
        }
        val composerEvidence=when(lastComposer?.kind) {
            Kind.FLIP,Kind.FLIP_LUMINANCE -> HdrEvidence.HDR10_METADATA_RECENT
            Kind.CLEAR -> HdrEvidence.HDR10_METADATA_CLEARED
            else -> null
        }
        val conflict=dv!=null && (lastComposer?.kind==Kind.FLIP || lastComposer?.kind==Kind.FLIP_LUMINANCE ||
            (lastComposer?.kind==Kind.CLEAR && lastComposer.at>=dv.at))
        val evidence=when {
            conflict -> HdrEvidence.UNKNOWN
            dv!=null -> HdrEvidence.DOLBY_DECODER_RECENT
            composerEvidence!=null -> composerEvidence
            else -> HdrEvidence.UNKNOWN
        }
        // Preserve both independently observed candidates so an active client ID can resolve a
        // stale decoder/metadata conflict. The standalone classifier still returns UNKNOWN.
        return HdrSnapshot(evidence,dv?.pid,dv?.at,dv?.let {nowMillis-it.at},age,
            contradictory=conflict,composerEvidence=composerEvidence,composerAtMs=lastComposer?.at,composerMarker=when(lastComposer?.kind) {
                Kind.FLIP -> HdrComposerMarker.SMPTE2086
                Kind.FLIP_LUMINANCE -> HdrComposerMarker.LUMINANCE
                else -> null
            })
    }
}
