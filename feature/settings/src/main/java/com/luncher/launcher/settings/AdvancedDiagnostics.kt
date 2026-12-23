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
    data class Temperatures(val cpu: Float?, val gpu: Float?, val fanState: Long? = null)
    data class Result(val granted: Boolean, val usageAccess: Boolean, val temperatures: Temperatures?, val processes: List<Row>?, val cachedPackages:Set<String> = emptySet())
    private enum class Service(val nameInSystem: String) { MEMORY("meminfo"), THERMAL("thermalservice") }
    private val pssLine = Regex("""^\s*([0-9,]+)K:\s+(.+?)\s+\(pid\s+\d+\b.*$""")
    private val temperatureLine = Regex("""Temperature\{mValue=([-+0-9.Ee]+),\s*mType=(\d+),""")
    private val fanLine = Regex("""^\s*CoolingDevice\{mValue=(\d+),\s*mType=0,\s*mName=FAN}\s*$""")
    private val packageProcess = Regex("""[A-Za-z][A-Za-z0-9_]*(?:\.[A-Za-z0-9_]+)+:[A-Za-z0-9_.-]+""")

    fun read(context: Context, usageAccess: Boolean): Result {
        val granted = context.checkPermission(permission, android.os.Process.myPid(), android.os.Process.myUid()) == PackageManager.PERMISSION_GRANTED
        if (!granted) return Result(false, usageAccess, null, null)
        val temperatures = dump(Service.THERMAL)?.let(::parseTemperatures)
        val memory = if (usageAccess && !Thread.currentThread().isInterrupted) dump(Service.MEMORY) else null
        return Result(true, usageAccess, temperatures, memory?.let(::parsePss), memory?.let(::parseCachedPackages).orEmpty())
    }

    // Only these two fixed commands may run. The OS has its own 5-second dump timeout;
    // bound the total subprocess separately and terminate it if the screen is left.
    private fun dump(service: Service): String? {
        if (Thread.currentThread().isInterrupted) return null
        val process = runCatching { ProcessBuilder("/system/bin/dumpsys", "-t", "5", service.nameInSystem)
            .redirectErrorStream(true).start() }.getOrNull() ?: return null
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
        } catch (_: TimeoutException) { null }
        catch (_: Exception) { null }
        finally {
            process.destroy()
            task.cancel(true)
        }
    }

    /** Read only PSS, never RSS. PSS is proportional shared-memory accounting. */
    fun parsePss(output: String): List<Row>? {
        var inPss = false
        val rows = linkedMapOf<String, Long>()
        for (line in output.lineSequence()) {
            val trimmed = line.trim()
            if (!inPss) {
                if (trimmed == "Total PSS by process:") inPss = true
                continue
            }
            if (trimmed.startsWith("Total ")) break
            val m = pssLine.matchEntire(line) ?: continue
            val kb = m.groupValues[1].replace(",", "").toLongOrNull() ?: continue
            if (kb <= 0 || kb > Long.MAX_VALUE / 1024) continue
            val name = m.groupValues[2]
            val group = if (packageProcess.matches(name)) name.substringBefore(':') else name
            val previous = rows[group] ?: 0L
            val bytes = kb * 1024
            if (Long.MAX_VALUE - previous >= bytes) rows[group] = previous + bytes
        }
        return rows.map { Row(it.key, it.value) }.sortedByDescending { it.bytes }.takeIf { it.isNotEmpty() }
    }

    /** Conservative report for Android 11: all observed package-name processes must be cached.
     * Incomplete section or ambiguous state is never a recommendation. No process is stopped. */
    fun parseCachedPackages(output:String):Set<String> {
        val stateLine=Regex("""\bstate\s+(-?\d+)\s+oom\s+(-?\d+)\b""")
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
            val parsed=pssLine.matchEntire(line) ?: return emptySet()
            val name=parsed.groupValues[2]
            val group=if(packageProcess.matches(name)) name.substringBefore(':') else name
            val state=stateLine.find(line)
            val cached=(state?.groupValues?.get(1)?.toIntOrNull() ?: -1) in 16..19 &&
                (state?.groupValues?.get(2)?.toIntOrNull() ?: -1) in 900..999
            states[group]=(states[group] ?: true) && cached
        }
        return if(complete) states.filterValues { it }.keys.toSet() else emptySet()
    }

    /** Prefer live HAL values, fall back to cached values only if live section is absent. */
    fun parseTemperatures(output: String): Temperatures? {
        val marker = "Current temperatures from HAL:"
        val section = if (marker in output) output.substringAfter(marker).substringBefore("Current cooling devices from HAL:") else output.substringAfter("Cached temperatures:", "").substringBefore("HAL Ready:")
        var cpu: Float? = null
        var gpu: Float? = null
        for (match in temperatureLine.findAll(section)) {
            val value = match.groupValues[1].toFloatOrNull() ?: continue
            if (!value.isFinite() || value <= 0 || value >= 150) continue
            when (match.groupValues[2].toIntOrNull()) {
                0 -> cpu = maxOf(cpu ?: value, value)
                1 -> gpu = maxOf(gpu ?: value, value)
            }
        }
        // HAL cooling state is a vendor-defined value, not necessarily RPM or duty cycle.
        val fanState = output.substringAfter("Current cooling devices from HAL:", "")
            .lineSequence().mapNotNull { line -> fanLine.matchEntire(line)?.groupValues?.get(1)?.toLongOrNull() }
            .toList().singleOrNull()
        return if (cpu == null && gpu == null && fanState == null) null else Temperatures(cpu, gpu, fanState)
    }
}
