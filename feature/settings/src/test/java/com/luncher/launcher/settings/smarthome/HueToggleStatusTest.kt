package com.luncher.launcher.settings.smarthome

import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
class HueToggleStatusTest {
    @Test fun singleToggleUsesConfiguredPaletteAndDistinctAccessibleState() {
        val toggle=HomeAction(ActionKind.HUE_TOGGLE,"groups/82",fade=15)
        val profile=HomeProfile("Toggle lights",listOf(toggle),materialIcon="star",iconColor=0xffabcdef.toInt())
        assertEquals("groups/82",profile.singleHueToggleTarget())
        assertNull(profile.copy(actions=listOf(toggle,HomeAction(ActionKind.HUE_ON,"groups/82"))).singleHueToggleTarget())
        assertNull(profile.copy(actions=listOf(HomeAction(ActionKind.HUE_ON,"groups/82"))).singleHueToggleTarget())
        assertEquals(3,HueToggleState.entries.map { it.description }.distinct().size)
        assertEquals("star",profile.materialIcon)
        assertEquals(0xffabcdef.toInt(),profile.iconColor)
        assertEquals(0xffabcdef.toInt(),HueToggleState.ON.colorFor(profile))
        assertEquals(0xffa9d7ce.toInt(),HueToggleState.ON.colorFor(profile.copy(iconColor=null)))
        assertEquals(HueToggleState.OFF.color,HueToggleState.OFF.colorFor(profile))
        assertEquals(HueToggleState.UNKNOWN.color,HueToggleState.UNKNOWN.colorFor(profile))
        val context=RuntimeEnvironment.getApplication()
        for(state in HueToggleState.entries) {
            val icon=checkNotNull(MaterialIconCatalog.drawable(context,profile.materialIcon,state.colorFor(profile)))
            icon.setBounds(0,0,34,34)
            assertEquals(34,icon.bounds.width());assertEquals(34,icon.bounds.height())
        }
    }

    @Test fun onlyRoutinePartialToggleIsQuietWithoutClaimingCompleteSuccess() {
        val action=HomeAction(ActionKind.HUE_TOGGLE,"groups/82",fade=15)
        val partial=ActionResult(action,"Partial · unavailable lights skipped",false)
        assertFalse(partial.success)
        assertFalse(partial.needsUserFeedback())
        assertTrue(ActionResult(action,"Local command failed; check connection or capability.",false).needsUserFeedback())
        assertTrue(ActionResult(action,"Other failure",false).needsUserFeedback())
        assertTrue(partial.copy(action=HomeAction(ActionKind.HUE_OFF,"groups/82")).needsUserFeedback())
    }

    @Test fun staleSnapshotsAndPartialOverlapsCannotReplaceNewerActualState() {
        val model=HueToggleStatus()
        val bridge="bridge"
        model.reset(bridge,setOf("groups/1","groups/2","lights/1"))
        assertEquals(HueToggleState.UNKNOWN,model.state("groups/1"))
        val members=mapOf("groups/1" to setOf("1","2"),"groups/2" to setOf("2","3"))
        val old=HueToggleSnapshot(bridge,1,mapOf("groups/1" to HueToggleState.ON,"groups/2" to HueToggleState.ON,
            "lights/1" to HueToggleState.ON),members)
        assertTrue(model.apply(old))
        val off=listOf(FadeLight("1",false,1,true),FadeLight("2",false,1,true))
        assertEquals(true,model.completed(HueFadeObservation(bridge,2,"groups/1",off)))
        assertEquals(HueToggleState.OFF,model.state("groups/1"))
        assertEquals(HueToggleState.OFF,model.state("lights/1"))
        assertEquals(HueToggleState.UNKNOWN,model.state("groups/2"))
        assertFalse(model.apply(old))
        assertEquals(HueToggleState.OFF,model.state("groups/1"))
        assertNull(model.completed(HueFadeObservation(bridge,1,"groups/1",off)))
        assertTrue(model.apply(old.copy(revision=3)))
        assertNull(model.completed(HueFadeObservation(bridge,2,"groups/1",off)))
        assertEquals(HueToggleState.ON,model.state("groups/1"))
        assertEquals(true,model.completed(HueFadeObservation(bridge,4,"groups/1",
            listOf(FadeLight("1",false,1,false),FadeLight("2",false,1,true)))))
        assertEquals(HueToggleState.UNKNOWN,model.state("groups/1"))
    }
}
