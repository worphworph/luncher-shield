package com.luncher.launcher.settings

import android.content.Context
import android.os.Build
import android.provider.Settings
import android.util.Base64
import com.tananaev.adblib.AdbBase64
import com.tananaev.adblib.AdbConnection
import com.tananaev.adblib.AdbCrypto
import java.io.File
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Opt-in legacy ADB lifecycle control for the local SHIELD only.
 * The transport is never exposed to other apps, and no caller supplies a command or host.
 * Android's own RSA confirmation is required; keys stay in noBackupFilesDir.
 */
object LocalShizukuLifecycle {
    enum class Result { RUNNING, STOPPED, BUSY, UNAVAILABLE, UNCONFIRMED }
    private val occupied=AtomicBoolean(false)
    private val bootAttempted=AtomicBoolean(false)
    private val lifecycleLock=Any()
    private var openPanel:Any?=null
    private data class IntentRequest(val start:Boolean,val prompt:Boolean,val callback:(Result)->Unit)
    private var desired:IntentRequest?=null
    private var processing=false

    /** A single short-lived serial worker; a later desired state wins even if an earlier ADB
     * authorization/start is still in progress. Never retain an Activity through the session token. */
    private fun reconcile(context:Context,start:Boolean,prompt:Boolean,callback:(Result)->Unit = {}) {
        val app=context.applicationContext
        synchronized(lifecycleLock) {
            desired=IntentRequest(start,prompt,callback)
            if(processing) return
            processing=true
        }
        Thread {
            while(true) {
                val request=synchronized(lifecycleLock) {
                    val next=desired
                    desired=null
                    if(next==null) processing=false
                    next
                } ?: break
                var result=change(app,request.start,request.prompt)
                // Another locally authorized ADB task may hold the transport temporarily.
                // Retry BUSY only, bounded; never repeat a refusal/authorization failure.
                repeat(20) {
                    if(result==Result.BUSY && synchronized(lifecycleLock) { desired==null }) {
                        Thread.sleep(250)
                        result=change(app,request.start,request.prompt)
                    }
                }
                if(synchronized(lifecycleLock) { desired==null }) runCatching { request.callback(result) }
            }
        }.apply { isDaemon=true; start() }
    }

    internal fun enterPanel(context:Context,token:Any,callback:(Result)->Unit):Boolean {
        val changed=synchronized(lifecycleLock) {
            if(openPanel===token) false else { openPanel=token; true }
        }
        if(!changed) return false
        val mode=DeviceShizukuPreference(context).mode
        // Never elicit an unsolicited first-use RSA prompt.
        if(!authorized(context)) return false
        reconcile(context,mode!=DeviceShizukuPreference.Mode.OFF,false,callback)
        return true
    }

    internal fun selectMode(context:Context,token:Any,mode:DeviceShizukuPreference.Mode,callback:(Result)->Unit) {
        synchronized(lifecycleLock) { openPanel=token }
        DeviceShizukuPreference(context).mode=mode
        reconcile(context,mode!=DeviceShizukuPreference.Mode.OFF,true,callback)
    }

    internal fun leavePanel(context:Context,token:Any) {
        val left=synchronized(lifecycleLock) {
            if(openPanel!==token) false else { openPanel=null; true }
        }
        if(left && DeviceShizukuPreference(context).mode==DeviceShizukuPreference.Mode.AUTO)
            reconcile(context,false,false)
    }

    private fun authorized(context:Context)=File(context.applicationContext.noBackupFilesDir,"local_shizuku_adb/authorized").isFile

    private val marker="__LUNCHER_ADB_DONE__"
    private val base64=AdbBase64 { data -> Base64.encodeToString(data,Base64.NO_WRAP) }

