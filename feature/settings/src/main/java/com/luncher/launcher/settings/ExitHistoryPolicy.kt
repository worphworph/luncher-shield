package com.luncher.launcher.settings

/** Only Android's explicit reason 3 is classified as low memory. */
object ExitHistoryPolicy {
    data class Entry(val timestamp:String,val process:String,val reasonCode:Int,val reason:String) {
        val lowMemory:Boolean get()=reasonCode==3
    }

    internal val COMMAND="""set -o pipefail; dumpsys activity exit-info | awk '
/ApplicationExitInfo #[0-9]+:/ { t=""; p="" }
/^[[:space:]]*timestamp=/ { t=${'$'}0; sub(/^[[:space:]]*timestamp=/,"",t) }
/^[[:space:]]*process=/ { p=${'$'}0; sub(/^[[:space:]]*process=/,"",p) }
/^[[:space:]]*reason=/ { r=${'$'}0; sub(/^[[:space:]]*reason=/,"",r); if(t!="" && p!="") print t "\t" p "\t" r; t=""; p="" }
' | sort -r | awk 'NR<=120'"""

    fun parse(output:String):List<Entry> = output.lineSequence().mapNotNull { line ->
        val fields=line.split('\t',limit=3)
        if(fields.size!=3) return@mapNotNull null
        val stamp=fields[0].trim()
        val process=fields[1].trim()
        val detail=fields[2].trim()
        if(!Regex("""\d{4}-\d{2}-\d{2} \d{2}:\d{2}:\d{2}(\.\d+)?""").matches(stamp)) return@mapNotNull null
        if(!Regex("""[A-Za-z0-9_.:$-]{1,160}""").matches(process)) return@mapNotNull null
        val code=detail.substringBefore(' ').toIntOrNull() ?: return@mapNotNull null
        val reason=detail.substringAfter(' ',"").trim().removePrefix("(").removeSuffix(")")
        if(reason.isEmpty() || reason.length>150) return@mapNotNull null
        Entry(stamp,process,code,reason)
    }.sortedByDescending { it.timestamp }.take(120).toList()
}
