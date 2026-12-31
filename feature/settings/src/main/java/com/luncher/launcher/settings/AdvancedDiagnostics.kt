package com.luncher.launcher.settings

import android.content.Context
import android.content.pm.PackageManager
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException

/** Explicitly requested local diagnostics. No daemon, shell interpolation, retained dump or network. */
internal object AdvancedDiagnostics {
    const val permission = "android.permission.DUMP"
    data class Row(val process: String, val bytes: Long)
    data class ProcessSample(val pid:Int,val name:String,val bytes:Long,val state:Int?,val oom:Int?,val cpu:Float?=null)
    data class MemoryAccounting(val free:Long?,val used:Long?,val cachedPss:Long?,val cachedKernel:Long?,val kernelUsed:Long?,val lost:Long?)
    data class Temperatures(val cpu: Float?, val gpu: Float?, val fanState: Long? = null)
    data class Result(val granted: Boolean, val usageAccess: Boolean, val temperatures: Temperatures?, val processes: List<Row>?, val cachedPackages:Set<String> = emptySet(), val viaShizuku:Boolean=false, val samples:List<ProcessSample> = emptyList(), val accounting:MemoryAccounting?=null, val remoteBattery:Int?=null, val vpn:DeviceVpnStatus.Observation?=null)
    private enum class Service(val nameInSystem: String) { MEMORY("meminfo"), THERMAL("thermalservice"), CPU("cpuinfo"), CONNECTIVITY("connectivity") }
    // Compile each simple pattern lazily, so even a device-specific ICU rejection cannot poison
    // this class or make unrelated sensor / process pages fail.
    private val pssLine by lazy { diagnosticOrNull("PSS pattern") { Regex("""^\s*([0-9,]+)K:\s+(.+?)\s+\(pid\s+\d+\b.*$""") } }
    private val packageProcess by lazy { diagnosticOrNull("process name pattern") { Regex("""[A-Za-z][A-Za-z0-9_]*(?:\.[A-Za-z0-9_]+)+:[A-Za-z0-9_.-]+""") } }
    private val stateLine by lazy { diagnosticOrNull("cached state pattern") { Regex("""\bstate\s+(-?\d+)\s+oom\s+(-?\d+)\b""") } }

    fun read(context: Context, usageAccess: Boolean, includeCpu:Boolean=false): Result {
        val granted = diagnosticOrNull("DUMP permission") { context.checkPermission(permission, android.os.Process.myPid(), android.os.Process.myUid()) == PackageManager.PERMISSION_GRANTED } == true
        if (!granted) return Result(false, usageAccess, null, null)
        return readPermitted(usageAccess,false,includeCpu)
    }

    /** Called only from the authenticated ADB-shell UserService. */
    fun readViaShell(includeCpu:Boolean=false):Result {
        if(android.os.Process.myUid()!=2000) return Result(false,false,null,null)
        return readPermitted(true,true,includeCpu)
    }

    fun readPssOnly(context:Context):List<Row>? =
        if(context.checkPermission(permission,android.os.Process.myPid(),android.os.Process.myUid())==PackageManager.PERMISSION_GRANTED)
            dump(Service.MEMORY)?.let(::parsePss) else null

    fun readPssOnlyViaShell():List<Row>? =
        if(android.os.Process.myUid()==2000) dump(Service.MEMORY)?.let(::parsePss) else null

    fun readVpnOnlyViaShell():DeviceVpnStatus.Observation? =
        if(android.os.Process.myUid()==2000) dump(Service.CONNECTIVITY)?.let(DeviceVpnStatus::inspect) else null