    /** Called only by an explicit UI action, or the previously authorized boot opt-in. */
    fun change(context:Context,start:Boolean,allowPrompt:Boolean):Result {
        if(!Build.MANUFACTURER.equals("NVIDIA",ignoreCase=true) || Build.VERSION.SDK_INT<26) return Result.UNAVAILABLE
        if(!occupied.compareAndSet(false,true)) return Result.BUSY
        val app=context.applicationContext
        val socket=Socket()
        val timedOut=AtomicBoolean(false)
        val watchdog=Thread {
            try { Thread.sleep(if(allowPrompt) 60_000L else 18_000L); timedOut.set(true); socket.close() }
            catch(_:InterruptedException) { Thread.currentThread().interrupt() }
            catch(_:Exception) {}
        }.apply { isDaemon=true; start() }
        var connection:AdbConnection?=null
        try {
            val dir=File(app.noBackupFilesDir,"local_shizuku_adb")
            if(!dir.exists() && (!allowPrompt || !dir.mkdirs())) return Result.UNAVAILABLE
            val privateKey=File(dir,"private.key")
            val publicKey=File(dir,"public.key")
            val crypto=if(privateKey.isFile && publicKey.isFile) AdbCrypto.loadAdbKeyPair(base64,privateKey,publicKey)
            else {
                if(!allowPrompt || privateKey.exists() || publicKey.exists()) return Result.UNAVAILABLE
                AdbCrypto.generateAdbKeyPair(base64).also { it.saveAdbKeyPair(privateKey,publicKey) }
            }
            socket.connect(InetSocketAddress("127.0.0.1",5555),1500)
            socket.soTimeout=if(allowPrompt) 45_000 else 8_000
            val adb=AdbConnection.create(socket,crypto)
            connection=adb
            if(!adb.connect(if(allowPrompt) 45L else 6L,TimeUnit.SECONDS,!allowPrompt)) return Result.UNAVAILABLE
            if(command(adb,"id -u")?.trim()!="2000") return Result.UNAVAILABLE
            if(command(adb,"getprop ro.build.fingerprint")?.trim()!=Build.FINGERPRINT) return Result.UNAVAILABLE
            val own=app.packageName
            if(!Regex("""[A-Za-z][A-Za-z0-9_.]+""").matches(own)) return Result.UNAVAILABLE
            val apk=command(adb,"pm path "+own)?.lineSequence()?.firstOrNull { it.startsWith("package:") }?.substringAfter("package:")?.trim()
            if(apk!=app.applicationInfo.sourceDir) return Result.UNAVAILABLE
            val before=serverPids(adb) ?: return Result.UNCONFIRMED
            if(start && !DeviceShizukuPreference(app).enabled) return Result.UNCONFIRMED
            if(start && before.isEmpty()) {
                val manager=command(adb,"pm path moe.shizuku.privileged.api")?.lineSequence()?.firstOrNull { it.startsWith("package:") }?.substringAfter("package:")?.trim() ?: return Result.UNAVAILABLE
                val installed=runCatching { app.packageManager.getApplicationInfo(DeviceShizukuPreference.MANAGER_PACKAGE,0).sourceDir }.getOrNull()
                if(manager!=installed || !safeApkPath(manager)) return Result.UNAVAILABLE
                val starter=manager.substringBeforeLast('/')+"/lib/arm64/libshizuku.so"
                // The installed official starter executable, with a strictly validated local APK directory.
                command(adb,starter) ?: return Result.UNCONFIRMED
            } else if(!start && before.isNotEmpty()) {
                for(pid in before) {
                    // Recheck the exact shell-owned server immediately before signalling only this PID.
                    val verified=serverPids(adb) ?: return Result.UNCONFIRMED
                    if(pid !in verified) continue
                    command(adb,"kill -TERM "+pid) ?: return Result.UNCONFIRMED
                }
            }
            repeat(4) {
                if(timedOut.get() || Thread.currentThread().isInterrupted) return Result.UNCONFIRMED
                val after=serverPids(adb) ?: return Result.UNCONFIRMED
                if(start && after.isNotEmpty()) {
                    if(allowPrompt) {
                        File(dir,"authorized").writeText("yes")
                        bootCount(app)?.let { DeviceShizukuPreference(app).lastBoot=it }
                    }
                    return Result.RUNNING
                }
                if(!start && after.isEmpty()) return Result.STOPPED
                Thread.sleep(300)
            }
            return Result.UNCONFIRMED
        } catch(_:Exception) {
            return Result.UNAVAILABLE
        } finally {
            watchdog.interrupt()
            runCatching { socket.close() }
            runCatching { connection?.close() }
            occupied.set(false)
        }
    }

    /** Separate explicit opt-in for app stopping; never starts Shizuku. */
    fun autoStopAuthorized(context:Context):Boolean =
        File(context.applicationContext.noBackupFilesDir,"local_shizuku_adb/auto_stop_authorized").isFile

