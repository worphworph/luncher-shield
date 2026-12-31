package com.luncher.launcher.settings

import org.junit.Assert.*
import org.junit.Test
import com.luncher.launcher.settings.CachedStopBatch.Command
import com.luncher.launcher.settings.CachedStopBatch.Outcome
import com.luncher.launcher.settings.CachedStopBatch.Snapshot

class CachedStopBatchTest {
    private fun snapshot(vararg groups:Pair<String,Set<Int>>,cached:Set<String> = groups.map { it.first }.toSet()) =
        Snapshot(groups.toMap(),cached)

    @Test fun oneBatchContinuesAfterFailureAndRechecksEachApprovedPid() {
        val a="com.example.aurora"
        val b="com.example.fluffy"
        val c="com.example.changed"
        val d="com.example.stale"
        val e="com.example.ended"
        val approved=linkedMapOf(a to setOf(101),b to setOf(102),c to setOf(103),d to setOf(104),e to setOf(105))
        val initial=snapshot(a to setOf(101),b to setOf(102),c to setOf(103),d to setOf(999))
        val calls=mutableListOf<String>()
        var initialReads=0
        val result=CachedStopBatch.run(approved,{ initialReads++;initial },{true}) { name,pids ->
            val before=if(name==c) snapshot(c to setOf(103),cached=emptySet()) else initial
            val after=if(name==a) before else snapshot(a to setOf(101),c to setOf(103),d to setOf(999))
            var read=0
            CachedStopBatch.stopOne(name,pids,{if(read++==0) before else after}) {
                calls.add(name)
                if(name==a) Command.FAILED else Command.COMPLETED
            }
        }
        assertEquals(1,initialReads)
        assertEquals(listOf(a,b),calls)
        assertEquals(Outcome.FAILED,result[a])
        assertEquals(Outcome.STOPPED,result[b])
        assertEquals(Outcome.NO_LONGER_ELIGIBLE,result[c])
        assertEquals(Outcome.CHANGED,result[d])
        assertEquals(Outcome.ALREADY_STOPPED,result[e])
    }

    @Test fun protectedAppsAndUnavailableInitialEvidenceNeverInvokeStop() {
        val own="com.luncher.launcher.shield"
        val input="org.special.input"
        val vpn="org.special.tunnel"
        val home="org.special.home"
        val protected=listOf(own,input,vpn,home,"com.termux","com.termux.api","org.tvbridge.browser","moe.shizuku.privileged.api")
        val approved=protected.mapIndexed { idx,name -> name to setOf(idx+1) }.toMap()
        val initial=Snapshot(approved,approved.keys)
        val result=CachedStopBatch.run(approved,{initial},{name ->
            ProcessManagement.playbackState(true,true,name,own,input,vpn,name==home).eligible
        }) { _,_ -> error("Protected app must not be stopped") }
        assertTrue(result.values.all { it==Outcome.NO_LONGER_ELIGIBLE })
        assertTrue(CachedStopBatch.run(approved,{null},{true}) { _,_ -> error("No fresh snapshot") }
            .values.all { it==Outcome.UNAVAILABLE })
    }

