package com.luncher.launcher.settings.smarthome

import android.view.KeyEvent
import org.junit.Assert.*
import org.junit.Test

class WakeTvThresholdTest {
    private val key=SafeRemoteKeys.SHIELD_NETFLIX
    private val wake=WakeTvShortcut(key,WakeTvGesture.LONG,1500)
    private fun event(seq:HotkeySequence,action:Int,time:Long,repeat:Int=0,canceled:Boolean=false,off:Boolean=false)=
        seq.accept(key,1,action,repeat,true,key,off,wake,time,canceled)

    @Test fun firesAtThresholdWithoutRepeatAndConsumesRestOfHold() {
        val seq=HotkeySequence()
        assertEquals(HotkeySequence.Result.CONSUME,event(seq,KeyEvent.ACTION_DOWN,1000))
        val ticket=checkNotNull(seq.pendingLongPress())
        assertEquals(2500L,ticket.deadline)
        assertFalse(seq.fireLongPress(ticket,2499,true,key,wake))
        assertTrue(seq.fireLongPress(ticket,2500,true,key,wake))
        assertNull(seq.pendingLongPress())
        assertFalse(seq.fireLongPress(ticket,2501,true,key,wake))
        assertEquals(HotkeySequence.Result.CONSUME,event(seq,KeyEvent.ACTION_DOWN,2600,repeat=1))
        assertEquals(HotkeySequence.Result.CONSUME,event(seq,KeyEvent.ACTION_UP,3000))
        assertFalse(seq.fireLongPress(ticket,3000,true,key,wake))
    }

    @Test fun shortReleasePreservesCenterAndScreenWakeAndNeverRunsLateTimer() {
        val seq=HotkeySequence()
        event(seq,KeyEvent.ACTION_DOWN,1000)
        val ticket=checkNotNull(seq.pendingLongPress())
        assertEquals(HotkeySequence.Result.TOGGLE,event(seq,KeyEvent.ACTION_UP,2499))
        assertFalse(seq.fireLongPress(ticket,2500,true,key,wake))
        event(seq,KeyEvent.ACTION_DOWN,3000,off=true)
        assertEquals(HotkeySequence.Result.WAKE,event(seq,KeyEvent.ACTION_UP,3100,off=true))
        // If an overloaded main looper misses the timer and UP arrives first,
        // never turn a long hold into a late wake or the short Center action.
        event(seq,KeyEvent.ACTION_DOWN,4000)
        val overdue=checkNotNull(seq.pendingLongPress())
        assertEquals(HotkeySequence.Result.CONSUME,event(seq,KeyEvent.ACTION_UP,5600))
        assertFalse(seq.fireLongPress(overdue,5601,true,key,wake))
    }

    @Test fun resetCaptureDisableCanceledAndStaleTokenCannotFire() {
        val seq=HotkeySequence()
        event(seq,KeyEvent.ACTION_DOWN,1000)
        val first=checkNotNull(seq.pendingLongPress())
        seq.reset()
        assertFalse(seq.fireLongPress(first,2500,true,key,wake))
        assertEquals(HotkeySequence.Result.CONSUME,event(seq,KeyEvent.ACTION_UP,2501))
        event(seq,KeyEvent.ACTION_DOWN,3000)
        val next=checkNotNull(seq.pendingLongPress())
        assertNotEquals(first,next)
        assertFalse(seq.fireLongPress(first,4500,true,key,wake))
        assertFalse(seq.fireLongPress(next,4500,false,key,wake))
        assertFalse(seq.fireLongPress(next,4500,true,key,wake.copy(holdMillis=2000)))
        assertEquals(HotkeySequence.Result.CANCEL,event(seq,KeyEvent.ACTION_UP,4501,canceled=true))
        assertFalse(seq.fireLongPress(next,4502,true,key,wake))
        assertNull(seq.pendingLongPress())
    }
}