    private fun readPermitted(usageAccess:Boolean,viaShizuku:Boolean,includeCpu:Boolean):Result {
        val temperatures = diagnosticOrNull("thermal sensor read") { dump(Service.THERMAL)?.let(::parseTemperatures) }
        val memory = if (usageAccess && !Thread.currentThread().isInterrupted) diagnosticOrNull("process dump") { dump(Service.MEMORY) } else null
        val pss=memory?.let { diagnosticOrNull("PSS parse") { parsePss(it) } }
        val cached=memory?.let { diagnosticOrNull("cached state parse") { parseCachedPackages(it) } }.orEmpty()
        val cpu=if(includeCpu && memory!=null && !Thread.currentThread().isInterrupted) diagnosticOrNull("CPU snapshot") { dump(Service.CPU) } else null
        val samples=memory?.let { diagnosticOrNull("process detail parse") { parseSamples(it,cpu) } }.orEmpty()
        val accounting=memory?.let { diagnosticOrNull("RAM accounting parse") { parseAccounting(it) } }
        val vpn=if(!Thread.currentThread().isInterrupted) diagnosticOrNull("live VPN snapshot") { dump(Service.CONNECTIVITY)?.let(DeviceVpnStatus::inspect) } else null
        return Result(true, usageAccess, temperatures, pss, cached,viaShizuku,samples,accounting,vpn=vpn)
    }

    // Only these two fixed commands may run. The OS has its own 5-second dump timeout;
    // bound the total subprocess separately and terminate it if the screen is left.
    private fun dump(service: Service): String? {
        if (Thread.currentThread().isInterrupted) return null
        val process = diagnosticOrNull("start "+service.nameInSystem) { ProcessBuilder("/system/bin/dumpsys", "-t", "5", service.nameInSystem)
            .redirectErrorStream(true).start() } ?: return null
        val task = FutureTask<String?> {
            process.inputStream.bufferedReader().use { reader ->
                val buffer = CharArray(4096)
                val output = StringBuilder()
                while (true) {
                    val count = reader.read(buffer)
                    if (count < 0) break
                    if (output.length + count > 512 * 1024) return@FutureTask null
                    output.append(buffer, 0, count)
                }
                if (process.waitFor() != 0) null else output.toString()
            }
        }
        val thread = Thread(task, "device-status-dump").apply { isDaemon = true }
        thread.start()
        return try {
            task.get(8, TimeUnit.SECONDS)
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt(); null
        } catch (error: TimeoutException) { reportDiagnosticFailure(service.nameInSystem,error); null }
        catch (error: Exception) { reportDiagnosticFailure(service.nameInSystem,error); null }
        finally {
            runCatching { process.destroy() }
            task.cancel(true)
        }
    }

    /** Read only PSS, never RSS. PSS is proportional shared-memory accounting. */
    fun parsePss(output: String): List<Row>? {
        val pattern=pssLine ?: return null
        val namePattern=packageProcess ?: return null
        var inPss = false
        val rows = linkedMapOf<String, Long>()
        for (line in output.lineSequence()) {
            val trimmed = line.trim()
            if (!inPss) {
                if (trimmed == "Total PSS by process:") inPss = true
                continue
            }
            if (trimmed.startsWith("Total ")) break
            val m = pattern.matchEntire(line) ?: continue
            val kb = m.groupValues[1].replace(",", "").toLongOrNull() ?: continue
            if (kb <= 0 || kb > Long.MAX_VALUE / 1024) continue
            val name = m.groupValues[2]
            val group = if (namePattern.matches(name)) name.substringBefore(':') else name
            val previous = rows[group] ?: 0L
            val bytes = kb * 1024
            if (Long.MAX_VALUE - previous >= bytes) rows[group] = previous + bytes
        }
        return rows.map { Row(it.key, it.value) }.sortedByDescending { it.bytes }.takeIf { it.isNotEmpty() }
    }

