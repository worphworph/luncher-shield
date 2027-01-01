package com.luncher.launcher.settings

import android.content.ComponentName
import android.content.Context
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import rikka.shizuku.Shizuku
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

/** Created only on API 26+. The manager/server are user-controlled; our worker is non-daemon,
 * bound only for one explicit read/action and removed in finally or when the page stops. */
internal class DeviceShizukuClient(context:Context,private val changed:()->Unit) {
    enum class Status { OFFLINE, UNSUPPORTED, NEED_PERMISSION, AUTHORIZED }
    private val appContext=context.applicationContext
    private val main=Handler(Looper.getMainLooper())
    private val active=AtomicReference<Session?>()
    private val permissionListener=Shizuku.OnRequestPermissionResultListener { requestCode,_ ->
        if(requestCode==REQUEST) main.post { changed() }
    }
    private val receivedListener=Shizuku.OnBinderReceivedListener { main.post { changed() } }
    private val deadListener=Shizuku.OnBinderDeadListener { main.post { changed() } }
    private var listening=false

    fun start() {
        if(listening) return
        listening=true
        diagnosticOrNull("Shizuku listeners") {
            Shizuku.addRequestPermissionResultListener(permissionListener)
            Shizuku.addBinderReceivedListener(receivedListener)
            Shizuku.addBinderDeadListener(deadListener)
        }
    }

    fun stop() {
        cancel()
        if(!listening) return
        listening=false
        runCatching { Shizuku.removeRequestPermissionResultListener(permissionListener) }
        runCatching { Shizuku.removeBinderReceivedListener(receivedListener) }
        runCatching { Shizuku.removeBinderDeadListener(deadListener) }
    }

    fun cancel() { active.getAndSet(null)?.close() }

    fun status():Status=diagnosticOrNull("Shizuku status") {
        if(!Shizuku.pingBinder()) Status.OFFLINE
        else if(Shizuku.isPreV11() || Shizuku.getVersion()<13 || Shizuku.getUid()!=2000) Status.UNSUPPORTED
        else if(Shizuku.checkSelfPermission()==PackageManager.PERMISSION_GRANTED) Status.AUTHORIZED
        else Status.NEED_PERMISSION
    } ?: Status.OFFLINE

    /** Only called from the explicit Authorize Shizuku button. */
    fun requestPermission():Boolean {
        if(status()!=Status.NEED_PERMISSION) return false
        return diagnosticOrNull("request Shizuku permission") {
            if(Shizuku.shouldShowRequestPermissionRationale()) false
            else { Shizuku.requestPermission(REQUEST); true }
        }==true
    }

    fun read(includeCpu:Boolean=false):AdvancedDiagnostics.Result?=call { decode(it.readDiagnostics(includeCpu)) }
    fun readPssOnly():List<AdvancedDiagnostics.Row>?=call {
        val result=it.readPssOnly()
        val names=result.getStringArrayList("groups") ?: return@call null
        val pss=result.getLongArray("pss") ?: return@call null
        if(names.size!=pss.size || pss.any { it<0L }) return@call null
        names.zip(pss.asList()).map { (name,bytes) -> AdvancedDiagnostics.Row(name,bytes) }
    }
    fun inventory():List<DeviceInventory.Package>?=call { decodeInventory(it.readInventory()) }
    fun forceStop(packageName:String):Boolean?=call { it.forceStopPackage(packageName) }
    fun uninstallTilePackage(packageName:String,expectedUid:Int):String?=call { it.uninstallTilePackage(packageName,expectedUid) }

    data class StopBatchResult(val outcomes:Map<String,CachedStopBatch.Outcome>,val after:AdvancedDiagnostics.Result?)

