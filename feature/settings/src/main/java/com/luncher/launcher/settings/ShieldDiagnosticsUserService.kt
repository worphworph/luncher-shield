package com.luncher.launcher.settings

import android.content.Context
import android.os.Binder
import android.os.Bundle
import android.os.Process
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit
import kotlin.system.exitProcess

/** Shizuku v13 passes the owner's package context. No exported Android Service or generic shell API. */
class ShieldDiagnosticsUserService(context:Context):IShieldDiagnosticsService.Stub() {
    private val ownerUid=context.applicationInfo.uid
    private val ownerPackage=context.packageName
    private val packageContext=context

    private fun isOwner()=Process.myUid()==2000 && Binder.getCallingUid()==ownerUid

    override fun readDiagnostics(includeCpu:Boolean):Bundle {
        if(!isOwner()) return Bundle()
        val result=AdvancedDiagnostics.readViaShell(includeCpu)
        return Bundle().apply {
            putBoolean("ok",result.granted)
            result.temperatures?.cpu?.let { putFloat("cpu",it) }
            result.temperatures?.gpu?.let { putFloat("gpu",it) }
            result.temperatures?.fanState?.let { putLong("fan",it) }
            result.processes?.let { rows ->
                putStringArrayList("groups",ArrayList(rows.map { it.process }))
                putLongArray("pss",rows.map { it.bytes }.toLongArray())
            }
            putStringArrayList("cached",ArrayList(result.cachedPackages))
            if(result.samples.isNotEmpty()) {
                putIntArray("pids",result.samples.map { it.pid }.toIntArray())
                putStringArrayList("processNames",ArrayList(result.samples.map { it.name }))
                putLongArray("processBytes",result.samples.map { it.bytes }.toLongArray())
                putIntArray("states",result.samples.map { it.state ?: -1 }.toIntArray())
                putIntArray("oom",result.samples.map { it.oom ?: Int.MIN_VALUE }.toIntArray())
                putFloatArray("cpuSamples",result.samples.map { it.cpu ?: -1f }.toFloatArray())
            }
            result.accounting?.let { a ->
                a.free?.let { putLong("freeRam",it) }
                a.used?.let { putLong("usedRam",it) }
                a.cachedPss?.let { putLong("cachedPss",it) }
                a.cachedKernel?.let { putLong("cachedKernel",it) }
                a.kernelUsed?.let { putLong("kernelUsed",it) }
                a.lost?.let { putLong("lostRam",it) }
            }
            result.vpn?.let { vpn ->
                putString("vpn",vpn.state.name)
                vpn.ranges?.let { ranges -> putIntArray("vpnRanges",ranges.flatMap { listOf(it.first,it.last) }.toIntArray()) }
                putIntArray("vpnOwners",vpn.owners.toIntArray())
            }
            (readVendorBattery() ?: ShieldRemoteBattery.read(packageContext))?.let { putInt("remoteBattery",it) }
        }
    }

    override fun readPssOnly():Bundle {
        if(!isOwner()) return Bundle()
        val rows=AdvancedDiagnostics.readPssOnlyViaShell() ?: return Bundle()
        return Bundle().apply {
            putStringArrayList("groups",ArrayList(rows.map { it.process }))
            putLongArray("pss",rows.map { it.bytes }.toLongArray())
        }
    }

    override fun readInventory():Bundle {
        if(!isOwner()) return Bundle()
        val all=runFixed(listOf("/system/bin/pm","list","packages","-f","-U","--user","current")) ?: return Bundle()
        val system=runFixed(listOf("/system/bin/pm","list","packages","-s","--user","current"))
        val disabled=runFixed(listOf("/system/bin/pm","list","packages","-d","--user","current"))
        val packages=DeviceInventory.parse(all,system,disabled)
        return Bundle().apply {
            putBoolean("ok",true)
            putStringArrayList("names",ArrayList(packages.map { it.name }))
            putIntArray("uids",packages.map { it.uid ?: -1 }.toIntArray())
            putIntArray("system",packages.map { if(it.system==true) 1 else if(it.system==false) 0 else -1 }.toIntArray())
            putIntArray("enabled",packages.map { if(it.enabled==true) 1 else if(it.enabled==false) 0 else -1 }.toIntArray())
            putStringArrayList("volumes",ArrayList(packages.map { it.volume ?: "" }))
        }
    }

