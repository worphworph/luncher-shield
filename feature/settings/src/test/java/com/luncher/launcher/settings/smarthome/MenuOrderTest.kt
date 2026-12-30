package com.luncher.launcher.settings.smarthome

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class MenuOrderTest {
    @Test fun migrationAndIndependentMoveColor() {
        val legacy=SmartHomeConfig.decode(JSONObject())
        assertEquals(emptyMap<String,List<String>>(),legacy.menuOrders)
        assertEquals(0xffffffff.toInt(),legacy.appearance.moveFocusColor)
        val custom=legacy.copy(appearance=legacy.appearance.copy(moveFocusColor=0xff334455.toInt()),
            menuOrders=mapOf("tv" to listOf("volume","screen"),"lighting" to listOf("room2","room1")))
        assertEquals(custom,SmartHomeConfig.decode(custom.encode()))
        assertEquals(legacy.appearance.accent,custom.appearance.accent)
        assertEquals(legacy.appearance.focusOpacity,custom.appearance.focusOpacity)
        assertEquals(0xff334455.toInt(),ControlCenterAppearance.decode(JSONObject().put("moveFocusColor",0x00334455)).moveFocusColor)
    }

    @Test fun resolvesMissingStaleDuplicateAndNewIds() {
        assertEquals(listOf("c","a","b","new"),MenuOrder.resolve(listOf("a","b","c","new","a"),listOf("gone","c","a","c")))
    }

    @Test fun mergesOnlySharedVisibleSlotsWithoutLosingOtherIds() {
        val latest=listOf("a","unavailable","b","new","c","stale")
        assertEquals(listOf("c","unavailable","b","new","a","stale"),
            MenuOrder.mergeVisible(latest,listOf("a","b","c","removed"),listOf("c","b","removed","a")))
    }

    @Test fun requiredSetupAnchorsWithoutReorderingCanonicalQuickActions() {
        assertEquals(listOf("one","setup","two","three"),MenuOrder.placeRequired(listOf("one","two","three"),"setup",listOf("one","setup","gone","three")))
        assertEquals(listOf("one","two","setup","three"),MenuOrder.placeRequired(listOf("one","two","three"),"setup",listOf("gone","setup","three")))
        assertEquals(listOf("one","two","three","setup"),MenuOrder.placeRequired(listOf("one","two","three"),"setup",listOf("gone","setup")))
        assertEquals(listOf("one","setup","two"),MenuOrder.placeRequired(listOf("one","setup","two"),"setup",emptyList()))
    }

    @Test fun boundedSafeOrdersAndIndependentReset() {
        val json=JSONObject().put("tv",JSONArray().put("a").put(1).put("a").put("b").put("").put("x".repeat(161)))
            .put("broken",3).put("lighting",JSONArray(listOf("room")))
        assertEquals(mapOf("tv" to listOf("a","b"),"lighting" to listOf("room")),MenuOrder.decode(json))
        val many=MenuOrder.save(emptyMap(),"volume",(0..300).map { "id"+it })
        assertEquals(256,many.getValue("volume").size)
        val base=SmartHomeConfig().copy(menuOrders=many+(MenuOrder.ROOT_REQUIRED_SETUP to listOf("setup")))
        val reset=base.copy(quickActions=QuickAction.defaults,menuOrders=base.menuOrders-MenuOrder.ROOT_REQUIRED_SETUP)
        assertEquals(many,reset.menuOrders)
        assertEquals(base.quickActions,base.copy(menuOrders=emptyMap()).quickActions)
    }

    @Test fun heldRowMovesVisiblyInDraftAndInitialReleaseNeverCommits() {
        val original=listOf("screen","volume","mute","ambilight")
        val move=MenuRowMoveSession("volume",original,true)
        assertTrue(move.shift(1))
        assertEquals(listOf("screen","mute","volume","ambilight"),move.draft)
        assertTrue(move.shift(1))
        assertFalse(move.shift(1))
        assertEquals(listOf("screen","mute","ambilight","volume"),move.draft)
        move.centerDown(1) // repeat from initial hold
        assertFalse(move.centerUp(false))
        assertEquals(original,move.cancel())
        assertEquals(original,move.original)
        move.centerDown(0);assertFalse(move.centerUp(true))
        assertFalse(move.centerUp(false))
        move.centerDown(1);assertFalse(move.centerUp(false))
        move.centerDown(0);assertTrue(move.centerUp(false))
        assertFalse(move.centerUp(false))
    }
    @Test fun rootMovePreservesHiddenAndUnavailableAndNeverCreatesDuplicates() {
        val current=listOf("SYSTEM_SETTINGS","RESTART_SHIELD","DEVICE_STATUS","APPEARANCE")
        val move=MenuRowMoveSession("APPEARANCE",listOf("SYSTEM_SETTINGS","DEVICE_STATUS","APPEARANCE","LAUNCHER_SETUP"),true)
        assertTrue(move.shift(-1));assertTrue(move.shift(-1))
        assertEquals(listOf("APPEARANCE","RESTART_SHIELD","SYSTEM_SETTINGS","DEVICE_STATUS"),
            MenuOrder.mergeVisible(current,move.original,move.draft))
        assertEquals(listOf("APPEARANCE","RESTART_SHIELD","SYSTEM_SETTINGS","DEVICE_STATUS","LAUNCHER_SETUP"),
            MenuOrder.placeRequired(MenuOrder.mergeVisible(current,move.original,move.draft),"LAUNCHER_SETUP",move.draft))
    }
}
