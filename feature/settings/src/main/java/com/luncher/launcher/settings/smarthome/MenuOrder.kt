package com.luncher.launcher.settings.smarthome

import org.json.JSONArray
import org.json.JSONObject

/** Stable IDs only. Labels and transient availability are not persisted. */
internal object MenuOrder {
    const val ROOT_REQUIRED_SETUP="root-required-setup"
    private const val MAX_MENUS=100
    private const val MAX_ITEMS=256
    private const val MAX_ID_LENGTH=160

    private fun validId(id:String)=id.isNotBlank() && id.length<=MAX_ID_LENGTH && id.none { it.isISOControl() }
    private fun sanitize(ids:List<String>)=ids.asSequence().filter(::validId).distinct().take(MAX_ITEMS).toList()

    fun resolve(current:List<String>,saved:List<String>):List<String> {
        val available=current.distinct()
        val ordered=saved.distinct().filter { it in available }
        return ordered+available.filterNot { it in ordered }
    }

    /** Replace only slots shared by the original and desired visible lists and latest state.
     * Entries that disappeared from the visible submenu, or arrived during a move, stay put. */
    fun mergeVisible(current:List<String>,original:List<String>,desired:List<String>):List<String> {
        val latest=current.distinct()
        val shared=original.toSet().intersect(desired.toSet()).intersect(latest.toSet())
        val replacements=desired.distinct().filter { it in shared }.iterator()
        return latest.map { if(it in shared) replacements.next() else it }
    }

    /** Anchor the mandatory setup entry to its nearest surviving saved neighbor,
     * without changing the order of the actual quick actions. */
    fun placeRequired(current:List<String>,required:String,saved:List<String>):List<String> {
        val canonical=current.distinct()
        val hint=saved.distinct()
        val index=hint.indexOf(required)
        if(index<0) return if(required in canonical) canonical else canonical+required
        val list=canonical.filterNot { it==required }.toMutableList()
        for(distance in 1 until hint.size) {
            val previous=hint.getOrNull(index-distance)
            val next=hint.getOrNull(index+distance)
            if(previous!=null && previous in list) { list.add(list.indexOf(previous)+1,required);return list }
            if(next!=null && next in list) { list.add(list.indexOf(next),required);return list }
        }
        return if(required in canonical) canonical else list+required
    }

    fun save(orders:Map<String,List<String>>,key:String,ids:List<String>):Map<String,List<String>> {
        if(!validId(key)) return orders
        val safe=sanitize(ids)
        if(safe.isEmpty()) return orders-key
        if(key !in orders && orders.size>=MAX_MENUS) return orders
        return orders+(key to safe)
    }

    fun encode(orders:Map<String,List<String>>):JSONObject=JSONObject().apply {
        orders.entries.asSequence().filter { validId(it.key) }.take(MAX_MENUS).forEach {
            val ids=sanitize(it.value)
            if(ids.isNotEmpty()) put(it.key,JSONArray(ids))
        }
    }

    fun decode(json:JSONObject?):Map<String,List<String>> {
        if(json==null) return emptyMap()
        val result=linkedMapOf<String,List<String>>()
        val keys=json.keys()
        var inspected=0
        while(keys.hasNext() && inspected++<MAX_MENUS) {
            val key=keys.next()
            if(!validId(key)) continue
            val array=json.optJSONArray(key) ?: continue
            val ids=sanitize((0 until minOf(array.length(),MAX_ITEMS)).mapNotNull { array.opt(it) as? String })
            if(ids.isNotEmpty()) result[key]=ids
        }
        return result
    }
}

/** Local draft only: no store or device action until a fresh complete OK press. */
internal class MenuRowMoveSession(val selected:String,val original:List<String>,initialUp:Boolean) {
    init { require(selected in original && original.distinct().size==original.size) }
    var draft:List<String> = original.toList()
        private set
    private var waitingInitialUp=initialUp
    private var confirmDown=false
    fun shift(delta:Int):Boolean {
        if(delta!=1 && delta!=-1) return false
        val from=draft.indexOf(selected);val to=from+delta
        if(to !in draft.indices) return false
        draft=draft.toMutableList().apply {java.util.Collections.swap(this,from,to)}
        return true
    }
    fun centerDown(repeatCount:Int) {
        if(!waitingInitialUp && repeatCount==0) confirmDown=true
    }
    /** Initial long-press UP is never a click/commit. Canceled confirmation is discarded. */
    fun centerUp(canceled:Boolean):Boolean {
        if(waitingInitialUp) {waitingInitialUp=false;return false}
        val commit=confirmDown && !canceled
        confirmDown=false
        return commit
    }
    fun cancel():List<String> = original
}