    /** Only one user-selected installed third-party package can be stopped.
     * Independently verify enabled, non-system package membership under shell before invoking am. */
    override fun forceStopPackage(packageName:String?):Boolean {
        val name=packageName ?: return false
        if(!isOwner() || !ProcessManagement.validPackage(name,ownerPackage)) return false
        if(name=="com.luncher.launcher" || name=="com.luncher.launcher.shield") return false
        val listed=runFixed(listOf("/system/bin/pm","list","packages","-3","-e","--user","current")) ?: return false
        if(listed.lineSequence().none { it.trim()=="package:"+name }) return false
        // No shell interpolation, no arbitrary args, no clear-data, uninstall or disable.
        return runFixed(listOf("/system/bin/am","force-stop","--user","current",name))!=null
    }

    /** A single, confirmed package. Repeat the critical checks under shell, not only in Home. */
    override fun uninstallTilePackage(packageName:String?, expectedUid:Int):String {
        val name=packageName ?: return TileUninstallAccess.Result.UNAVAILABLE.name
        if(!isOwner()) return TileUninstallAccess.Result.UNAVAILABLE.name
        if(AdvancedDiagnostics.readVpnOnlyViaShell()?.owners?.contains(expectedUid)==true)
            return TileUninstallAccess.Result.UNAVAILABLE.name
        val input=runFixed(listOf("/system/bin/settings","get","secure","default_input_method"))
            ?.trim()?.substringBefore('/')?.takeIf { it.contains('.') }
        val home=runFixed(listOf("/system/bin/cmd","package","resolve-activity","--brief","-a","android.intent.action.MAIN","-c","android.intent.category.HOME"))
            ?.lineSequence()?.lastOrNull { '/' in it }?.substringBefore('/')
        return TileUninstallPolicy.execute(name,expectedUid,ownerPackage,input,home,
            eligiblePackages={ runFixed(listOf("/system/bin/pm","list","packages","-3","-e","-U","--user","current")) },
            uninstall={
                // Never execute a command string, clear data separately, or affect every user.
                val result=runFixedResult(listOf("/system/bin/pm","uninstall","--user","current",name),timeoutSeconds=40)
                result?.let { it.exitCode==0 && it.output.lineSequence().any { line -> line.trim()=="Success" } }
            },
            installedPackages={ runFixed(listOf("/system/bin/pm","list","packages","--user","current")) }
        ).name
    }

    /** Narrow methods for a single user-approved cached-app batch. Never expose arbitrary commands. */
    override fun readCachedStopSnapshot():Bundle {
        if(!isOwner()) return Bundle()
        val snapshot=AdvancedDiagnostics.readCachedStopSnapshotViaShell() ?: return Bundle()
        val rows=snapshot.pids.flatMap { (name,pids) -> pids.map { name to it } }
        return Bundle().apply {
            putBoolean("ok",true)
            putStringArrayList("groups",ArrayList(rows.map { it.first }))
            putIntArray("pids",rows.map { it.second }.toIntArray())
            putStringArrayList("cached",ArrayList(snapshot.cached))
        }
    }

    // Retain the old transaction ID for an older transient client, which remains
    // conservatively guarded. The new caller explicitly identifies its configured VPN.
    override fun stopCachedPackage(packageName:String?,expectedPids:IntArray?):String =
        stopCachedPackageWithVpnGuard(packageName,expectedPids,true)

