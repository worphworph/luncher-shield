package com.luncher.launcher.settings.smarthome

import android.view.KeyEvent
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class SmartHomeTest {
    private val pin="a".repeat(64)
    private val config=SmartHomeConfig(hueIp="192.168.10.11",huePin=pin,hueToken="testtoken123",tvIp="192.168.10.12")
    private data class Call(val endpoint:LocalEndpoint,val method:String,val path:String,val body:String?)
    private class Fake(val handler:(Call)->String):LanTransport {
        val calls=mutableListOf<Call>()
        override fun request(endpoint:LocalEndpoint,method:String,path:String,json:JSONObject?):String =
            handler(Call(endpoint,method,path,json?.toString()).also { calls.add(it) })
    }
    @Test fun controlCenterBrightnessProfilesAreIndependentAndFallbackNeutral() {
        val old=ControlCenterAppearance.decode(JSONObject())
        assertEquals(100,old.sdrBrightness);assertEquals(100,old.hdr10Brightness);assertEquals(100,old.dolbyBrightness)
        val a=old.copy(sdrBrightness=10,hdr10Brightness=200,dolbyBrightness=135)
        assertEquals(a,ControlCenterAppearance.decode(a.encode()))
        assertEquals(10,a.brightnessFor(PanelPlaybackMode.SDR))
        assertEquals(200,a.brightnessFor(PanelPlaybackMode.HDR10))
        assertEquals(135,a.brightnessFor(PanelPlaybackMode.DOLBY_VISION))
        assertEquals(100,a.brightnessFor(PanelPlaybackMode.UNKNOWN))
        val clamped=ControlCenterAppearance.decode(JSONObject().put("sdrBrightness",-1).put("hdr10Brightness",250).put("dolbyBrightness",50))
        assertEquals(10,clamped.sdrBrightness);assertEquals(200,clamped.hdr10Brightness);assertEquals(50,clamped.dolbyBrightness)
        assertEquals(PanelPlaybackMode.HDR10,trustedPlaybackMode(HdrEvidence.HDR10_METADATA_RECENT,true))
        assertEquals(PanelPlaybackMode.UNKNOWN,trustedPlaybackMode(HdrEvidence.HDR10_METADATA_RECENT,null))
        assertEquals(PanelPlaybackMode.UNKNOWN,trustedPlaybackMode(HdrEvidence.HDR10_METADATA_RECENT,false))
        assertEquals(PanelPlaybackMode.UNKNOWN,trustedPlaybackMode(HdrEvidence.DOLBY_DECODER_RECENT,true))
        assertEquals(PanelPlaybackMode.UNKNOWN,trustedPlaybackMode(HdrEvidence.HDR10_METADATA_CLEARED,true))
        assertEquals(PanelPlaybackMode.SDR,trustedPlaybackMode(HdrEvidence.HDR10_METADATA_CLEARED,false))
        assertEquals(PanelPlaybackMode.UNKNOWN,trustedPlaybackMode(HdrEvidence.UNKNOWN,true))
        val neutral=brightnessMatrix(100);val dim=brightnessMatrix(10);val bright=brightnessMatrix(200)
        assertArrayEquals(floatArrayOf(1f,0f,0f,0f,0f, 0f,1f,0f,0f,0f, 0f,0f,1f,0f,0f, 0f,0f,0f,1f,0f),neutral,.001f)
        assertEquals(.1f,dim[0],.001f);assertEquals(.1f,dim[6],.001f);assertEquals(.1f,dim[12],.001f)
        assertEquals(2f,bright[0],.001f);assertEquals(2f,bright[6],.001f);assertEquals(2f,bright[12],.001f)
        assertArrayEquals(neutral.copyOfRange(15,20),bright.copyOfRange(15,20),.001f)
        assertArrayEquals(neutral.copyOfRange(15,20),dim.copyOfRange(15,20),.001f)
    }

    @Test fun controlCenterIndependentOpacityAndTextMigration() {
        val old=ControlCenterAppearance.decode(JSONObject().put("opacity",62))
        assertEquals(62,old.opacity);assertEquals(100,old.surfaceOpacity);assertEquals(100,old.focusOpacity);assertNull(old.textColor)
        val configured=old.copy(opacity=0,surfaceOpacity=23,focusOpacity=0,textColor=0xffb0c3d1.toInt())
        assertEquals(configured,ControlCenterAppearance.decode(configured.encode()))
        assertEquals(old,ControlCenterAppearance.decode(old.encode()))
        val bad=ControlCenterAppearance.decode(JSONObject().put("opacity",-1).put("surfaceOpacity",110).put("focusOpacity",-9))
        assertEquals(0,bad.opacity);assertEquals(100,bad.surfaceOpacity);assertEquals(0,bad.focusOpacity)
    }

    @Test fun localOnlyAndDefaultOff() {
        assertFalse(SmartHomeConfig().enabled)
        assertEquals(199,SafeRemoteKeys.defaultForDevice("NVIDIA","SHIELD Android TV"))
        assertEquals(0,SafeRemoteKeys.defaultForDevice("Google","Android TV"))
        assertTrue(SafeRemoteKeys.allowed(199))
        assertNull(SmartHomeConfig().hueEndpoint())
        assertNull(SmartHomeConfig().tvEndpoint())
        for(ip in listOf("8.8.8.8","127.0.0.1","localhost","192.168.1.1/hi","192.168.01.1","169.254.1.2","172.32.0.1"))
            assertFalse(ip,LocalEndpoint.isPrivateAddress(ip))
        for(ip in listOf("10.0.0.1","172.16.0.1","172.31.3.2","192.168.1.2")) assertTrue(ip,LocalEndpoint.isPrivateAddress(ip))
        val roundtrip=SmartHomeConfig.decode(config.copy(profiles=listOf(HomeProfile("Read",
            listOf(HomeAction(ActionKind.HUE_BRIGHTNESS,"groups/1",77,15,name="Room"))))).encode())
        assertEquals("testtoken123",roundtrip.hueToken)
        assertEquals(77,roundtrip.profiles.single().actions.single().value)
    }
    @Test fun compactPanelWidthPaletteAndSevenTileGridAreDeterministic() {
        assertEquals(387,smartHomePanelWidthPx(1920,2f)) // exact old default
        assertEquals(387,smartHomePanelWidthPx(1920,1.5f))
        assertEquals(775,smartHomePanelWidthPx(3840,2f))
        assertEquals(180,smartHomePanelWidthPx(180,1f)) // never clip beyond actual screen
        assertEquals(0xffff7043.toInt(),com.luncher.domain.appearance.colorRoles(com.luncher.domain.appearance.ThemeAppearance()).homeAccent)
        val left=KeyEvent.KEYCODE_DPAD_LEFT;val right=KeyEvent.KEYCODE_DPAD_RIGHT
        val up=KeyEvent.KEYCODE_DPAD_UP;val down=KeyEvent.KEYCODE_DPAD_DOWN
        assertEquals(1,shortcutGridNeighbor(0,7,right))
        assertEquals(0,shortcutGridNeighbor(1,7,left))
        assertNull(shortcutGridNeighbor(1,7,right))
        assertNull(shortcutGridNeighbor(0,7,left))
        assertEquals(3,shortcutGridNeighbor(1,7,down))
        assertEquals(6,shortcutGridNeighbor(5,7,down))
        assertEquals(4,shortcutGridNeighbor(6,7,up))
        assertNull(shortcutGridNeighbor(6,7,down));assertNull(shortcutGridNeighbor(6,7,right))
        val profiles=(0 until 7).map { HomeProfile("Profile $it",listOf(HomeAction(ActionKind.TV_VOLUME,value=it)),ProfileIcon.entries[it]) }
        val draft=profiles.toMutableList()
        java.util.Collections.swap(draft,5,6)
        assertEquals("Profile 5",draft.last().name)
        assertEquals(profiles,config.copy(profiles=profiles).profiles) // cancel does not change original
        assertEquals(draft,SmartHomeConfig.decode(config.copy(profiles=draft).encode()).profiles)
    }
    @Test fun controlCenterGeometryAndIndependentAppearanceMigrateAndFit() {
        assertEquals(345,smartHomePanelWidthPx(1920,2f,18))
        assertEquals(537,smartHomePanelWidthPx(1920,2f,28))
        assertEquals(691,smartHomePanelWidthPx(3840,2f,18))
        assertEquals(1075,smartHomePanelWidthPx(3840,2f,28))
        assertEquals(1f,screenVisualScale(1920,2f),.0001f)
        assertEquals(2f,screenVisualScale(3840,2f),.0001f)
        val old=ControlCenterAppearance.decode(JSONObject().put("radius",11).put("opacity",73).put("panel",0xff102030.toInt()))
        assertEquals(11,old.radius);assertEquals(73,old.opacity);assertEquals(0xff102030.toInt(),old.panel)
        assertEquals(20,old.widthPercent);assertEquals(100,old.shortcutTextPercent);assertEquals(100,old.shortcutIconPercent);assertEquals(100,old.listTextPercent)
        val custom=old.copy(widthPercent=28,shortcutTextPercent=125,shortcutIconPercent=85,listTextPercent=115)
        assertEquals(custom,ControlCenterAppearance.decode(custom.encode()))
        val clamped=ControlCenterAppearance.decode(JSONObject().put("widthPercent",100).put("shortcutTextPercent",1).put("shortcutIconPercent",200).put("listTextPercent",0))
        assertEquals(28,clamped.widthPercent);assertEquals(25,clamped.shortcutTextPercent);assertEquals(200,clamped.shortcutIconPercent);assertEquals(25,clamped.listTextPercent)
        for(sizes in listOf(ControlCenterAppearance(),ControlCenterAppearance(shortcutTextPercent=125,shortcutIconPercent=125,listTextPercent=125),
            ControlCenterAppearance(shortcutTextPercent=85,shortcutIconPercent=85,listTextPercent=85))) {
            val rows=centerRowSizes(960,1f,4,7,sizes)
            val occupied=rows.tile*4+rows.action*7+66+13
            assertTrue("Measured area occupied: $occupied",occupied in 945..960)
            val expectedTile=34*sizes.shortcutIconPercent/100f+3+2*16*sizes.shortcutTextPercent/100f*1.25f+8
            assertTrue(rows.tile+.5f>=expectedTile)
        }
        val narrow=centerRowSizes(960,1f,4,7,old.copy(widthPercent=18))
        val wide=centerRowSizes(960,1f,4,7,old.copy(widthPercent=28))
        assertEquals(narrow,wide)
    }
    @Test fun cycleLabelsOnlyDisplayKnownActualReadback() {
        assertEquals("Standard",cycleModeTitle("STANDARD"))
        assertEquals("Surround",cycleModeTitle("SURROUND"))
        assertEquals("Adaptive",cycleModeTitle("ADAPTIVE"))
        assertEquals("Game Pro",cycleModeTitle("GAME"))
        assertNull(cycleModeTitle("GAME_PRO"));assertNull(cycleModeTitle("UNKNOWN"));assertNull(cycleModeTitle(null))
        assertTrue(HomeProfile("Cycle",listOf(HomeAction(ActionKind.SOUNDBAR_NEXT_MODE))).isSingleModeCycle())
        assertFalse(HomeProfile("Profile",listOf(HomeAction(ActionKind.SOUNDBAR_NEXT_MODE),HomeAction(ActionKind.TV_VOLUME))).isSingleModeCycle())
    }
    @Test fun combinedPanelPagingAndConfigMigrationRetainActionsAndOldIcons() {
        assertEquals(1,shortcutPageCount(7))
        assertEquals(1,shortcutPageCount(8))
        assertEquals(2,shortcutPageCount(9))
        assertEquals(2,shortcutPageCount(16))
        assertEquals(3,shortcutPageCount(17))
        val right=KeyEvent.KEYCODE_DPAD_RIGHT;val left=KeyEvent.KEYCODE_DPAD_LEFT
        assertEquals(8,pagedMoveNeighbor(1,10,right))
        assertEquals(9,pagedMoveNeighbor(7,10,right))
        assertEquals(1,pagedMoveNeighbor(8,10,left))
        assertNull(pagedMoveNeighbor(7,8,right))
        val action=HomeAction(ActionKind.TV_VOLUME,value=12)
        val old=JSONObject().put("profiles",org.json.JSONArray().put(JSONObject()
            .put("name","Reading").put("icon","power").put("actions",org.json.JSONArray().put(action.encode()))))
        val migrated=SmartHomeConfig.decode(old)
        assertEquals(QuickAction.defaults,migrated.quickActions)
        assertEquals(ControlCenterAppearance(),migrated.appearance)
        assertEquals(HomeProfile("Reading",listOf(action),ProfileIcon.POWER),migrated.profiles.single())
        val profile=migrated.profiles.single().copy(materialIcon="nightlight",iconColor=0xffffd47b.toInt())
        val custom=migrated.copy(profiles=listOf(profile),quickActions=listOf(QuickAction.LAYOUTS,QuickAction.APPEARANCE),
            appearance=ControlCenterAppearance(radius=9,opacity=75,accent=0xff66c0ba.toInt()))
        assertEquals(custom,SmartHomeConfig.decode(custom.encode()))
        assertEquals(listOf(QuickAction.APPEARANCE),QuickAction.decode(org.json.JSONArray(listOf("APPEARANCE","APPEARANCE","UNKNOWN"))))
        assertTrue(QuickAction.decode(org.json.JSONArray()).isEmpty())
        assertFalse(QuickAction.RESTART_SHIELD.availableOn("Google"))
        assertTrue(QuickAction.RESTART_SHIELD.availableOn("NVIDIA"))
    }
    @Test fun quickActionEditsApplyStableIdentityToNewestList() {
        val latest=QuickAction.defaults.toMutableList().apply { add(0,removeAt(lastIndex)) }
        val moved=QuickActionEdit.move(latest,QuickAction.DEVICE_STATUS,1)
        assertEquals(latest.indexOf(QuickAction.DEVICE_STATUS)+1,moved.indexOf(QuickAction.DEVICE_STATUS))
        val changed=QuickActionEdit.replace(moved,QuickAction.DEVICE_STATUS,QuickAction.LAYOUTS,"NVIDIA")
        assertEquals(moved.indexOf(QuickAction.DEVICE_STATUS),changed.indexOf(QuickAction.LAYOUTS))
        assertFalse(changed.contains(QuickAction.DEVICE_STATUS))
        assertEquals(changed,QuickActionEdit.replace(changed,QuickAction.LAYOUTS,QuickAction.APPEARANCE,"NVIDIA"))
        assertEquals(changed,QuickActionEdit.replace(changed,QuickAction.DEVICE_STATUS,QuickAction.FOLDERS,"NVIDIA"))
        val hidden=QuickActionEdit.hide(changed,QuickAction.RESTART_SHIELD)
        assertFalse(hidden.contains(QuickAction.RESTART_SHIELD))
        assertEquals(hidden,QuickActionEdit.add(hidden,QuickAction.RESTART_SHIELD,"Google"))
        val added=QuickActionEdit.add(hidden,QuickAction.DEVICE_STATUS,"NVIDIA")
        assertEquals(QuickAction.DEVICE_STATUS,added.last())
        assertEquals(added,QuickActionEdit.add(added,QuickAction.DEVICE_STATUS,"NVIDIA"))
    }
    @Test fun unnamedShortcutGetsNativeFirstActionNameAndNeverOverwritesUserText() {
        val scene=HomeAction(ActionKind.HUE_SCENE,"groups/1",detail="bright",name="Bright")
        val screen=HomeAction(ActionKind.TV_SCREEN_OFF)
        assertEquals("Bright",defaultNameOnFirstAction("",true,true,scene))
        assertEquals("Screen off",defaultNameOnFirstAction("",true,true,screen))
        assertEquals("Scene",defaultNameOnFirstAction("",true,true,scene.copy(name="")))
        assertEquals("My own name",defaultNameOnFirstAction("My own name",true,true,scene))
        assertEquals("Bright",defaultNameOnFirstAction("Bright",true,false,screen))
        assertEquals("",defaultNameOnFirstAction("",true,false,screen))
        assertEquals("",defaultNameOnFirstAction("",false,true,screen))
    }
    @Test fun profileIconsRoundTripWithoutChangingExistingActionsOrOldProfiles() {
        val action=HomeAction(ActionKind.TV_SCREEN_OFF)
        for(icon in ProfileIcon.entries) {
            val profile=HomeProfile("Screen",listOf(action),icon)
            val decoded=SmartHomeConfig.decode(config.copy(profiles=listOf(profile)).encode()).profiles.single()
            assertEquals(profile,decoded)
        }
        assertEquals(ProfileIcon.entries.size,ProfileIcon.entries.map { it.key }.toSet().size)
        assertEquals(ProfileIcon.entries.size,ProfileIcon.entries.map { it.drawable }.toSet().size)
        val old=HomeProfile("Old",listOf(action)).encode().apply { remove("icon") }
        assertEquals(ProfileIcon.STAR,HomeProfile.decode(old).icon)
        old.put("icon","unknown-future-value")
        assertEquals(ProfileIcon.STAR,HomeProfile.decode(old).icon)
        assertEquals(listOf(action),HomeProfile.decode(old).actions)
    }
    @Test fun hueInventoryAndPhysicalPairingArePinnedAndOnDemand() {
        val fake=Fake { call ->
            assertEquals(pin,call.endpoint.pin)
            assertEquals(443,call.endpoint.port)
            when(call.path) {
                "/api/config" -> "{\"name\":\"Test bridge\"}"
                "/api" -> "[{\"success\":{\"username\":\"newtesttoken123\"}}]"
                "/api/testtoken123/groups" -> "{\"1\":{\"name\":\"Living room\",\"type\":\"Room\",\"state\":{\"any_on\":true},\"action\":{\"bri\":123}}}"
                "/api/testtoken123/lights" -> "{\"2\":{\"name\":\"Lamp\",\"state\":{\"on\":false,\"bri\":70}}}"
                "/api/testtoken123/scenes" -> "{\"abc\":{\"group\":\"1\",\"name\":\"Reading\"}}"
                else -> error("Unexpected call")
            }
        }
        val hue=HueClient(fake)
        assertTrue(fake.calls.isEmpty())
        assertEquals("Test bridge",hue.identify(config.hueIp,pin).getString("name"))
        assertEquals("newtesttoken123",hue.pair(config.hueIp,pin))
        val targets=hue.inventory(config).targets
        assertEquals(listOf("groups/1","lights/2"),targets.map { it.id })
        assertEquals("Reading",targets.first().scenes.single().name)
        assertEquals(listOf("GET","POST","GET","GET","GET"),fake.calls.map { it.method })
    }
    @Test fun hueCompactHierarchyUsesActualMembershipAndKeepsUngroupedLights() {
        val fake=Fake { call ->
            when(call.path) {
                "/api/testtoken123/groups" -> """{"1":{"name":"Bedroom","type":"Room","lights":["2","2","3"],"state":{"any_on":true}},
                    "2":{"name":"Bedroom","type":"Zone","lights":["2","4"]},"3":{"name":"Entertainment area","type":"Entertainment","lights":["3"]}}"""
                "/api/testtoken123/lights" -> """{"2":{"name":"Lamp","state":{"on":true,"bri":70}},"3":{"name":"Lamp","state":{"on":false}},
                    "4":{"name":"Desk lamp","state":{"on":true}},"5":{"name":"Spare lamp","state":{"on":false}}}"""
                "/api/testtoken123/scenes" -> """{"reading":{"group":"1","name":"Reading"}}"""
                else -> error("Unexpected call")
            }
        }
        val inventory=HueClient(fake).inventory(config)
        assertEquals(listOf("groups/1"),inventory.rooms.map { it.id })
        assertEquals(setOf("groups/2","groups/3"),inventory.zonesAndGroups.map { it.id }.toSet())
        val room=inventory.rooms.single()
        assertEquals("Bedroom",room.name)
        assertEquals(setOf("lights/2","lights/3"),inventory.members(room).map { it.id }.toSet())
        assertEquals(2,inventory.members(room).size)
        assertEquals(listOf("Reading"),room.scenes.map { it.name })
        assertEquals(setOf("lights/2","lights/4"),inventory.members(inventory.zonesAndGroups.first { it.id=="groups/2" }).map { it.id }.toSet())
        assertEquals(listOf("lights/5"),inventory.otherLights.map { it.id })
        // Profile editing still sees all targets, not only the compact root groups.
        assertEquals(7,inventory.targets.size)
        assertEquals(listOf("GET","GET","GET"),fake.calls.map { it.method })
    }
    @Test fun hueZeroFadeToggleReadsStateAndDirectBrightnessKeepsNativeTransition() {
        var on=true
        val fake=Fake { call ->
            if(call.method=="GET") "{\"state\":{\"any_on\":$on}}"
            else {
                JSONObject(call.body!!).takeIf { it.has("on") }?.let { on=it.getBoolean("on") }
                "[{\"success\":{\"/groups/1/action/on\":$on}}]"
            }
        }
        val hue=HueClient(fake)
        assertEquals("Verified",hue.apply(config,HomeAction(ActionKind.HUE_TOGGLE,"groups/1")))
        assertEquals(listOf("GET","PUT","GET"),fake.calls.map { it.method })
        val body=JSONObject(fake.calls[1].body!!)
        assertFalse(body.getBoolean("on"));assertEquals(0,body.getInt("transitiontime"))
        assertEquals("Accepted · transition requested",hue.apply(config,HomeAction(ActionKind.HUE_BRIGHTNESS,"groups/1",80,20)))
        val brightness=JSONObject(fake.calls.last().body!!)
        assertEquals(80,brightness.getInt("bri"));assertEquals(20,brightness.getInt("transitiontime"))
        assertThrows(IllegalArgumentException::class.java) {
            hue.apply(config,HomeAction(ActionKind.HUE_ON,"groups/../../config"))
        }
    }
    @Test fun profilesScreenOffLastAndNeverOnEarlierFailure() {
        var screen="On"
        val fake=Fake { call ->
            when(call.path) {
                "/6/screenstate" -> if(call.method=="POST") { screen=JSONObject(call.body!!).getString("screenstate"); "{}" } else "{\"screenstate\":\"$screen\"}"
                "/6/audio/volume" -> if(call.method=="POST") "{}" else "{\"current\":10,\"min\":0,\"max\":60,\"muted\":false}"
                else -> error("Unexpected call")
            }
        }
        val actions=listOf(HomeAction(ActionKind.TV_SCREEN_OFF),HomeAction(ActionKind.TV_VOLUME,value=10))
        val results=ProfileRunner(HueClient(fake),PhilipsClient(fake)).run(config,actions)
        assertEquals(listOf(ActionKind.TV_VOLUME,ActionKind.TV_SCREEN_OFF),results.map { it.action.kind })
        assertTrue(results.all { it.message=="Verified" })
        assertEquals("Off",screen)
        var attemptedOff=false
        val failing=Fake { call -> if(call.path=="/6/screenstate") attemptedOff=true;throw IllegalStateException("Unavailable") }
        val failed=ProfileRunner(HueClient(failing),PhilipsClient(failing)).run(config,actions)
        assertFalse(attemptedOff);assertFalse(failed.last().success)
    }
    @Test fun onlyAssignedRemoteSequenceIsConsumed_andWakeRequiresOwnScreenOff() {
        val seq=HotkeySequence();val key=KeyEvent.KEYCODE_F9
        fun event(code:Int,action:Int,repeat:Int=0,enabled:Boolean=true,off:Boolean=false)=seq.accept(code,1,action,repeat,enabled,key,off)
        assertFalse(SafeRemoteKeys.allowed(KeyEvent.KEYCODE_A))
        assertFalse(SafeRemoteKeys.allowed(KeyEvent.KEYCODE_HOME))
        assertEquals(HotkeySequence.Result.PASS,event(key,KeyEvent.ACTION_DOWN,enabled=false))
        assertEquals(HotkeySequence.Result.PASS,event(KeyEvent.KEYCODE_DPAD_DOWN,KeyEvent.ACTION_DOWN))
        assertEquals(HotkeySequence.Result.CONSUME,event(key,KeyEvent.ACTION_DOWN))
        assertEquals(HotkeySequence.Result.CONSUME,event(key,KeyEvent.ACTION_DOWN,repeat=2))
        assertEquals(HotkeySequence.Result.TOGGLE,event(key,KeyEvent.ACTION_UP))
        assertEquals(HotkeySequence.Result.PASS,event(KeyEvent.KEYCODE_A,KeyEvent.ACTION_DOWN,off=true))
        assertEquals(HotkeySequence.Result.CONSUME,event(KeyEvent.KEYCODE_DPAD_CENTER,KeyEvent.ACTION_DOWN,off=true))
        assertEquals(HotkeySequence.Result.WAKE,event(KeyEvent.KEYCODE_DPAD_CENTER,KeyEvent.ACTION_UP,off=true))
    }
    @Test fun wakeTvConfigMigratesUnassignedAndConflictsNeverCapture() {
        val old=SmartHomeConfig.decode(config.encode().apply { remove("wakeTv") })
        assertEquals(WakeTvShortcut(),old.wakeTv)
        val wake=WakeTvShortcut(KeyEvent.KEYCODE_F10,WakeTvGesture.DOUBLE,1500,true)
        val restored=SmartHomeConfig.decode(config.copy(key=KeyEvent.KEYCODE_F9,wakeTv=wake).encode())
        assertEquals(wake,restored.wakeTv)
        assertTrue(wake.validFor(KeyEvent.KEYCODE_F9))
        assertFalse(wake.validFor(KeyEvent.KEYCODE_F10))
        assertTrue(wake.copy(gesture=WakeTvGesture.LONG).validFor(KeyEvent.KEYCODE_F10))
        assertFalse(WakeTvShortcut(KeyEvent.KEYCODE_BACK).validFor(0))
        assertFalse(WakeTvShortcut.decode(JSONObject().put("key",KeyEvent.KEYCODE_F10).put("gesture","UNKNOWN")).validFor(0))
        assertEquals(2000,WakeTvShortcut.decode(wake.encode().put("holdMillis",3000)).holdMillis)
    }

    @Test fun wakeTvLongSharedShortSeparateDoubleAndCancellationAreExclusive() {
        val seq=HotkeySequence();val center=SafeRemoteKeys.SHIELD_NETFLIX;val other=KeyEvent.KEYCODE_F10
        var wake=WakeTvShortcut(center,WakeTvGesture.LONG,700)
        fun event(code:Int,action:Int,time:Long,repeat:Int=0,enabled:Boolean=true,off:Boolean=false,cancel:Boolean=false,device:Int=1,selected:Int=center)=
            seq.accept(code,device,action,repeat,enabled,selected,off,wake,time,cancel,500,300)
        fun down(code:Int,time:Long,off:Boolean=false)=event(code,KeyEvent.ACTION_DOWN,time,off=off)
        fun up(code:Int,time:Long,off:Boolean=false)=event(code,KeyEvent.ACTION_UP,time,off=off)
        assertEquals(HotkeySequence.Result.CONSUME,down(center,1000))
        assertEquals(HotkeySequence.Result.TOGGLE,up(center,1699))
        assertEquals(HotkeySequence.Result.CONSUME,down(center,2000,true))
        assertTrue(seq.fireLongPress(checkNotNull(seq.pendingLongPress()),2700,true,center,wake))
        assertEquals(HotkeySequence.Result.CONSUME,event(center,KeyEvent.ACTION_DOWN,2700,repeat=1,off=true))
        assertEquals(HotkeySequence.Result.CONSUME,event(center,KeyEvent.ACTION_DOWN,2900,repeat=2,off=true))
        assertEquals(HotkeySequence.Result.CONSUME,up(center,3000,true))
        assertEquals(HotkeySequence.Result.PASS,up(center,3001,true))
        assertEquals(HotkeySequence.Result.CONSUME,down(center,4000,true))
        assertEquals(HotkeySequence.Result.WAKE,up(center,4010,true))
        assertEquals(HotkeySequence.Result.CONSUME,down(center,5000))
        assertEquals(HotkeySequence.Result.CANCEL,event(center,KeyEvent.ACTION_UP,6000,cancel=true))
        wake=WakeTvShortcut(other,WakeTvGesture.SHORT)
        assertEquals(HotkeySequence.Result.CONSUME,down(other,7000))
        assertEquals(HotkeySequence.Result.WAKE_TV,up(other,7010))
        down(other,8000);assertEquals(HotkeySequence.Result.CONSUME,up(other,9000))
        wake=wake.copy(gesture=WakeTvGesture.DOUBLE)
        down(other,10000);assertEquals(HotkeySequence.Result.CONSUME,up(other,10040))
        down(other,10340);assertEquals(HotkeySequence.Result.WAKE_TV,up(other,10390))
        down(other,11000);assertEquals(HotkeySequence.Result.CONSUME,up(other,11040))
        down(other,11341);assertEquals(HotkeySequence.Result.CONSUME,up(other,11400))
        down(other,11500);assertEquals(HotkeySequence.Result.CANCEL,event(other,KeyEvent.ACTION_UP,11540,cancel=true))
        down(other,11600);assertEquals(HotkeySequence.Result.CONSUME,up(other,11620))
        seq.reset()
        assertEquals(HotkeySequence.Result.PASS,event(other,KeyEvent.ACTION_DOWN,12000,enabled=false))
        wake=wake.copy(key=center)
        down(center,13000);assertEquals(HotkeySequence.Result.TOGGLE,up(center,13020))
        wake=WakeTvShortcut(other,WakeTvGesture.SHORT)
        assertEquals(HotkeySequence.Result.CONSUME,event(other,KeyEvent.ACTION_DOWN,14000,selected=0))
        assertEquals(HotkeySequence.Result.WAKE_TV,event(other,KeyEvent.ACTION_UP,14010,selected=0))
    }

    @Test fun wakeTvBackIsOnlyCommandUnlessScreenOnExplicitlySelected() {
        val fake=Fake { call ->
            assertEquals("192.168.10.12",call.endpoint.ip);assertEquals(1925,call.endpoint.port);assertNull(call.endpoint.pin)
            when(call.path) {
                "/6/input/key" -> { assertEquals("POST",call.method); val json=JSONObject(call.body!!);assertEquals(1,json.length());assertEquals("Back",json.getString("key"));"{}" }
                "/6/screenstate" -> if(call.method=="POST") {assertEquals("On",JSONObject(call.body!!).getString("screenstate"));"{}"} else """{"screenstate":"On"}"""
                else -> error("Unexpected command")
            }
        }
        assertEquals(WakeTvOutcome.BACK_SENT,PhilipsClient(fake).wakeTv(config))
        assertEquals(listOf("/6/input/key"),fake.calls.map { it.path })
        val on=config.copy(wakeTv=WakeTvShortcut(screenOn=true))
        assertEquals(WakeTvOutcome.SCREEN_ON_VERIFIED,PhilipsClient(fake).wakeTv(on))
        assertEquals(listOf("POST /6/input/key","POST /6/screenstate","GET /6/screenstate"),fake.calls.drop(1).map { "${it.method} ${it.path}" })
        assertTrue(runCatching { PhilipsClient(fake).wakeTv(config.copy(tvIp="")) }.isFailure)
        assertEquals(4,fake.calls.size)
        val fail=Fake { error("Refused") }
        assertTrue(runCatching { PhilipsClient(fail).wakeTv(on) }.isFailure)
        assertEquals(listOf("/6/input/key"),fail.calls.map { it.path })
        val partial=Fake { if(it.path=="/6/input/key") "{}" else error("Screen On failed") }
        assertEquals(WakeTvOutcome.SCREEN_ON_UNCONFIRMED,PhilipsClient(partial).wakeTv(on))
        assertEquals(listOf("/6/input/key","/6/screenstate"),partial.calls.map { it.path })
    }

    @Test fun soundbarLocalSessionPinnedReadbackAndNoReplayOnDenial() {
        val cfg=config.copy(soundbarIp="192.168.10.13",soundbarPin=pin)
        var volume=8
        val fake=Fake { call ->
            assertEquals(pin,call.endpoint.pin);assertEquals(1516,call.endpoint.port);assertEquals("/",call.path)
            val body=JSONObject(call.body!!)
            val method=body.getString("method")
            if(method=="createAccessToken") { assertFalse(body.has("params"));"{\"result\":{\"AccessToken\":\"session-test\"}}" }
            else {
                assertEquals("session-test",body.getJSONObject("params").getString("AccessToken"))
                when(method) {
                    "getIdentifier" -> "{\"result\":{\"identifier\":\"22_AV_HW-Q930F\"}}"
                    "powerControl" -> "{\"result\":{\"power\":\"powerOn\"}}"
                    "getVolume" -> "{\"result\":{\"volume\":\"$volume\"}}"
                    "getMute" -> "{\"result\":{\"mute\":false}}"
                    "inputSelectControl" -> "{\"result\":{\"inputSource\":\"HDMI_IN1\"}}"
                    "soundModeControl" -> "{\"result\":{\"soundMode\":\"STANDARD\"}}"
                    "getCodec" -> "{\"result\":{\"codec\":\"PCM\"}}"
                    "volumeControl" -> { volume=body.getJSONObject("params").getInt("volume");"{\"result\":{\"success\":true}}" }
                    "muteControl" -> "{\"code\":-32700,\"message\":\"Parse error\"}"
                    else -> error("Unexpected protocol method $method")
                }
            }
        }
        val client=SoundbarClient(fake)
        assertEquals("22_AV_HW-Q930F",client.identify(cfg))
        val before=client.snapshot(cfg)
        assertEquals(8,before.volume);assertEquals("STANDARD",before.mode);assertEquals("PCM",before.codec)
        assertEquals("Verified",client.apply(cfg,HomeAction(ActionKind.SOUNDBAR_VOLUME,value=9)))
        assertTrue(runCatching { client.apply(cfg,HomeAction(ActionKind.SOUNDBAR_MUTE)) }.isFailure)
        assertEquals(1,fake.calls.count { JSONObject(it.body!!).optString("method")=="muteControl" })
        assertEquals(1,fake.calls.count { JSONObject(it.body!!).optString("method")=="createAccessToken" })
        assertFalse(cfg.encode().has("AccessToken"))
    }
    @Test fun nextSoundModeReadsActualModeEachTimeAndNeverWritesUnknownMode() {
        val cfg=config.copy(soundbarIp="192.168.10.13",soundbarPin=pin)
        var actual="STANDARD"
        var allowChange=true
        val commands=mutableListOf<String>()
        val fake=Fake { request ->
            val body=JSONObject(request.body!!)
            when(body.getString("method")) {
                "createAccessToken" -> """{"result":{"AccessToken":"session-test"}}"""
                "soundModeControl" -> {
                    val args=body.getJSONObject("params")
                    assertEquals("session-test",args.getString("AccessToken"))
                    if(args.has("soundMode")) {
                        val mode=args.getString("soundMode");commands.add("write:$mode")
                        if(allowChange) actual=mode
                        """{"result":{"success":true}}"""
                    } else {
                        commands.add("read:$actual")
                        obj("result" to obj("soundMode" to actual)).toString()
                    }
                }
                else -> error("Unexpected soundbar RPC")
            }
        }
        val client=SoundbarClient(fake)
        val action=HomeAction(ActionKind.SOUNDBAR_NEXT_MODE)
        for(next in listOf("SURROUND","ADAPTIVE","GAME","STANDARD")) assertEquals("Verified · $next",client.apply(cfg,action))
        assertEquals(listOf(
            "read:STANDARD","write:SURROUND","read:SURROUND",
            "read:SURROUND","write:ADAPTIVE","read:ADAPTIVE",
            "read:ADAPTIVE","write:GAME","read:GAME",
            "read:GAME","write:STANDARD","read:STANDARD"),commands)
        // A remote outside Luncher changes the mode; next activation must start from that.
        actual="ADAPTIVE";assertEquals("Verified · GAME",client.apply(cfg,action))
        actual="UNKNOWN";val before=commands.size
        assertThrows(IllegalArgumentException::class.java) { client.apply(cfg,action) }
        assertEquals(listOf("read:UNKNOWN"),commands.drop(before))
        actual="STANDARD";allowChange=false
        assertEquals("Accepted · sound mode not confirmed",client.apply(cfg,action))
        assertEquals("STANDARD",actual)
        assertEquals(action,HomeAction.decode(action.encode()))
        assertEquals("Next sound mode",action.defaultProfileName())
    }
    @Test fun soundModeLatestSelectionVerifiesDelayedReadbackWithoutReplayingOrStaleNotice() {
        val cfg=config.copy(soundbarIp="192.168.10.13",soundbarPin=pin)
        var generation=1
        var actual="STANDARD"
        var expected="STANDARD"
        var reads=0
        var settleAfter=2
        var reject=false
        val writes=mutableListOf<String>()
        val waits=mutableListOf<Long>()
        val fake=Fake { request ->
            val body=JSONObject(request.body!!)
            when(body.getString("method")) {
                "createAccessToken" -> """{"result":{"AccessToken":"session-test"}}"""
                "soundModeControl" -> {
                    val args=body.getJSONObject("params")
                    if(args.has("soundMode")) {
                        expected=args.getString("soundMode");writes.add(expected);reads=0
                        if(expected=="SURROUND") generation=2
                        if(reject) """{"result":{"success":false}}""" else """{"result":{"success":true}}"""
                    } else {
                        reads++
                        if(reads>=settleAfter) actual=expected
                        obj("result" to obj("soundMode" to actual)).toString()
                    }
                }
                else -> error("Unexpected soundbar RPC")
            }
        }
        val client=SoundbarClient(fake) { waits.add(it) }
        fun command(mode:String,id:Int)=client.applyMode(cfg,HomeAction(ActionKind.SOUNDBAR_MODE,detail=mode)) { generation==id }
        val stale=command("SURROUND",1)
        assertEquals("Accepted · superseded",stale.message);assertEquals(0,reads)
        assertEquals("Accepted · superseded",command("STANDARD",1).message)
        assertEquals(listOf("SURROUND"),writes)
        val latest=command("ADAPTIVE",2)
        assertEquals("Verified · ADAPTIVE",latest.message);assertEquals("ADAPTIVE",latest.actual)
        assertEquals(2,reads);assertEquals(listOf(120L),waits)
        generation=3;settleAfter=8
        val mismatch=command("GAME",3)
        assertEquals("Accepted · sound mode not confirmed",mismatch.message);assertEquals("ADAPTIVE",mismatch.actual)
        assertEquals(3,reads);assertEquals(listOf("SURROUND","ADAPTIVE","GAME"),writes)
        generation=4;reject=true
        assertTrue(runCatching { command("STANDARD",4) }.isFailure)
        assertEquals(1,writes.count { it=="STANDARD" })
    }
    @Test fun philipsAmbilightMenuUsesDynamicContextsAndAvailableValuesOnly() {
        var brightness=5
        var selected=601
        var huePower="Off"
        val fake=Fake { call ->
            when(call.path) {
                "/6/menuitems/settings/structure" -> """{"children":[
                    {"node_id":901,"context":"ambilight_style","type":"MENU_NODE"},
                    {"node_id":942,"context":"ambilight_brightness","type":"SLIDER_NODE","data":{"slider_data":{"min":0,"max":10,"step_size":1}}},
                    {"node_id":943,"context":"ambilight_saturation","type":"SLIDER_NODE","data":{"slider_data":{"min":-2,"max":2,"step_size":1}}},
                    {"node_id":960,"context":"ambilight_follow_video","type":"LIST_NODE","data":{"enums":[{"enum_id":601,"string_id":"MLM_PHM_KEY_MAIN_AMBILIGHT_STANDARD"},{"enum_id":602,"string_id":"MLM_PHM_KEY_MAIN_AMBILIGHT_NATURAL"},{"enum_id":603,"string_id":"MLM_PHM_KEY_MAIN_AMBILIGHT_VIVID"}]}},
                    {"node_id":990,"context":"ambilight_wall_color","type":"LIST_NODE"}
                ]}"""
                "/6/menuitems/settings/current" -> {
                    val requested=JSONObject(call.body!!).getJSONArray("nodes")
                    val values=(0 until requested.length()).map { requested.getJSONObject(it).getInt("nodeid") }.map { id ->
                        val data=when(id) {
                            901->obj("activenode_id" to 960)
                            942->obj("value" to brightness)
                            943->obj("value" to 0)
                            960->obj("selected_item" to selected,"enum_values" to org.json.JSONArray(listOf(
                                obj("enum_id" to 601,"controllable" to true,"available" to true,"string_id" to "MLM_PHM_KEY_MAIN_AMBILIGHT_STANDARD"),
                                obj("enum_id" to 602,"controllable" to true,"available" to true,"string_id" to "MLM_PHM_KEY_MAIN_AMBILIGHT_NATURAL"),
                                obj("enum_id" to 603,"controllable" to false,"available" to true,"string_id" to "MLM_PHM_KEY_MAIN_AMBILIGHT_VIVID")
                            )))
                            else->error("Unexpected context node $id")
                        }
                        obj("value" to obj("Nodeid" to id,"Controllable" to (id!=943),"Available" to true,"data" to data))
                    }
                    obj("values" to org.json.JSONArray(values)).toString()
                }
                "/6/menuitems/settings/update" -> {
                    val item=JSONObject(call.body!!).getJSONArray("values").getJSONObject(0).getJSONObject("value")
                    when(item.getInt("Nodeid")) {
                        942->brightness=item.getJSONObject("data").getInt("value")
                        960->selected=item.getJSONObject("data").getInt("selected_item")
                        else->error("Unexpected write")
                    }
                    "{}"
                }
                "/6/HueLamp/power" -> if(call.method=="POST") { huePower=JSONObject(call.body!!).getString("power");"{}" } else obj("power" to huePower).toString()
                else->error("Unexpected TV endpoint")
            }
        }
        val menu=PhilipsAmbilightMenu(fake)
        val controls=menu.controls(config)
        assertEquals(listOf("ambilight_brightness","ambilight_follow_video"),controls.map { it.context })
        assertEquals(listOf("Standard","Natural"),controls.last().choices.map { it.title })
        assertTrue(controls.last().active)
        assertEquals("Verified · TV menu value",menu.apply(config,HomeAction(ActionKind.TV_AMBILIGHT_MENU,"ambilight_brightness",7)))
        assertEquals(7,brightness)
        assertEquals("Verified · TV menu value",menu.apply(config,HomeAction(ActionKind.TV_AMBILIGHT_MENU,"ambilight_follow_video",detail="MLM_PHM_KEY_MAIN_AMBILIGHT_NATURAL")))
        assertEquals(602,selected)
        assertTrue(runCatching { menu.apply(config,HomeAction(ActionKind.TV_AMBILIGHT_MENU,"ambilight_follow_video",detail="MLM_PHM_KEY_MAIN_AMBILIGHT_VIVID")) }.isFailure)
        assertEquals("Verified",PhilipsClient(fake).apply(config,HomeAction(ActionKind.TV_AMBILIGHT_HUE_ON)))
        assertEquals("On",huePower)
        assertFalse(fake.calls.any { it.path.contains("sources") })
    }
}