    @Test fun outcomeUsesVerifiedReadbackAndNeverRetriesUncertainCommand() {
        val pkg="com.example.app"
        val before=snapshot(pkg to setOf(19,20))
        fun attempt(command:Command,after:Snapshot?):Outcome {
            var reads=0
            var stops=0
            val result=CachedStopBatch.stopOne(pkg,setOf(19,20),{if(reads++==0) before else after}) {
                stops++; command
            }
            assertEquals(1,stops)
            return result
        }
        val gone=snapshot("system" to setOf(1),cached=emptySet())
        val restarted=snapshot(pkg to setOf(21))
        assertEquals(Outcome.STOPPED,attempt(Command.COMPLETED,gone))
        assertEquals(Outcome.RESTARTED,attempt(Command.COMPLETED,restarted))
        assertEquals(Outcome.FAILED,attempt(Command.COMPLETED,before))
        assertEquals(Outcome.FAILED,attempt(Command.FAILED,before))
        assertEquals(Outcome.UNAVAILABLE,attempt(Command.UNAVAILABLE,before))
        assertEquals(Outcome.UNAVAILABLE,attempt(Command.COMPLETED,null))
        assertEquals(Outcome.UNCONFIRMED_GONE,attempt(Command.FAILED,gone))
        assertEquals(Outcome.UNCONFIRMED_GONE,attempt(Command.UNAVAILABLE,gone))
        assertEquals(Outcome.UNCONFIRMED_CHANGED,attempt(Command.UNAVAILABLE,restarted))
        assertEquals(Outcome.CHANGED,CachedStopBatch.stopOne(pkg,setOf(18),{before}) { error("Stale PID") })
        assertEquals(Outcome.NO_LONGER_ELIGIBLE,CachedStopBatch.stopOne(pkg,setOf(19,20),{before.copy(cached=emptySet())}) { error("Active") })
        assertEquals(Outcome.UNAVAILABLE,CachedStopBatch.stopOne(pkg,emptySet(),{before}) { error("No approved PID") })
    }

    @Test fun vpnReconnectingAfterSelectionNeverDispatchesForceStop() {
        val pkg="com.vpn.free.hotspot.secure.vpnify"
        val before=snapshot(pkg to setOf(41))
        fun check(observed:DeviceVpnStatus.Observation?)=CachedStopBatch.stopOne(
            pkg,setOf(41),{before},
            stillEligible={DeviceVpnStatus.safeToStopConfiguredVpn(observed)}
        ) { error("Do not stop a connecting, active, split or unknown VPN") }
        assertEquals(Outcome.NO_LONGER_ELIGIBLE,check(null))
        assertEquals(Outcome.NO_LONGER_ELIGIBLE,check(DeviceVpnStatus.Observation(DeviceVpnStatus.State.ACTIVE)))
        assertEquals(Outcome.NO_LONGER_ELIGIBLE,check(DeviceVpnStatus.Observation(DeviceVpnStatus.State.SPLIT)))
        var reads=0
        val gone=snapshot("system" to setOf(1),cached=emptySet())
        assertEquals(Outcome.STOPPED,CachedStopBatch.stopOne(pkg,setOf(41),{if(reads++==0) before else gone},
            stillEligible={DeviceVpnStatus.safeToStopConfiguredVpn(DeviceVpnStatus.Observation(DeviceVpnStatus.State.INACTIVE))}) {
            Command.COMPLETED
        })
    }
    @Test fun strictMeminfoSnapshotGroupsSubprocessesAndRejectsIncompleteOrDuplicateRows() {
        val dump="""
            Total PSS by process:
              20,000K: com.example.aurora (pid 5792 / state 19 oom 935)
              8,000K: com.example.aurora:worker (pid 5793 / state 18 oom 920)
              20,000K: com.example.fluffy (pid 6783 / state 19 oom 935)
              5,000K: com.example.fluffy:provider (pid 6784 / state 5 oom 200)
              1,000K: system (pid 1)
            Total PSS by OOM adjustment:
        """.trimIndent()
        val result=checkNotNull(AdvancedDiagnostics.parseCachedStopSnapshot(dump))
        assertEquals(setOf(5792,5793),result.pids["com.example.aurora"])
        assertEquals(setOf(6783,6784),result.pids["com.example.fluffy"])
        assertEquals(setOf("com.example.aurora"),result.cached)
        assertNull(AdvancedDiagnostics.parseCachedStopSnapshot(dump.substringBefore("Total PSS by OOM adjustment:")))
        assertNull(AdvancedDiagnostics.parseCachedStopSnapshot(dump.replace("pid 6783","pid 5792")))
        assertNull(AdvancedDiagnostics.parseCachedStopSnapshot(dump.replace("20,000K: com.example.fluffy", "malformed com.example.fluffy")))
    }
}