    /** Fixed local command only. An interactive authorization request never stops an app. */
    fun autoStop(context:Context,names:Set<String>,allowPrompt:Boolean,stillHome:()->Boolean):Boolean {
        if(!Build.MANUFACTURER.equals("NVIDIA",ignoreCase=true) || Build.VERSION.SDK_INT<26) return false
        if(allowPrompt && names.isNotEmpty()) return false
        if(!allowPrompt && (!autoStopAuthorized(context) || names.isEmpty() || !stillHome())) return false
        if(!occupied.compareAndSet(false,true)) return false
        val app=context.applicationContext
        val socket=Socket()
        val timedOut=AtomicBoolean(false)
        val watchdog=Thread {
            try { Thread.sleep(if(allowPrompt) 60_000L else 12_000L); timedOut.set(true); socket.close() }
            catch(_:InterruptedException) { Thread.currentThread().interrupt() }
            catch(_:Exception) {}
        }.apply { isDaemon=true; start() }
        var connection:AdbConnection?=null
        try {
            val dir=File(app.noBackupFilesDir,"local_shizuku_adb")
            if(!dir.exists() && (!allowPrompt || !dir.mkdirs())) return false
            val privateKey=File(dir,"private.key")
            val publicKey=File(dir,"public.key")
            val crypto=if(privateKey.isFile && publicKey.isFile) AdbCrypto.loadAdbKeyPair(base64,privateKey,publicKey)
            else {
                if(!allowPrompt || privateKey.exists() || publicKey.exists()) return false
                AdbCrypto.generateAdbKeyPair(base64).also { it.saveAdbKeyPair(privateKey,publicKey) }
            }
            socket.connect(InetSocketAddress("127.0.0.1",5555),1500)
            socket.soTimeout=if(allowPrompt) 45_000 else 8_000
            val adb=AdbConnection.create(socket,crypto)
            connection=adb
            if(!adb.connect(if(allowPrompt) 45L else 6L,TimeUnit.SECONDS,!allowPrompt)) return false
            if(command(adb,"id -u")?.trim()!="2000") return false
            if(command(adb,"getprop ro.build.fingerprint")?.trim()!=Build.FINGERPRINT) return false
            val own=app.packageName
            if(!Regex("""[A-Za-z][A-Za-z0-9_.]+""").matches(own)) return false
            val apk=command(adb,"pm path "+own)?.lineSequence()?.firstOrNull { it.startsWith("package:") }?.substringAfter("package:")?.trim()
            if(apk!=app.applicationInfo.sourceDir) return false
            if(allowPrompt) {
                if(timedOut.get()) return false
                File(dir,"auto_stop_authorized").writeText("yes")
                return true
            }
            val enabled=command(adb,"pm list packages -e --user 0")?.lineSequence()
                ?.map { it.trim().removePrefix("package:") }?.toSet() ?: return false
            for(name in names.sorted()) {
                if(timedOut.get() || !stillHome()) return false
                // Re-check current opt-in and protected packages immediately before each stop.
                if(!AutoStopApps.isSelectedAndEligible(app,name) || name !in enabled ||
                    !AutoStopPolicy.isAllowed(name,own)) continue
                val resumed=command(adb,"dumpsys activity activities | grep -m1 'mResumedActivity:'") ?: return false
                if(!AutoStopPolicy.homeInForeground(resumed,own) || !stillHome()) return false
                if(command(adb,"am force-stop --user 0 "+name)==null) return false
            }
            return true
        } catch(_:Exception) { return false }
        finally {
            watchdog.interrupt()
            runCatching { socket.close() }
            runCatching { connection?.close() }
            occupied.set(false)
        }
    }