    override fun stopCachedPackageWithVpnGuard(packageName:String?,expectedPids:IntArray?,requiresVpnGuard:Boolean):String {
        fun outcome(value:CachedStopBatch.Outcome)=value.name
        val name=packageName ?: return outcome(CachedStopBatch.Outcome.NO_LONGER_ELIGIBLE)
        val pids=expectedPids?.takeIf { it.isNotEmpty() && it.size<=4096 && it.all { pid -> pid>0 } }
            ?.toSet() ?: return outcome(CachedStopBatch.Outcome.UNAVAILABLE)
        if(!isOwner() || !ProcessManagement.validPackage(name,ownerPackage) ||
            name=="com.luncher.launcher" || name=="com.luncher.launcher.shield" ||
            !ProcessManagement.playbackState(true,true,name,ownerPackage,null,null).eligible)
            return outcome(CachedStopBatch.Outcome.NO_LONGER_ELIGIBLE)
        val installed=runFixed(listOf("/system/bin/pm","list","packages","-3","-e","--user","current"))
            ?: return outcome(CachedStopBatch.Outcome.UNAVAILABLE)
        if(installed.lineSequence().none { it.trim()=="package:"+name })
            return outcome(CachedStopBatch.Outcome.NO_LONGER_ELIGIBLE)
        val input=runFixed(listOf("/system/bin/settings","get","secure","default_input_method"))
            ?.trim()?.substringBefore('/') ?: return outcome(CachedStopBatch.Outcome.UNAVAILABLE)
        val home=runFixed(listOf("/system/bin/cmd","package","resolve-activity","--brief","-a","android.intent.action.MAIN","-c","android.intent.category.HOME"))
            ?.lineSequence()?.lastOrNull { '/' in it }?.substringBefore('/')
            ?: return outcome(CachedStopBatch.Outcome.UNAVAILABLE)
        if(!ProcessManagement.playbackState(true,true,name,ownerPackage,input,null,name==home).eligible)
            return outcome(CachedStopBatch.Outcome.NO_LONGER_ELIGIBLE)
        // Recheck the approved cached PIDs, then the live VPN before issuing am.
        // Unknown connectivity is protected; no extra reads for other apps.
        return outcome(CachedStopBatch.stopOne(name,pids,AdvancedDiagnostics::readCachedStopSnapshotViaShell,
            stillEligible={ !requiresVpnGuard || DeviceVpnStatus.safeToStopConfiguredVpn(AdvancedDiagnostics.readVpnOnlyViaShell()) }) {
            val result=runFixedResult(listOf("/system/bin/am","force-stop","--user","current",name))
            when(result?.exitCode) {
                0 -> CachedStopBatch.Command.COMPLETED
                null -> CachedStopBatch.Command.UNAVAILABLE
                else -> CachedStopBatch.Command.FAILED
            }
        })
    }

