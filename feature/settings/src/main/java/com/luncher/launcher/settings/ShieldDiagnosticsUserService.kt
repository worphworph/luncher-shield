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
            (readVendorBattery() ?: ShieldRemoteBattery.read(packageContext))?.let { putInt("remoteBattery",it) }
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

    private fun runFixed(argv:List<String>):String? {
        val process=diagnosticOrNull("Shizuku fixed action") { ProcessBuilder(argv).redirectErrorStream(true).start() } ?: return null
        val task=FutureTask<String?> {
            process.inputStream.bufferedReader().use { reader ->
                val buffer=CharArray(2048)
                val output=StringBuilder()
                while(true) {
                    val count=reader.read(buffer)
                    if(count<0) break
                    if(output.length+count>256*1024) return@FutureTask null
                    output.append(buffer,0,count)
                }
                if(process.waitFor()==0) output.toString() else null
            }
        }
        Thread(task,"shield-selected-action").apply { isDaemon=true; start() }
        return try { task.get(6,TimeUnit.SECONDS) }
        catch(_:InterruptedException) { Thread.currentThread().interrupt(); null }
        catch(error:Exception) { reportDiagnosticFailure("Shizuku selected action",error); null }
        finally { runCatching { process.destroy() }; task.cancel(true) }
    }
}