    /** Read-only diagnostics on demand, using the existing local ADB authorization. */
    fun exitHistory(context:Context):List<ExitHistoryPolicy.Entry>? {
        if(!Build.MANUFACTURER.equals("NVIDIA",ignoreCase=true) || Build.VERSION.SDK_INT<30) return null
        if(!occupied.compareAndSet(false,true)) return null
        val app=context.applicationContext
        val socket=Socket()
        val watchdog=Thread {
            try { Thread.sleep(60_000L); socket.close() }
            catch(_:InterruptedException) { Thread.currentThread().interrupt() }
            catch(_:Exception) {}
        }.apply { isDaemon=true; start() }
        var connection:AdbConnection?=null
        try {
            val dir=File(app.noBackupFilesDir,"local_shizuku_adb")
            if(!dir.exists() && !dir.mkdirs()) return null
            val privateKey=File(dir,"private.key")
            val publicKey=File(dir,"public.key")
            val crypto=if(privateKey.isFile && publicKey.isFile) AdbCrypto.loadAdbKeyPair(base64,privateKey,publicKey)
            else {
                if(privateKey.exists() || publicKey.exists()) return null
                AdbCrypto.generateAdbKeyPair(base64).also { it.saveAdbKeyPair(privateKey,publicKey) }
            }
            socket.connect(InetSocketAddress("127.0.0.1",5555),1500)
            socket.soTimeout=45_000
            val adb=AdbConnection.create(socket,crypto)
            connection=adb
            if(!adb.connect(45L,TimeUnit.SECONDS,false)) return null
            if(command(adb,"id -u")?.trim()!="2000") return null
            if(command(adb,"getprop ro.build.fingerprint")?.trim()!=Build.FINGERPRINT) return null
            val own=app.packageName
            if(!Regex("""[A-Za-z][A-Za-z0-9_.]+""").matches(own)) return null
            val apk=command(adb,"pm path "+own)?.lineSequence()?.firstOrNull { it.startsWith("package:") }?.substringAfter("package:")?.trim()
            if(apk!=app.applicationInfo.sourceDir) return null
            val result=command(adb,ExitHistoryPolicy.COMMAND) ?: return null
            return ExitHistoryPolicy.parse(result)
        } catch(_:Exception) { return null }
        finally {
            watchdog.interrupt()
            runCatching { socket.close() }
            runCatching { connection?.close() }
            occupied.set(false)
        }
    }

    private fun safeApkPath(path:String)=path.startsWith("/data/app/") && path.endsWith("/base.apk") &&
        Regex("""/[A-Za-z0-9_./~+=-]+""").matches(path) && !path.contains("..")

    /** Package/process arguments are generated above only; no public shell interface. */
    private fun command(adb:AdbConnection,command:String):String? {
        val stream=adb.open("shell:"+command+"; printf '\\n"+marker+"%s\\n' \$?")
        try {
            val out=StringBuilder()
            while(out.length<32768) {
                val chunk=stream.read()
                out.append(chunk.toString(Charsets.UTF_8))
                val end=out.indexOf(marker)
                if(end>=0) {
                    val exit=out.substring(end+marker.length).trim().toIntOrNull()
                    if(exit!=null) return if(exit==0) out.substring(0,end).trim() else null
                }
            }
            return null
        } finally { runCatching { stream.close() } }
    }

    private fun serverPids(adb:AdbConnection):Set<Int>? {
        val output=command(adb,"ps -A -o PID,USER,NAME") ?: return null
        return parseServerPids(output)
    }
    internal fun parseServerPids(output:String):Set<Int>? {
        val lines=output.lineSequence().map { it.trim() }.filter { it.isNotEmpty() }.toList()
        if(lines.firstOrNull()?.split(Regex("""\s+"""))!=listOf("PID","USER","NAME")) return null
        return lines.drop(1).mapNotNull { line ->
            val parts=line.split(Regex("""\s+"""),limit=3)
            if(parts.size==3 && parts[1]=="shell" && parts[2]=="shizuku_server") parts[0].toIntOrNull()?.takeIf { it>1 } else null
        }.toSet()
    }

    private fun bootCount(app:Context):Int?=runCatching { Settings.Global.getInt(app.contentResolver,Settings.Global.BOOT_COUNT) }.getOrNull()

    /** No service, alarm or polling; once after a different boot, on actual Home foreground. */
    fun onLauncherForeground(context:Context) {
        val app=context.applicationContext
        val pref=DeviceShizukuPreference(app)
        val authorized=authorized(app)
        val active=synchronized(lifecycleLock) { openPanel }
        if(active!=null) leavePanel(app,active)
        val boot=bootCount(app) ?: return
        if(!authorized || pref.mode!=DeviceShizukuPreference.Mode.ALWAYS || pref.lastBoot==boot || !bootAttempted.compareAndSet(false,true)) return
        pref.lastBoot=boot
        reconcile(app,true,false)
    }
}