    /** Fixed Android PackageManager move action. Android owns the migration, not our process. */
    override fun movePackage(packageName:String?,target:String?):Bundle {
        fun result(status:String,location:String?=null)=Bundle().apply { putString("status",status); location?.let { putString("location",it) } }
        val name=packageName ?: return result("rejected")
        val destination=target ?: return result("rejected")
        if(!isOwner() || !ProcessManagement.validPackage(name,ownerPackage)) return result("rejected")
        val installed=runFixed(listOf("/system/bin/pm","list","packages","-3","-e","--user","current")) ?: return result("rejected")
        if(installed.lineSequence().none { it.trim()=="package:"+name }) return result("rejected")
        val input=runFixed(listOf("/system/bin/settings","get","secure","default_input_method"))?.trim()?.substringBefore('/')
        val home=runFixed(listOf("/system/bin/cmd","package","resolve-activity","--brief","-a","android.intent.action.MAIN","-c","android.intent.category.HOME"))
            ?.lineSequence()?.lastOrNull { '/' in it }?.substringBefore('/')
        if(input==null || home==null || !ProcessManagement.playbackState(true,true,name,ownerPackage,input,null,name==home).eligible) return result("protected")
        val volumes=runFixed(listOf("/system/bin/sm","list-volumes","all"))?.let(DeviceMove::mountedPrivateVolumes) ?: return result("rejected")
        fun location()=DeviceMove.volumeFromPmPath(runFixed(listOf("/system/bin/pm","path",name)))
        val before=location() ?: return result("rejected")
        if(!DeviceMove.allowedTarget(destination,volumes,before)) return result("rejected",before)
        // pm waits for Android's move status. If interrupted/timeout, Android may still finish;
        // readback is authoritative, and an unconfirmed operation is never reported as failure/success.
        val output=runFixed(listOf("/system/bin/pm","move-package",name,destination),timeoutSeconds=180,acceptFailure=true)
        val after=location()
        return when {
            after==destination -> result("moved",after)
            output?.lineSequence()?.any { it.trim().startsWith("Failure") }==true -> result("failed",after)
            else -> result("unconfirmed",after)
        }
    }

    override fun rebootShield():Boolean {
        if(!isOwner() || !android.os.Build.MANUFACTURER.equals("NVIDIA",ignoreCase=true)) return false
        return runFixed(listOf("/system/bin/svc","power","reboot"))!=null
    }

    override fun destroy() {
        // Shizuku itself invokes the reserved destroy transaction when unbinding.
        if(Binder.getCallingUid()==ownerUid || Binder.getCallingUid()==2000) exitProcess(0)
    }

    /** NVIDIA dumps are almost 1MB including historical logs. Read the live prefix only. */
    private fun readVendorBattery():Int? {
        val process=diagnosticOrNull("NVIDIA accessory monitor") {
            ProcessBuilder("/system/bin/dumpsys","activity","service","com.nvidia.shieldtech.accessoryui/.UiService")
                .redirectErrorStream(true).start()
        } ?: return null
        val task=FutureTask<Int?> {
            process.inputStream.reader().use { ShieldAccessoryBattery.readLive(it) }
        }
        Thread(task,"shield-live-accessory").apply { isDaemon=true; start() }
        return try { task.get(4,TimeUnit.SECONDS) }
        catch(_:InterruptedException) { Thread.currentThread().interrupt(); null }
        catch(error:Exception) { reportDiagnosticFailure("NVIDIA accessory monitor",error); null }
        finally { runCatching { process.destroy() }; task.cancel(true) }
    }

    private data class FixedResult(val output:String,val exitCode:Int)
    private fun runFixed(argv:List<String>,timeoutSeconds:Long=6,acceptFailure:Boolean=false):String? =
        runFixedResult(argv,timeoutSeconds)?.takeIf { it.exitCode==0 || acceptFailure }?.output

    private fun runFixedResult(argv:List<String>,timeoutSeconds:Long=6):FixedResult? {
        val process=diagnosticOrNull("Shizuku fixed action") { ProcessBuilder(argv).redirectErrorStream(true).start() } ?: return null
        val task=FutureTask<FixedResult?> {
            process.inputStream.bufferedReader().use { reader ->
                val buffer=CharArray(2048)
                val output=StringBuilder()
                while(true) {
                    val count=reader.read(buffer)
                    if(count<0) break
                    if(output.length+count>256*1024) return@FutureTask null
                    output.append(buffer,0,count)
                }
                FixedResult(output.toString(),process.waitFor())
            }
        }
        Thread(task,"shield-selected-action").apply { isDaemon=true; start() }
        return try { task.get(timeoutSeconds,TimeUnit.SECONDS) }
        catch(_:InterruptedException) { Thread.currentThread().interrupt(); null }
        catch(error:Exception) { reportDiagnosticFailure("Shizuku selected action",error); null }
        finally { runCatching { process.destroy() }; task.cancel(true) }
    }
}
