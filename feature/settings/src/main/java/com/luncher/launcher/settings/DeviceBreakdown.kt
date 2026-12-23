package com.luncher.launcher.settings

/** Donut denominator is all successfully measured groups, not total device RAM or disk size. */
internal object DeviceBreakdown {
    data class Entry(val title:String,val bytes:Long,val isOther:Boolean=false)
    data class Breakdown(val total:Long,val entries:List<Entry>) {
        fun fraction(entry:Entry)=entry.bytes.toDouble()/total
    }

    fun calculate(input:List<Entry>,topCount:Int=5):Breakdown? {
        require(topCount>0)
        val valid=input.filter { it.bytes>0 }.sortedByDescending { it.bytes }
        var total=0L
        for(entry in valid) {
            if(Long.MAX_VALUE-total<entry.bytes) return null
            total+=entry.bytes
        }
        if(total<=0) return null
        val top=valid.take(topCount)
        val remainder=total-top.sumOf { it.bytes }
        val displayed=if(remainder>0) top+Entry("Other ("+(valid.size-top.size)+")",remainder,true) else top
        return Breakdown(total,displayed)
    }
}