    /** Preserve individual process identities; match CPU only by both pid and process name. */
    fun parseSamples(output:String,cpuOutput:String?=null):List<ProcessSample> {
        val pattern=diagnosticOrNull("process detail pattern") { Regex("""^\s*([0-9,]+)K:\s+(.+?)\s+\(pid\s+(\d+)\b.*$""") } ?: return emptyList()
        val states=stateLine
        val cpuPattern=diagnosticOrNull("CPU sample pattern") { Regex("""^\s*([0-9.]+)%\s+(\d+)/(.+?):\s+.*$""") }
        val cpu=cpuOutput?.lineSequence()?.mapNotNull { line ->
            val match=cpuPattern?.matchEntire(line) ?: return@mapNotNull null
            val value=match.groupValues[1].toFloatOrNull()?.takeIf { it.isFinite() && it>=0 } ?: return@mapNotNull null
            val pid=match.groupValues[2].toIntOrNull() ?: return@mapNotNull null
            (pid to match.groupValues[3]) to value
        }?.toMap().orEmpty()
        var inPss=false
        val result=mutableListOf<ProcessSample>()
        for(line in output.lineSequence()) {
            if(!inPss) { if(line.trim()=="Total PSS by process:") inPss=true; continue }
            if(line.trim().startsWith("Total ")) break
            val match=pattern.matchEntire(line) ?: continue
            val kb=match.groupValues[1].replace(",","").toLongOrNull()?.takeIf { it>0 && it<=Long.MAX_VALUE/1024 } ?: continue
            val pid=match.groupValues[3].toIntOrNull()?.takeIf { it>0 } ?: continue
            val name=match.groupValues[2]
            val state=states?.find(line)
            result+=ProcessSample(pid,name,kb*1024,state?.groupValues?.get(1)?.toIntOrNull(),state?.groupValues?.get(2)?.toIntOrNull(),cpu[pid to name])
        }
        return result.sortedByDescending { it.bytes }
    }

    fun parseAccounting(output:String):MemoryAccounting? {
        fun kb(text:String?)=text?.replace(",","")?.trim()?.removeSuffix("K")?.trim()?.toLongOrNull()
            ?.takeIf { it>=0 && it<=Long.MAX_VALUE/1024 }?.times(1024)
        fun field(prefix:String)=output.lineSequence().map { it.trim() }.firstOrNull { it.startsWith(prefix) }?.substringAfter(':')?.trim()
        val free=field("Free RAM:")
        val used=field("Used RAM:")
        val lost=field("Lost RAM:")
        fun part(line:String?,before:String)=line?.substringAfter('(',"")?.substringBefore(before)?.substringAfterLast('+')?.let(::kb)
        val result=MemoryAccounting(kb(free?.substringBefore('(')),kb(used?.substringBefore('(')),
            part(free,"cached pss"),part(free,"cached kernel"),part(used,"kernel)"),kb(lost?.substringBefore('(')))
        return result.takeIf { it.free!=null || it.used!=null || it.lost!=null }
    }

    /** Conservative report for Android 11: all observed package-name processes must be cached.
     * Incomplete section or ambiguous state is never a recommendation. No process is stopped. */
    fun parseCachedPackages(output:String):Set<String> {
        val pattern=pssLine ?: return emptySet()
        val namePattern=packageProcess ?: return emptySet()
        val statesPattern=stateLine ?: return emptySet()
        val states=linkedMapOf<String,Boolean>()
        var reading=false
        var complete=false
        for(line in output.lineSequence()) {
            val trimmed=line.trim()
            if(!reading) {
                if(trimmed=="Total PSS by process:") reading=true
                continue
            }
            if(trimmed=="Total PSS by OOM adjustment:") { complete=true; break }
            if(trimmed.isEmpty()) continue
            val parsed=pattern.matchEntire(line) ?: return emptySet()
            val name=parsed.groupValues[2]
            val group=if(namePattern.matches(name)) name.substringBefore(':') else name
            val state=statesPattern.find(line)
            val cached=(state?.groupValues?.get(1)?.toIntOrNull() ?: -1) in 16..19 &&
                (state?.groupValues?.get(2)?.toIntOrNull() ?: -1) in 900..999
            states[group]=(states[group] ?: true) && cached
        }
        return if(complete) states.filterValues { it }.keys.toSet() else emptySet()
    }

    /** Strict, bounded meminfo-only evidence for stopping cached apps. Unlike the UI's
     * best-effort PSS parser, an incomplete list must never prove a process absent. */
    fun readCachedStopSnapshotViaShell():CachedStopBatch.Snapshot? =
        if(android.os.Process.myUid()==2000) dump(Service.MEMORY)?.let(::parseCachedStopSnapshot) else null

