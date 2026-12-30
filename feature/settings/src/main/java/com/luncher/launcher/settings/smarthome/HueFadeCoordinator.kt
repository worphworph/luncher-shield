package com.luncher.launcher.settings.smarthome

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.AtomicFile
import android.widget.Toast
import org.json.JSONObject
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicLong

internal data class FadeLight(val id:String,val on:Boolean,val brightness:Int,val reachable:Boolean)
internal interface HueFadeIo {
    val bridge:String
    fun lights(target:String):List<FadeLight>
    fun write(id:String,on:Boolean?,brightness:Int?,transition:Int)
}
internal fun interface HueFadeTimer {
    fun after(milliseconds:Long,work:()->Unit):()->Unit
}

/** Only bridge identity and previous brightness, never the token or profiles. */
internal class HueFadeMemory(private val load:()->Map<String,Int> = {emptyMap()},
    private val save:(Map<String,Int>)->Unit = {}) {
    private var values:Map<String,Int>?=null
    fun snapshot():Map<String,Int> = values ?: load().also { values=it }
    fun update(add:Map<String,Int> = emptyMap(),remove:Set<String> = emptySet()) {
        val next=LinkedHashMap(snapshot())
        remove.forEach { next.remove(it) }
        add.forEach { (key,value) -> next.remove(key);next[key]=value }
        while(next.size>512) next.remove(next.keys.first())
        if(next!=snapshot()) { save(next);values=next }
    }
    companion object {
        fun local(context:Context):HueFadeMemory {
            val file=AtomicFile(File(context.noBackupFilesDir,"hue-fade-brightness.json"))
            return HueFadeMemory(load={
                runCatching {
                    val json=JSONObject(file.readFully().toString(Charsets.UTF_8))
                    json.keys().asSequence().take(512).mapNotNull { k ->
                        val value=json.optInt(k,-1)
                        if(k.matches(Regex("[0-9a-f]{64}/[A-Za-z0-9_-]{1,80}")) && value in 1..254) k to value else null
                    }.toMap()
                }.getOrDefault(emptyMap())
            },save={ values ->
                val json=JSONObject()
                values.forEach { (key,value) -> json.put(key,value) }
                val stream=file.startWrite()
                try { stream.write(json.toString().toByteArray(Charsets.UTF_8));file.finishWrite(stream) }
                catch(e:Exception) { file.failWrite(stream);throw e }
            })
        }
    }
}

/** Serializes writes per invocation. There is no polling: bridge transitions are native,
 * and only one cancellable final OFF is scheduled per batch. A newer local command
 * invalidates overlapping lamps before writing, so a late OFF cannot follow that command. */
