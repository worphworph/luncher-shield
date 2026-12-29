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
    @Test fun hueToggleReadsStateAndFadeUsesTransitionAcknowledgement() {
        val fake=Fake { call -> if(call.method=="GET") "{\"state\":{\"any_on\":true}}" else
            "[{\"success\":{\"/groups/1/action/on\":false}}]" }
        assertEquals("Accepted · transition requested",HueClient(fake).apply(config,HomeAction(ActionKind.HUE_TOGGLE,"groups/1",fade=20)))
        assertEquals(listOf("GET","PUT"),fake.calls.map { it.method })
        val body=JSONObject(fake.calls.last().body!!)
        assertFalse(body.getBoolean("on"));assertEquals(20,body.getInt("transitiontime"))
        assertThrows(IllegalArgumentException::class.java) {
            HueClient(fake).apply(config,HomeAction(ActionKind.HUE_ON,"groups/../../config"))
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
}