    /** One authorized, non-daemon Shizuku binding for the entire confirmed selection.
     * The shell service revalidates and verifies each package separately. */
    fun stopCachedBatch(approved:Map<String,Set<Int>>,eligible:(String)->Boolean,requiresVpnGuard:(String)->Boolean):StopBatchResult =
        call { binder ->
            fun ready()=active.get()?.let { !it.closed.get() && it.service.get()===binder }==true &&
                !Thread.currentThread().isInterrupted && status()==Status.AUTHORIZED
            val outcomes=CachedStopBatch.run(approved,
                read={ if(ready()) diagnosticOrNull("cached batch snapshot") { decodeCachedStopSnapshot(binder.readCachedStopSnapshot()) } else null },
                eligible={ name -> runCatching { eligible(name) }.getOrDefault(false) },
                stop={ name,pids ->
                    if(!ready()) CachedStopBatch.Outcome.UNAVAILABLE
                    else CachedStopBatch.Outcome.decode(diagnosticOrNull("cached batch stop") {
                        binder.stopCachedPackageWithVpnGuard(name,pids.toIntArray(),runCatching { requiresVpnGuard(name) }.getOrDefault(true))
                    })
                })
            val after=if(ready()) diagnosticOrNull("cached batch refresh") { decode(binder.readDiagnostics(true)) } else null
            StopBatchResult(outcomes,after)
        } ?: StopBatchResult(approved.mapValues { CachedStopBatch.Outcome.UNAVAILABLE },null)

    fun movePackage(packageName:String,target:String):Bundle?=call { it.movePackage(packageName,target) }
    fun rebootShield():Boolean?=call { it.rebootShield() }

    private fun <T> call(action:(IShieldDiagnosticsService)->T):T? {
        if(status()!=Status.AUTHORIZED || Thread.currentThread().isInterrupted) return null
        val session=Session()
        active.getAndSet(session)?.close()
        try {
            session.bind()
            if(!session.ready.await(7,TimeUnit.SECONDS) || session.closed.get() || Thread.currentThread().isInterrupted) return null
            val binder=session.service.get() ?: return null
            if(status()!=Status.AUTHORIZED) return null
            return action(binder)
        } catch(_:InterruptedException) {
            Thread.currentThread().interrupt(); return null
        } catch(error:Exception) {
            reportDiagnosticFailure("Shizuku request",error); return null
        } finally {
            active.compareAndSet(session,null)
            session.close()
        }
    }

    private inner class Session:ServiceConnection {
        val closed=AtomicBoolean(false)
        val ready=CountDownLatch(1)
        val service=AtomicReference<IShieldDiagnosticsService?>()
        private var bound=false // main-thread only
        private val args=Shizuku.UserServiceArgs(ComponentName(appContext.packageName,ShieldDiagnosticsUserService::class.java.name))
            .daemon(false).processNameSuffix("shield_diagnostics").tag("shield-diagnostics").version(7)

        fun bind() { main.post {
            if(closed.get() || status()!=Status.AUTHORIZED) { ready.countDown(); return@post }
            try {
                bound=true
                Shizuku.bindUserService(args,this)
            } catch(error:Exception) {
                reportDiagnosticFailure("Shizuku bind",error)
                ready.countDown()
            }
        } }

        override fun onServiceConnected(name:ComponentName,binder:IBinder) {
            if(!closed.get()) service.set(IShieldDiagnosticsService.Stub.asInterface(binder))
            ready.countDown()
        }
        override fun onServiceDisconnected(name:ComponentName) {
            service.set(null)
            ready.countDown()
        }
        fun close() {
            if(!closed.compareAndSet(false,true)) return
            ready.countDown()
            service.set(null)
            main.post {
                if(bound) {
                    bound=false
                    diagnosticOrNull("Shizuku unbind") { Shizuku.unbindUserService(args,this,true) }
                }
            }
        }
    }

