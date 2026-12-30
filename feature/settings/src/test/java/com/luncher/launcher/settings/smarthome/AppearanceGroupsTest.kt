package com.luncher.launcher.settings.smarthome

import org.junit.Assert.*
import org.junit.Test

class AppearanceGroupsTest {
    @Test fun exactOriginalFourGroupOrderAndRanges() {
        val a=ControlCenterAppearance()
        fun verify(group:CenterAppearanceGroup,expected:List<List<Int>>) {
            assertEquals(expected,group.sliders.map {listOf(it.minimum,it.maximum,it.step,it.read(a))})
        }
        assertEquals(listOf("Panel size","Text & icon sizes","Shortcut spacing","Panel brightness"),
            CenterAppearanceGroup.entries.map {it.title})
        verify(CenterAppearanceGroup.PANEL_SIZE,listOf(listOf(18,28,1,20),listOf(0,24,1,6)))
        verify(CenterAppearanceGroup.TEXT_ICON,List(3) {listOf(25,200,5,100)})
        verify(CenterAppearanceGroup.SPACING,listOf(listOf(0,50,1,4),listOf(0,50,1,3)))
        verify(CenterAppearanceGroup.BRIGHTNESS,List(3) {listOf(10,200,5,100)})
        assertEquals("20.16% (default)",CenterAppearanceSlider.WIDTH.display(20))
        assertEquals("6 dp",CenterAppearanceSlider.RADIUS.display(6))
        val all=CenterAppearanceGroup.entries.flatMap {it.sliders}
        assertEquals(CenterAppearanceSlider.entries.size,all.distinct().size)
    }
    @Test fun groupedDraftOnlyAppliesEditedValuesToLatestAppearance() {
        val initial=ControlCenterAppearance(panelBorderOpacity=42,textOpacity=35,sdrBrightness=50)
        for(group in CenterAppearanceGroup.entries) {
            val draft=CenterAppearanceDraft(group,initial)
            assertEquals(initial,draft.applyTo(initial))
            val first=group.sliders.first()
            draft.setProgress(0,first.steps)
            val latest=initial.copy(opacity=21)
            val actual=draft.applyTo(latest)
            assertEquals(first.apply(latest,first.maximum),actual)
            assertEquals(42,actual.panelBorderOpacity);assertEquals(35,actual.textOpacity)
            assertEquals(21,actual.opacity)
        }
    }
    @Test fun allGroupSlidersReachExactEndpointsWithoutChangingOtherFields() {
        for(group in CenterAppearanceGroup.entries) {
            val old=ControlCenterAppearance()
            val draft=CenterAppearanceDraft(group,old)
            group.sliders.forEachIndexed {i,item->
                draft.setProgress(i,-1);assertEquals(item.minimum,draft[i])
                draft.setProgress(i,item.steps+1);assertEquals(item.maximum,draft[i])
            }
            assertEquals(group.sliders.fold(old) {a,s->s.apply(a,s.maximum)},draft.applyTo(old))
        }
    }
}
