package com.luncher.launcher.settings.smarthome

/** Local playback evidence prototype, not a claim about the display's commanded output mode.
 * Raw log records are never persisted, returned, or sent anywhere. No color correction is applied.
 */
internal enum class HdrEvidence { UNKNOWN, HDR10_METADATA_RECENT, HDR10_METADATA_CLEARED, DOLBY_DECODER_RECENT }
internal object HdrLogEvidence {
    private val epoch=Regex("^([0-9]{10})\\.([0-9]{3,6})\\s+(\\d+)\\s+(\\d+)\\s+[VDIWEF]\\s+([^:]+):\\s*(.*)$")
    private val resource=Regex("(?:removeResource|markClientForPendingRemoval)\\(pid\\s+(\\d+)(?:,|\\))")
    private data class Record(val at:Long,val pid:Int,val kind:Kind,val owner:Int=pid)
    private enum class Kind { FLIP,CLEAR,DOVI_COMPONENT,DOVI_SURFACE,DOVI_ATTRIBUTES,REMOVED }
    private fun record(line:String):Record? {
        val match=epoch.matchEntire(line.trim()) ?: return null
        val (seconds,fraction,pidString,_,tag,message)=match.destructured
        val at=(seconds.toLongOrNull() ?: return null)*1000 + fraction.take(3).toLong()
        val pid=pidString.toIntOrNull() ?: return null
        val type=when(tag.trim()) {
            "hwcomposer" -> when {
                message=="HDR: Flip new SMPTE 2086 metadata" -> Kind.FLIP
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
    fun classify(lines:Sequence<String>,nowMillis:Long,freshMillis:Long=30_000L):HdrEvidence {
        val records=lines.mapNotNull(::record).filter { it.at in (nowMillis-freshMillis)..nowMillis }.toList()
        if(records.isEmpty() || records.zipWithNext().any { (a,b)->b.at<a.at }) return HdrEvidence.UNKNOWN
        val composer=records.filter {it.kind==Kind.FLIP || it.kind==Kind.CLEAR}
        if(composer.map {it.pid}.distinct().size>1) return HdrEvidence.UNKNOWN
        val lastComposer=composer.lastOrNull()
        // Component creation is in the hardware process. Require all three independently observed
        // markers in a tight interval, and require surface+attributes in the same player process.
        val attributes=records.lastOrNull {it.kind==Kind.DOVI_ATTRIBUTES}
        val dv=attributes?.let { a ->
            val surface=records.lastOrNull { it.kind==Kind.DOVI_SURFACE && it.pid==a.pid && it.at in (a.at-2000)..a.at }
            val component=surface?.let { sf -> records.lastOrNull {it.kind==Kind.DOVI_COMPONENT && it.at in (sf.at-2000)..sf.at} }
            a.takeIf { surface!=null && component!=null && records.none {it.kind==Kind.REMOVED && it.owner==a.pid && it.at>=a.at} }
        }
        if(dv!=null && lastComposer?.kind==Kind.FLIP) return HdrEvidence.UNKNOWN
        if(dv!=null && lastComposer?.kind==Kind.CLEAR && lastComposer.at>=dv.at) return HdrEvidence.UNKNOWN
        return when {
            dv!=null -> HdrEvidence.DOLBY_DECODER_RECENT
            lastComposer?.kind==Kind.FLIP -> HdrEvidence.HDR10_METADATA_RECENT
            lastComposer?.kind==Kind.CLEAR -> HdrEvidence.HDR10_METADATA_CLEARED
            else -> HdrEvidence.UNKNOWN
        }
    }
}