    companion object {
        private const val REQUEST=1443
        internal fun decodeCachedStopSnapshot(bundle:Bundle):CachedStopBatch.Snapshot? {
            if(!bundle.getBoolean("ok")) return null
            val groups=bundle.getStringArrayList("groups") ?: return null
            val pids=bundle.getIntArray("pids") ?: return null
            val cached=bundle.getStringArrayList("cached") ?: return null
            if(groups.isEmpty() || groups.size>4096 || groups.size!=pids.size ||
                pids.any { it<=0 } || pids.distinct().size!=pids.size || cached.any { it !in groups }) return null
            val grouped=groups.zip(pids.asList()).groupBy({it.first},{it.second}).mapValues { it.value.toSet() }
            return CachedStopBatch.Snapshot(grouped,cached.toSet())
        }
        internal fun decodeInventory(bundle:Bundle):List<DeviceInventory.Package>? {
            if(!bundle.getBoolean("ok")) return null
            val names=bundle.getStringArrayList("names") ?: return null
            val uids=bundle.getIntArray("uids") ?: return null
            val system=bundle.getIntArray("system") ?: return null
            val enabled=bundle.getIntArray("enabled") ?: return null
            val volumes=bundle.getStringArrayList("volumes") ?: return null
            if(names.size>4096 || listOf(uids.size,system.size,enabled.size,volumes.size).any { it!=names.size }) return null
            fun flag(value:Int)=when(value) { 0->false;1->true;else->null }
            return names.mapIndexed { i,name -> DeviceInventory.Package(name,uids[i].takeIf { it>=0 },flag(system[i]),flag(enabled[i]),volumes[i].takeIf { it.isNotEmpty() }) }
        }
        /** A typed, bounded bundle from our own service. No raw command output or arbitrary commands cross IPC. */
        internal fun decode(bundle:Bundle):AdvancedDiagnostics.Result? {
            if(!bundle.getBoolean("ok")) return null
            val names=bundle.getStringArrayList("groups")
            val values=bundle.getLongArray("pss")
            val rows=if(names!=null && values!=null && names.size==values.size && names.size<=4096)
                names.mapIndexedNotNull { index,name -> values[index].takeIf { it>0L }?.let { AdvancedDiagnostics.Row(name,it) } }
                    .takeIf { it.isNotEmpty() } else null
            fun temp(key:String)=if(bundle.containsKey(key)) bundle.getFloat(key).takeIf { it.isFinite() && it>0 && it<150 } else null
            val cpu=temp("cpu"); val gpu=temp("gpu")
            val fan=if(bundle.containsKey("fan")) bundle.getLong("fan").takeIf { it>=0 } else null
            val temps=if(cpu!=null || gpu!=null || fan!=null) AdvancedDiagnostics.Temperatures(cpu,gpu,fan) else null
            val cached=bundle.getStringArrayList("cached").orEmpty().toSet()
            val pids=bundle.getIntArray("pids")
            val processNames=bundle.getStringArrayList("processNames")
            val processBytes=bundle.getLongArray("processBytes")
            val states=bundle.getIntArray("states")
            val oom=bundle.getIntArray("oom")
            val cpuSamples=bundle.getFloatArray("cpuSamples")
            val samples=if(pids!=null && processNames!=null && processBytes!=null && states!=null && oom!=null && cpuSamples!=null &&
                pids.size<=4096 && listOf(processNames.size,processBytes.size,states.size,oom.size,cpuSamples.size).all { it==pids.size }) pids.indices.mapNotNull { i ->
                    if(pids[i]<=0 || processBytes[i]<=0) null else AdvancedDiagnostics.ProcessSample(pids[i],processNames[i],processBytes[i],
                        states[i].takeIf { it>=0 },oom[i].takeIf { it!=Int.MIN_VALUE },cpuSamples[i].takeIf { it.isFinite() && it>=0 })
                } else emptyList()
            fun amount(key:String)=if(bundle.containsKey(key)) bundle.getLong(key).takeIf { it>=0 } else null
            val accounting=AdvancedDiagnostics.MemoryAccounting(amount("freeRam"),amount("usedRam"),amount("cachedPss"),amount("cachedKernel"),amount("kernelUsed"),amount("lostRam"))
                .takeIf { it.free!=null || it.used!=null || it.lost!=null }
            val remote=if(bundle.containsKey("remoteBattery")) bundle.getInt("remoteBattery").takeIf { it in 0..100 } else null
            val vpn=bundle.getString("vpn")?.let { value -> DeviceVpnStatus.State.entries.firstOrNull { it.name==value } }?.let { state ->
                val raw=bundle.getIntArray("vpnRanges")
                val ranges=if(raw!=null && raw.size%2==0 && raw.size<=8192 && raw.indices.step(2).all { raw[it]>=0 && raw[it+1]>=raw[it] }) raw.indices.step(2).map { raw[it]..raw[it+1] } else null
                DeviceVpnStatus.Observation(state,ranges,bundle.getIntArray("vpnOwners")?.filter { it>=0 }?.toSet().orEmpty())
            }
            return AdvancedDiagnostics.Result(true,true,temps,rows,cached,true,samples,accounting,remote,vpn)
        }
    }
}