internal class HueFadeCoordinator(
    private val memory:HueFadeMemory,
    private val timer:HueFadeTimer,
    private val now:()->Long={System.nanoTime()/1_000_000L},
    private val pause:(Long)->Unit={Thread.sleep(it)},
    private val onFailure:()->Unit={}
) {
    private class Batch { var cancel:(()->Unit)?=null }
    private val pending=mutableMapOf<String,Batch>()
    private val lastWrite=mutableMapOf<String,Long>()
    private val revision=AtomicLong()
    private val observers=CopyOnWriteArrayList<(HueFadeObservation)->Unit>()
    fun latestRevision():Long=revision.get()
    fun observeCompletion(observer:(HueFadeObservation)->Unit):()->Unit {
        observers.add(observer)
        return { observers.remove(observer) }
    }
    @Synchronized fun <T> readToggleStatus(work:()->T):Pair<Long,T> = revision.get() to work()
    private fun key(io:HueFadeIo,id:String)=io.bridge+"/"+id
    private fun relevant(io:HueFadeIo,target:String):Boolean {
        val keys=memory.snapshot().keys+pending.keys
        return if(target.startsWith("lights/")) key(io,target.substringAfter('/')) in keys
        else keys.any { it.startsWith(io.bridge+"/") }
    }
    private fun removePending(keys:Collection<String>) {
        val affected=keys.mapNotNull { pending.remove(it) }.distinct()
        affected.forEach { if(it !in pending.values) it.cancel?.invoke() }
    }
    private fun write(io:HueFadeIo,id:String,on:Boolean?=null,bri:Int?=null,transition:Int=0) {
        // Philips recommends no more than about 10 light commands/second. First write
        // starts immediately; only consecutive writes are spaced, never fade frames.
        val previous=lastWrite[io.bridge]
        if(previous!=null) (110L-(now()-previous)).takeIf { it>0 }?.let(pause)
        lastWrite[io.bridge]=now()
        io.write(id,on,bri,transition)
    }
    private fun states(io:HueFadeIo,target:String):List<FadeLight> {
        val lamps=io.lights(target)
        require(lamps.isNotEmpty() && lamps.size<=100 && lamps.any { it.reachable }) {
            "Hue light state unavailable."
        }
        return lamps
    }
    private fun restore(io:HueFadeIo,lamp:FadeLight,wasPending:Boolean):Int {
        val saved=memory.snapshot()[key(io,lamp.id)]
        return if(wasPending || lamp.brightness==1) saved ?: lamp.brightness else lamp.brightness
    }
    @Synchronized fun toggle(io:HueFadeIo,target:String,fade:Int):String {
        revision.incrementAndGet()
        val members=states(io,target)
        val lamps=members.filter { it.reachable }
        val partial=members.any { !it.reachable }
        val result=if(partial) "Partial · unavailable lights skipped" else "Accepted · transition requested"
        val oldPending=lamps.associate { it.id to (key(io,it.id) in pending) }
        val turnOn=lamps.none { it.on && oldPending[it.id]!=true }
        removePending(members.map { key(io,it.id) })
        if(turnOn) {
            val restored=lamps.filter { it.brightness in 1..254 }.associate { it.id to restore(io,it,oldPending[it.id]==true) }
            for(lamp in lamps) {
                val desired=restored[lamp.id]
                if(desired==null) write(io,lamp.id,true,null,0)
                else if(fade<=0) write(io,lamp.id,true,desired,0)
                else if(lamp.on) write(io,lamp.id,null,desired,fade)
                else {
                    write(io,lamp.id,true,1,0)
                    write(io,lamp.id,null,desired,fade)
                }
                memory.update(remove=setOf(key(io,lamp.id)))
            }
            return result
        }
        val lit=lamps.filter { it.on }
        // Save before the first write so even a killed process cannot lose brightness.
        memory.update(add=lit.filter { it.brightness in 1..254 }.associate { key(io,it.id) to restore(io,it,oldPending[it.id]==true) })
        if(fade<=0) {
            for(lamp in lit) write(io,lamp.id,false,null,0)
            return result
        }
        val batch=Batch()
        var failure:Exception?=null
        for(lamp in lit) {
            try {
                if(lamp.brightness in 1..254) {
                    write(io,lamp.id,null,1,fade)
                    pending[key(io,lamp.id)]=batch
                } else write(io,lamp.id,false,null,0)
            } catch(e:Exception) { failure=e;break }
        }
        // If only part of the batch was acknowledged, finish only these confirmed dims
        // and still report the original request as failed rather than claiming success.
        if(batch in pending.values) {
            batch.cancel=timer.after(fade*100L+50L) { finish(io,target,batch,lit.map { it.id }) }
        }
        failure?.let { throw it }
        return result
    }
    @Synchronized private fun finish(io:HueFadeIo,target:String,batch:Batch,ids:List<String>) {
        val affected=ids.filter { pending[key(io,it)]===batch }
        if(affected.isEmpty()) return
        val eventRevision=revision.incrementAndGet()
        var observation:List<FadeLight>?=null
        var failed=false
        try {
            // One fresh read protects changes made by another Hue controller; do not
            // overwrite a lamp whose brightness/on state no longer matches our fade.
            val actual=io.lights(target).associateBy { it.id }
            observation=actual.values.toList()
            val stopped=mutableListOf<String>()
            for(id in affected) {
                val light=actual[id]
                if(light==null || !light.reachable) {failed=true;continue}
                if(light.brightness!=1) { memory.update(remove=setOf(key(io,id)));continue }
                if(!light.on) continue
                try { write(io,id,false,null,0);stopped.add(id) } catch(_:Exception) { failed=true }
            }
            if(stopped.isNotEmpty()) {
                observation=null // do not report the before-write state if readback fails
                val after=io.lights(target).associateBy { it.id }
                observation=after.values.toList()
                if(stopped.any { id -> after[id]?.let { !it.on && it.reachable }!=true }) failed=true
            }
        } catch(_:Exception) { failed=true }
        finally { affected.forEach { if(pending[key(io,it)]===batch) pending.remove(key(io,it)) } }
        val event=HueFadeObservation(io.bridge,eventRevision,target,observation)
        observers.forEach { runCatching { it(event) } }
        if(failed) onFailure()
    }

    /** Existing commands remain unchanged, except safely canceling a pending OFF and
     * restoring our own minimum-brightness state when the next explicit ON requests it. */
    @Synchronized fun ordinary(io:HueFadeIo,target:String,kind:ActionKind,fade:Int,work:()->String):String {
        revision.incrementAndGet()
        if(!relevant(io,target)) return work()
        val lamps=io.lights(target)
        val wasPending=lamps.associate { it.id to (key(io,it.id) in pending) }
        val ownMinimum=lamps.any { memory.snapshot()[key(io,it.id)]!=null && !it.on && it.brightness==1 }
        if(kind==ActionKind.HUE_TOGGLE && (wasPending.values.any { it } || ownMinimum && lamps.none { it.on }))
            return toggle(io,target,fade)
        val restores=if(kind==ActionKind.HUE_ON) lamps.filter {
            it.reachable && (wasPending[it.id]==true || (!it.on && it.brightness==1)) &&
                memory.snapshot().containsKey(key(io,it.id))
        }.associate { it.id to restore(io,it,wasPending[it.id]==true) } else emptyMap()
        removePending(lamps.map { key(io,it.id) })
        val result=work()
        if(kind==ActionKind.HUE_SCENE || kind==ActionKind.HUE_BRIGHTNESS) {
            memory.update(remove=lamps.map { key(io,it.id) }.toSet())
        }
        restores.forEach { (id,bri) ->
            write(io,id,true,bri,fade)
            memory.update(remove=setOf(key(io,id)))
        }
        return result
    }
    companion object {
        private fun androidTimer():HueFadeTimer=HueFadeTimer { delay,work ->
            val handler=Handler(Looper.getMainLooper())
            val task=Runnable { Thread({ work() },"hue-fade-off").start() }
            check(handler.postDelayed(task,delay)) { "Hue fade timer unavailable." }
            val cancel:()->Unit={ handler.removeCallbacks(task) }
            cancel
        }
        val transient by lazy { HueFadeCoordinator(HueFadeMemory(),androidTimer()) }
        @Volatile private var instance:HueFadeCoordinator?=null
        fun app(context:Context):HueFadeCoordinator=instance ?: synchronized(this) {
            instance ?: context.applicationContext.let { app ->
                HueFadeCoordinator(HueFadeMemory.local(app),androidTimer(),onFailure={
                    Handler(Looper.getMainLooper()).post {
                        Toast.makeText(app,"Hue fade could not finish; check light connection.",Toast.LENGTH_SHORT).show()
                    }
                })
            }.also { instance=it }
        }
    }
}