    fun parseCachedStopSnapshot(output:String):CachedStopBatch.Snapshot? {
        val pattern=diagnosticOrNull("cached stop PID pattern") { Regex("""^\s*([0-9,]+)K:\s+(.+?)\s+\(pid\s+(\d+)\b.*$""") } ?: return null
        val namePattern=packageProcess ?: return null
        val statesPattern=stateLine ?: return null
        val groups=linkedMapOf<String,MutableSet<Int>>()
        val states=linkedMapOf<String,Boolean>()
        val seen=mutableSetOf<Int>()
        var reading=false
        var complete=false
        for(line in output.lineSequence()) {
            val trimmed=line.trim()
            if(!reading) {
                if(trimmed=="Total PSS by process:") reading=true
                continue
            }
            if(trimmed=="Total PSS by OOM adjustment:") { complete=true; break }
            if(trimmed.isEmpty()) continue
            val parsed=pattern.matchEntire(line) ?: return null
            val pid=parsed.groupValues[3].toIntOrNull()?.takeIf { it>0 } ?: return null
            if(!seen.add(pid) || seen.size>4096) return null
            val name=parsed.groupValues[2]
            val group=if(namePattern.matches(name)) name.substringBefore(':') else name
            val state=statesPattern.find(line)
            val cached=(state?.groupValues?.get(1)?.toIntOrNull() ?: -1) in 16..19 &&
                (state?.groupValues?.get(2)?.toIntOrNull() ?: -1) in 900..999
            groups.getOrPut(group) { linkedSetOf() }.add(pid)
            states[group]=(states[group] ?: true) && cached
        }
        if(!complete || seen.isEmpty()) return null
        return CachedStopBatch.Snapshot(groups.mapValues { it.value.toSet() },states.filterValues { it }.keys.toSet())
    }

    /** Prefer live HAL values, fall back to cached values only if live section is absent. */
    fun parseTemperatures(output: String): Temperatures? {
        val marker = "Current temperatures from HAL:"
        val section = if (marker in output) output.substringAfter(marker).substringBefore("Current cooling devices from HAL:") else output.substringAfter("Cached temperatures:", "").substringBefore("HAL Ready:")
        var cpu: Float? = null
        var gpu: Float? = null
        for (line in section.lineSequence()) {
            val fields = halFields(line,"Temperature") ?: continue
            val value = fields["mValue"]?.toFloatOrNull() ?: continue
            if (!value.isFinite() || value <= 0 || value >= 150) continue
            when (fields["mType"]?.toIntOrNull()) {
                0 -> cpu = maxOf(cpu ?: value, value)
                1 -> gpu = maxOf(gpu ?: value, value)
            }
        }
        // HAL cooling state is a vendor-defined value, not necessarily RPM or duty cycle.
        val fanState = output.substringAfter("Current cooling devices from HAL:", "")
            .lineSequence().mapNotNull { line ->
                val fields=halFields(line,"CoolingDevice") ?: return@mapNotNull null
                if(fields["mType"]!="0" || fields["mName"]!="FAN") return@mapNotNull null
                fields["mValue"]?.toLongOrNull()?.takeIf { it>=0 }
            }
            .toList().singleOrNull()
        return if (cpu == null && gpu == null && fanState == null) null else Temperatures(cpu, gpu, fanState)
    }

    /** HAL's structured output is parsed literally, avoiding brace-sensitive ICU regex entirely. */
    private fun halFields(line:String,type:String):Map<String,String>? {
        val text=line.trim()
        val start=type+"{"
        if(!text.startsWith(start) || !text.endsWith("}")) return null
        val parts=text.substring(start.length,text.length-1).split(',')
        val fields=linkedMapOf<String,String>()
        for(part in parts) {
            val key=part.substringBefore('=',"").trim()
            val value=part.substringAfter('=',"").trim()
            if(key.isEmpty() || value.isEmpty() || fields.put(key,value)!=null) return null
        }
        return fields
    }
}
