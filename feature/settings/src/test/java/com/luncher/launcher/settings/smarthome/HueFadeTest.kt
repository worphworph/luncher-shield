package com.luncher.launcher.settings.smarthome

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class HueFadeTest {
    private val config=SmartHomeConfig(hueIp="192.168.10.11",huePin="b".repeat(64),hueToken="testtoken123")
    private data class Lamp(var on:Boolean,var bri:Int,var reachable:Boolean=true,val ct:Int=310)
    private data class Write(val id:String,val body:JSONObject,val time:Long)
    private data class Deferred(val delay:Long,val run:()->Unit,var canceled:Boolean=false)
    private class Clock:HueFadeTimer {
        var time=0L
        val tasks=mutableListOf<Deferred>()
        override fun after(milliseconds:Long,work:()->Unit):()->Unit {
            val task=Deferred(milliseconds,work)
            tasks.add(task)
            return { task.canceled=true }
        }
        fun fireEvenCanceled(index:Int=0) { tasks[index].run() }
    }
    private class Bridge(private val clock:Clock):LanTransport {
        val lamps=linkedMapOf("1" to Lamp(true,90),"2" to Lamp(true,180),"3" to Lamp(false,75))
        val writes=mutableListOf<Write>()
        val reads=mutableListOf<String>()
        var reject:(Write)->Boolean={false}
        var failRead=false
        fun state(id:String)=lamps.getValue(id).let {
            JSONObject().put("state",JSONObject().put("on",it.on).put("reachable",it.reachable).put("ct",it.ct).apply { if(it.bri>=0) put("bri",it.bri) })
        }
        override fun request(endpoint:LocalEndpoint,method:String,path:String,json:JSONObject?):String {
            val target=path.removePrefix("/api/testtoken123/")
            if(method=="GET") {
                reads.add(target)
                if(failRead) error("read unavailable")
                if(target=="lights") return JSONObject().also { obj->lamps.keys.forEach { obj.put(it,state(it)) } }.toString()
                if(target.startsWith("lights/")) return state(target.substringAfter('/')).toString()
                fun group(id:String):JSONObject {
                    val ids=if(id=="82") listOf("13","6","7","8") else if(id=="2") listOf("3") else listOf("1","2","3")
                    return JSONObject().put("lights",JSONArray(ids)).put("state",JSONObject().put("any_on",ids.any { lamps.getValue(it).on }))
                }
                if(target=="groups") return JSONObject().put("1",group("1")).put("2",group("2")).toString()
                if(target.startsWith("groups/")) return group(target.substringAfter('/')).toString()
            }
            check(method=="PUT" && json!=null)
            val id=target.split('/')[1]
            val cmd=Write(id,JSONObject(json.toString()),clock.time)
            writes.add(cmd)
            if(reject(cmd)) return "[{\"error\":{\"type\":201}}]"
            val targets=if(target.startsWith("groups/")) if(id=="82") listOf("13","6","7","8") else if(id=="2") listOf("3") else listOf("1","2","3") else listOf(id)
            for(lampId in targets) lamps.getValue(lampId).apply {
                if(json.has("on")) on=json.getBoolean("on")
                if(json.has("bri")) bri=json.getInt("bri")
            }
            return "[{\"success\":{\"command\":true}}]"
        }
    }
    private class Rig {
        val clock=Clock()
        val bridge=Bridge(clock)
        var snapshot=emptyMap<String,Int>()
        var failures=0
        fun coordinator()=HueFadeCoordinator(HueFadeMemory({snapshot},{snapshot=it}),clock,{clock.time},{clock.time+=it},{failures++})
        val coordinator=coordinator()
        fun hue()=HueClient(bridge,coordinator)
    }
    private val toggle=HomeAction(ActionKind.HUE_TOGGLE,"groups/1",fade=15)

    @Test fun nativeFadeStartsImmediatelyAndRestoresEveryLampAfterNewClientAndProcessState() {
        val r=Rig()
        val result=ProfileRunner(r.hue()).run(config,listOf(toggle)).single()
        assertTrue(result.success)
        assertEquals("Accepted · transition requested",result.message)
        assertEquals(listOf("1","2"),r.bridge.writes.map { it.id })
        assertEquals(0L,r.bridge.writes.first().time)
        assertTrue(r.bridge.writes.all { !it.body.has("on") && it.body.getInt("bri")==1 && it.body.getInt("transitiontime")==15 })
        assertEquals(1550L,r.clock.tasks.single().delay)
        assertTrue(r.bridge.lamps.getValue("1").on)
        assertTrue(r.bridge.lamps.getValue("2").on)
        assertFalse(r.bridge.lamps.getValue("3").on)
        r.clock.fireEvenCanceled()
        assertTrue(r.bridge.lamps.values.none { it.on })
        assertEquals(listOf("1","2"),r.bridge.writes.drop(2).map { it.id })
        assertTrue(r.bridge.writes.drop(2).all { !it.body.getBoolean("on") && it.body.getInt("transitiontime")==0 })
        assertEquals(setOf(90,180),r.snapshot.values.toSet())
        val before=r.bridge.writes.size
        // New coordinator reloads only saved lamp brightness, as after process restart.
        HueClient(r.bridge,r.coordinator()).apply(config,toggle)
        val restored=r.bridge.writes.drop(before)
        assertEquals(6,restored.size)
        assertTrue(restored.filterIndexed { i,_->i%2==0 }.all { it.body.getBoolean("on") && it.body.getInt("bri")==1 && it.body.getInt("transitiontime")==0 })
        assertEquals(listOf(90,180,75),restored.filterIndexed { i,_->i%2==1 }.map { it.body.getInt("bri") })
        assertTrue(restored.filterIndexed { i,_->i%2==1 }.all { !it.body.has("on") && it.body.getInt("transitiontime")==15 })
        assertTrue(r.bridge.lamps.values.all { it.on && it.ct==310 })
        assertTrue(r.snapshot.isEmpty())
    }

    @Test fun rapidReverseCancelsScheduledOffEvenIfCallbackAlreadyQueued() {
        val r=Rig()
        r.hue().apply(config,toggle)
        assertEquals(1,r.clock.tasks.size)
        r.hue().apply(config,toggle)
        assertTrue(r.clock.tasks.single().canceled)
        val count=r.bridge.writes.size
        r.clock.fireEvenCanceled()
        assertEquals(count,r.bridge.writes.size)
        assertTrue(r.bridge.lamps.values.all { it.on })
        assertEquals(listOf(90,180,75),r.bridge.lamps.values.map { it.bri })
        assertFalse(r.bridge.writes.any { it.body.has("on") && !it.body.getBoolean("on") })
    }

    @Test fun overlappingExplicitOnCancelsOnlyThatLampAndExternalBrightnessIsRespected() {
        val r=Rig()
        r.hue().apply(config,toggle)
        r.hue().apply(config,HomeAction(ActionKind.HUE_ON,"lights/1"))
        assertEquals(90,r.bridge.lamps.getValue("1").bri)
        assertFalse(r.clock.tasks.single().canceled)
        r.clock.fireEvenCanceled()
        assertTrue(r.bridge.lamps.getValue("1").on)
        assertFalse(r.bridge.lamps.getValue("2").on)
        val q=Rig()
        q.hue().apply(config,toggle)
        q.bridge.lamps.getValue("1").bri=120
        q.clock.fireEvenCanceled()
        assertTrue(q.bridge.lamps.getValue("1").on)
        assertEquals(120,q.bridge.lamps.getValue("1").bri)
        assertFalse(q.bridge.lamps.getValue("2").on)
    }

    @Test fun errorsNeverScheduleUnacknowledgedDimOrOverrideUncertainState() {
        val r=Rig()
        r.bridge.reject={ it.id=="2" && it.body.optInt("bri")==1 }
        assertFalse(ProfileRunner(r.hue()).run(config,listOf(toggle)).single().success)
        assertEquals(1,r.clock.tasks.size)
        r.clock.fireEvenCanceled()
        assertFalse(r.bridge.lamps.getValue("1").on)
        assertTrue(r.bridge.lamps.getValue("2").on)
        assertFalse(r.bridge.writes.any { it.id=="2" && it.body.has("on") && !it.body.getBoolean("on") })
        val unknown=Rig()
        unknown.bridge.lamps.getValue("2").reachable=false
        assertFalse(ProfileRunner(unknown.hue()).run(config,listOf(toggle)).single().success)
        assertEquals(listOf("1"),unknown.bridge.writes.map { it.id })
        assertEquals(1,unknown.clock.tasks.size)
        val later=Rig()
        later.hue().apply(config,toggle)
        later.bridge.failRead=true
        later.clock.fireEvenCanceled()
        assertEquals(1,later.failures)
        assertTrue(later.bridge.lamps.getValue("1").on)
        assertFalse(later.bridge.writes.any { it.body.has("on") && !it.body.getBoolean("on") })
        val lateWrite=Rig()
        lateWrite.hue().apply(config,toggle)
        lateWrite.bridge.reject={ it.id=="1" && it.body.has("on") && !it.body.getBoolean("on") }
        lateWrite.clock.fireEvenCanceled()
        assertEquals(1,lateWrite.failures)
        assertTrue(lateWrite.bridge.lamps.getValue("1").on)
        assertFalse(lateWrite.bridge.lamps.getValue("2").on)
    }

    @Test fun zeroFadeOnRestoresOnlyOwnMinimumAndLeavesExternalBrightnessUntouched() {
        val r=Rig()
        r.hue().apply(config,toggle)
        r.clock.fireEvenCanceled()
        r.bridge.lamps.getValue("2").bri=140 // another controller chose a new value while off
        r.hue().apply(config,toggle.copy(fade=0))
        assertEquals(listOf(90,140,75),r.bridge.lamps.values.map { it.bri })
        assertTrue(r.bridge.lamps.values.all { it.on })
        assertTrue(r.snapshot.isEmpty())
    }
    @Test fun existingSceneRecallCancelsOnlyItsPendingFadeWithoutASecondCommand() {
        val r=Rig()
        r.hue().apply(config,toggle)
        val scene=HomeAction(ActionKind.HUE_SCENE,"groups/1",detail="scene123")
        assertEquals("Accepted · scene recall",r.hue().apply(config,scene))
        val body=r.bridge.writes.last().body
        assertEquals("scene123",body.getString("scene"))
        assertFalse(body.has("on"));assertFalse(body.has("transitiontime"))
        assertTrue(r.clock.tasks.single().canceled)
        val count=r.bridge.writes.size
        r.clock.fireEvenCanceled()
        assertEquals(count,r.bridge.writes.size)
    }

    @Test fun toggleStateUsesSingleTargetOrTwoBatchedReadsAndUnknownOnFailure() {
        val r=Rig()
        val single=r.hue().toggleStatus(config,setOf("groups/1"))
        assertEquals(listOf("groups/1","lights"),r.bridge.reads)
        assertEquals(HueToggleState.ON,single.states["groups/1"])
        r.bridge.reads.clear()
        r.bridge.lamps.getValue("2").reachable=false
        val many=r.hue().toggleStatus(config,setOf("groups/1","groups/2","lights/1","lights/2"))
        assertEquals(listOf("groups","lights"),r.bridge.reads)
        assertEquals(HueToggleState.ON,many.states["groups/1"])
        assertEquals(HueToggleState.OFF,many.states["groups/2"])
        assertEquals(HueToggleState.ON,many.states["lights/1"])
        assertEquals(HueToggleState.UNKNOWN,many.states["lights/2"])
        assertEquals(setOf("1","2","3"),many.memberships["groups/1"])
        r.bridge.failRead=true
        assertEquals(HueToggleState.UNKNOWN,r.hue().toggleStatus(config,setOf("groups/1")).states["groups/1"])
    }

    @Test fun completedObserverUsesActualReadbackAndCanceledReversalHasNoLateEvent() {
        val r=Rig()
        val events=mutableListOf<HueFadeObservation>()
        val unregister=r.coordinator.observeCompletion { events.add(it) }
        r.hue().apply(config,toggle)
        assertTrue(events.isEmpty())
        r.clock.fireEvenCanceled()
        assertEquals(1,events.size)
        val event=events.single()
        assertEquals(HueToggleState.OFF,HueToggleState.fromLights(checkNotNull(event.lights)))
        assertEquals(r.coordinator.latestRevision(),event.revision)
        r.hue().apply(config,toggle)
        r.hue().apply(config,toggle)
        r.hue().apply(config,toggle)
        r.clock.fireEvenCanceled(1)
        assertEquals(1,events.size)
        unregister()
        r.hue().apply(config,toggle)
        r.clock.fireEvenCanceled(2)
        assertEquals(1,events.size)
    }


    @Test fun shieldMixedRoomSkipsOfflineAndHandlesNondimmableWithoutFabricatedBrightness() {
        val r=Rig()
        r.bridge.lamps.clear()
        r.bridge.lamps.putAll(linkedMapOf("13" to Lamp(true,-1),"6" to Lamp(true,1),
            "7" to Lamp(true,1,false),"8" to Lamp(true,1)))
        val action=toggle.copy(target="groups/82")
        val hue=r.hue()
        assertEquals(HueToggleState.ON,hue.toggleStatus(config,setOf("groups/82")).states["groups/82"])
        val result=ProfileRunner(hue).run(config,listOf(action)).single()
        assertFalse(result.success)
        assertEquals("Partial · unavailable lights skipped",result.message)
        assertEquals(listOf("13","6","8"),r.bridge.writes.map { it.id })
        assertEquals(false,r.bridge.writes.first().body.getBoolean("on"))
        assertFalse(r.bridge.writes.first().body.has("bri"))
        assertTrue(r.bridge.writes.drop(1).all { it.body.getInt("bri")==1 && it.body.getInt("transitiontime")==15 })
        r.clock.fireEvenCanceled()
        assertTrue(r.bridge.lamps.getValue("7").on)
        assertTrue(listOf("13","6","8").all { !r.bridge.lamps.getValue(it).on })
        assertEquals(HueToggleState.UNKNOWN,hue.toggleStatus(config,setOf("groups/82")).states["groups/82"])
        hue.apply(config,action)
        assertTrue(listOf("13","6","8").all { r.bridge.lamps.getValue(it).on })
        assertFalse(r.bridge.writes.any { it.id=="7" || it.id=="13" && it.body.has("bri") })
        assertEquals(HueToggleState.ON,hue.toggleStatus(config,setOf("groups/82")).states["groups/82"])
        hue.apply(config,action)
        hue.apply(config,action)
        val count=r.bridge.writes.size
        r.clock.fireEvenCanceled(1)
        assertEquals(count,r.bridge.writes.size)
        assertTrue(listOf("13","6","8").all { r.bridge.lamps.getValue(it).on })
        assertEquals("Accepted · scene recall",hue.apply(config,HomeAction(ActionKind.HUE_SCENE,"groups/82",detail="scene123")))
        assertEquals("scene123",r.bridge.writes.last().body.getString("scene"))
    }
}
