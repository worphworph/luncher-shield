package com.luncher.launcher.settings

import android.app.Activity
import android.app.ActivityManager
import android.app.AppOpsManager
import android.app.usage.StorageStatsManager
import android.app.usage.UsageStatsManager
import android.content.pm.PackageManager
import java.util.UUID
import android.content.Context
import android.content.ComponentName
import android.content.pm.ApplicationInfo
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.RectF
import android.graphics.drawable.ColorDrawable
import android.graphics.Paint
import android.os.Build
import android.os.Bundle
import android.os.Debug
import android.os.PowerManager
import android.os.Process
import android.os.StatFs
import android.os.SystemClock
import android.os.storage.StorageManager
import android.provider.Settings
import android.text.TextUtils
import android.view.Gravity
import android.view.InputDevice
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.luncher.domain.appearance.ColorRoles
import com.luncher.launcher.ui.AdaptiveTheme
import com.luncher.launcher.ui.ListEntry
import com.luncher.launcher.ui.LuncherAlertDialogBuilder
import com.luncher.launcher.ui.PopupAppearance
import com.luncher.launcher.ui.roundRect
import com.luncher.launcher.ui.stateColors
import com.luncher.domain.appearance.adaptiveContrast
import com.luncher.domain.appearance.adaptiveForeground
import org.json.JSONArray
import org.json.JSONObject
import java.text.DateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.ExecutorService
import java.util.concurrent.Future
import kotlin.math.roundToInt

/** On-demand local diagnostics. No alarm, service, polling, network call or background history collection. */
class DeviceStatusActivity : Activity() {
    private data class Disk(val id:String,val name:String,val total:Long?,val free:Long?)
    private data class Snapshot(val at:Long,val ramTotal:Long,val ramAvailable:Long,val ownPss:Long,val disks:List<Disk>,
                                val thermal:String,val remote:String,val uptime:Long)
    private data class AppSpace(val name:String,val packageName:String,val bytes:Long?,val cache:Long?,val volume:String,
        val code:Long?,val data:Long?,val system:Boolean?,val enabled:Boolean?,val lastUsed:Long?)
    private data class InventoryReport(val apps:List<AppSpace>,val access:Boolean,val complete:Boolean)
    private enum class AppSort { SIZE, RECENT, OLDEST, NAME }
    private enum class AppFilter { ALL, USER, SYSTEM, UNKNOWN }
    private enum class Page { OVERVIEW, ADVANCED, STORAGE, PROCESSES }
    private sealed class PageRead {
        data class Overview(val snapshot:Snapshot,val samples:List<JSONObject>):PageRead()
        data class Advanced(val result:AdvancedDiagnostics.Result):PageRead()
        data class Storage(val report:InventoryReport):PageRead()
        data class Apps(val report:InventoryReport):PageRead()
        data class Processes(val report:ProcessReport):PageRead()
    }
    private data class ManagedApp(val packageName:String,val label:String,val pss:Long?,val keyboard:Boolean,val cachedCandidate:Boolean)
    private data class ProcessGroup(val key:String,val label:String,val pss:Long?,val samples:List<AdvancedDiagnostics.ProcessSample>,val app:ManagedApp?)
    private data class ProcessReport(val apps:List<ManagedApp>,val pssAvailable:Boolean,val groups:List<ProcessGroup>)
    private lateinit var root:LinearLayout
    private lateinit var toolbar:LinearLayout
    private lateinit var subheading:TextView
    private lateinit var dashboard:LinearLayout
    private lateinit var scroll:ScrollView
    private lateinit var tabs:List<ListEntry>
    private var page=Page.OVERVIEW
    private var snapshot:Snapshot?=null
    private var samples:List<JSONObject> = emptyList()
    private var advancedResult:AdvancedDiagnostics.Result?=null
    private var storageRows:List<AppSpace> = emptyList()
    private var managerRows:List<AppSpace> = emptyList()
    private var managerLoaded=false
    private var managerComplete=false
    private var storageComplete=false
    private var ramMode=0 // Memory, sensors, history
    private var storageMode=0 // Summary, all apps, volumes
    private var managerApps=true
    private var appSort=AppSort.SIZE
    private var appFilter=AppFilter.ALL
    private var storagePage=0
    private var volumePage=0
    private var managerPage=0
    private var processPage=0
    private var storageAccess=false
    private var storageLoaded=false
    private var processReport:ProcessReport?=null
    private var playbackReview=false
    private var restartRequested=false
    private var authorizationPending=false
    private val shizuku by lazy { if(Build.VERSION.SDK_INT>=26) DeviceShizukuClient(this,::onShizukuChanged) else null }
    private var busy=false
    private var failure=false
    private var pool:ExecutorService?=null
    private var task:Future<*>?=null
    private var generation=0
    private val theme by lazy { ScreenTheme(graph.appearanceSettings) { render() } }
    private val menu get()=PopupAppearance.read(this)
    private val roles:ColorRoles get()=menu.roles(theme.roles)
    private val history get()=getSharedPreferences("device_status_history",Context.MODE_PRIVATE)
    private val gap:Int get()=dp((12+menu.rowSpacingDp/4).coerceIn(8,16))
    private val actualRoot:Int get()=composite(menu.background,theme.roles.screen)
    private val actualCard:Int get()=composite(menu.raisedSurface,actualRoot)
    private val rootText:Int get()=readable(menu.foreground,actualRoot,4.5)
    private val cardText:Int get()=readable(menu.foreground,actualCard,4.5)
    private val chartTrack:Int get()=composite(alpha(cardText,.18f),actualCard)

    override fun onCreate(state:Bundle?) {
        super.onCreate(state)
        AdaptiveTheme.initialize(this)
        root=column().apply {
            setPadding(dp(28),dp(14),dp(28),dp(14))
        }
        root.addView(label("Device Status",27f,rootText))
        toolbar=LinearLayout(this).apply { orientation=LinearLayout.HORIZONTAL }
        tabs=listOf(
            action("Overview") { select(Page.OVERVIEW) },
            action("RAM & sensors") { select(Page.ADVANCED) },
            action("App storage") { select(Page.STORAGE) },
            action("Apps & processes") { select(Page.PROCESSES) },
            action("Refresh") { readPage() }
        )
        tabs.forEachIndexed { i,tab ->
            tab.id=View.generateViewId()
            toolbar.addView(tab,LinearLayout.LayoutParams(0,-2,1f).apply { if(i>0) marginStart=gap })
        }
        root.addView(toolbar)
        subheading=label("",14f,rootText)
        root.addView(subheading,LinearLayout.LayoutParams(-1,-2).apply { topMargin=dp(4) })
        dashboard=column().apply { setPadding(0,dp(2),0,dp(8)) }
        scroll=ScrollView(this).apply {
            id=View.generateViewId()
            isFillViewport=true
            isFocusable=true
            isVerticalScrollBarEnabled=true
            addView(dashboard)
        }
        root.addView(scroll,LinearLayout.LayoutParams(-1,0,1f))
        tabs.forEachIndexed { i,tab ->
            if(i>0) tab.nextFocusLeftId=tabs[i-1].id
            if(i<tabs.lastIndex) tab.nextFocusRightId=tabs[i+1].id
            tab.nextFocusDownId=scroll.id
        }
        setContentView(root)
        render()
        tabs.first().requestFocus()
    }

    override fun onStart() {
        super.onStart()
        pool=Executors.newSingleThreadExecutor()
        theme.start()
        shizuku?.start()
        readPage()
    }

    override fun onResume() {
        super.onResume()
        if(::root.isInitialized) render()
    }

    override fun onStop() {
        generation++
        task?.cancel(true)
        shizuku?.stop()
        task=null
        pool?.shutdownNow()
        pool=null
        theme.stop()
        super.onStop()
        if(restartRequested) {
            restartRequested=false
            // Finish the Activity lifecycle first: Android flushes outstanding SharedPreferences
            // apply() writes before completing its stop transition. No settings are changed here.
            Handler(Looper.getMainLooper()).post { Process.killProcess(Process.myPid()) }
        }
    }

    @Suppress("DEPRECATION", "OVERRIDE_DEPRECATION")
    override fun onBackPressed() {
        if(page==Page.STORAGE && storageMode!=0) { storageMode=0; storagePage=0; render(); return }
        if(page==Page.ADVANCED && ramMode!=0) { ramMode=0; render(); return }
        if(page==Page.PROCESSES && !managerApps) { managerApps=true; processPage=0; if(managerLoaded) render() else readPage(); return }
        if(page!=Page.OVERVIEW) {
            select(Page.OVERVIEW)
            tabs.first().requestFocus()
        } else super.onBackPressed()
    }

    private fun select(next:Page) {
        if(page==next) return
        page=next
        scroll.scrollTo(0,0)
        scroll.nextFocusUpId=tabs[next.ordinal].id
        if(next==Page.OVERVIEW && snapshot!=null) {
            generation++
            task?.cancel(true)
            shizuku?.cancel()
            task=null
            busy=false
            failure=false
            render()
        } else readPage()
    }

    /** Only the selected page is read. Entering Overview never scans installed apps or dumps processes. */
    private fun readPage() {
        val service=pool ?: return
        task?.cancel(true)
        shizuku?.cancel()
        val request=++generation
        val selected=page
        failure=false
        busy=true
        if(selected==Page.ADVANCED) advancedResult=null
        if(selected==Page.STORAGE && storageMode!=2) storageLoaded=false
        if(selected==Page.PROCESSES) { if(managerApps) managerLoaded=false else processReport=null }
        val readingManagerApps=managerApps
        val readingStorageMode=storageMode
        render()
        task=service.submit(Runnable {
            val value=runCatching {
                when(selected) {
                    Page.OVERVIEW -> collect().let { PageRead.Overview(it,if(!Thread.currentThread().isInterrupted) diagnosticOrNull("snapshot history") { record(it) }.orEmpty() else emptyList()) }
                    Page.ADVANCED -> PageRead.Advanced(readAdvanced())
                    Page.STORAGE -> if(readingStorageMode==2) PageRead.Overview(collect(),samples) else PageRead.Storage(scanApps())
                    Page.PROCESSES -> if(readingManagerApps) PageRead.Apps(scanApps()) else PageRead.Processes(readProcessReport())
                }
            }
            if(Thread.currentThread().isInterrupted) return@Runnable
            value.exceptionOrNull()?.let { reportDiagnosticFailure("page "+selected.name,it) }
            runOnUiThread {
                if(generation!=request || pool==null || page!=selected) return@runOnUiThread
                busy=false
                failure=value.isFailure
                when(val loaded=value.getOrNull()) {
                    is PageRead.Overview -> { snapshot=loaded.snapshot; samples=loaded.samples }
                    is PageRead.Advanced -> advancedResult=loaded.result
                    is PageRead.Storage -> { storageAccess=loaded.report.access; storageRows=loaded.report.apps; storageComplete=loaded.report.complete; storageLoaded=true }
                    is PageRead.Apps -> { managerRows=loaded.report.apps; managerComplete=loaded.report.complete; managerLoaded=true }
                    is PageRead.Processes -> processReport=loaded.report
                    null -> Unit
                }
                render()
            }
        })
    }

    private fun openUsageAccess() {
        if(Build.VERSION.SDK_INT>=26) runCatching { startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS)) }
            .onFailure { Toast.makeText(this,"Usage access settings are not available on this device",Toast.LENGTH_LONG).show() }
        else Toast.makeText(this,"Requires Android 8 or newer",Toast.LENGTH_SHORT).show()
    }

    private fun collect():Snapshot {
        val memory=diagnosticOrNull("device RAM") {
            val manager=checkNotNull(getSystemService(ActivityManager::class.java))
            ActivityManager.MemoryInfo().also(manager::getMemoryInfo)
        }
        val pss=diagnosticOrNull("Luncher PSS") { Debug.MemoryInfo().also { Debug.getMemoryInfo(it) }.totalPss.toLong()*1024 }
            ?.takeIf { it>=0L } ?: -1L
        val disks=mutableListOf<Disk>()
        fun disk(id:String,name:String,path:String?):Disk {
            val stats=path?.let { p -> diagnosticOrNull("volume capacity") {
                StatFs(p).let { it.totalBytes to it.availableBytes }
            } }
            return Disk(id,name,stats?.first?.takeIf { it>0L },stats?.second)
        }
        disks+=disk("internal","Internal storage",diagnosticOrNull("internal storage path") { filesDir.path })
        val storage=diagnosticOrNull("storage service") { getSystemService(StorageManager::class.java) }
        if (Build.VERSION.SDK_INT>=30) {
            val volumes=diagnosticOrNull("storage volume enumeration") { storage?.storageVolumes }
            if(volumes==null) disks+=Disk("external-unavailable","USB / external volumes unavailable",null,null)
            else for((index,vol) in volumes.withIndex()) {
                val external=diagnosticOrNull("volume type") { vol.isRemovable || !vol.isPrimary && !vol.isEmulated }
                if(external==false) continue
                if(external==null) {
                    disks+=Disk("volume-"+index,"Storage volume details unavailable",null,null)
                    continue
                }
                val name=diagnosticOrNull("volume description") { vol.getDescription(this) } ?: "Volume "+(index+1)
                val id=diagnosticOrNull("volume identifier") { vol.uuid } ?: "external:"+index
                val path=diagnosticOrNull("volume directory") { vol.directory?.path }
                disks+=disk(id,"USB / external · "+name,path)
            }
        } else if(Build.VERSION.SDK_INT>=24) {
            val paths=diagnosticOrNull("external files enumeration") { getExternalFilesDirs(null).filterNotNull() }
            if(paths==null || storage==null) disks+=Disk("external-unavailable","USB / external volumes unavailable",null,null)
            else for ((index,file) in paths.withIndex()) {
                val volume=diagnosticOrNull("external volume") { storage.getStorageVolume(file) } ?: continue
                if (diagnosticOrNull("external volume type") { volume.isRemovable }!=true) continue
                val name=diagnosticOrNull("volume description") { volume.getDescription(this) } ?: "Volume "+(index+1)
                val id=diagnosticOrNull("volume identifier") { volume.uuid } ?: "external:"+index
                disks+=disk(id,"USB / external · "+name,file.path)
            }
        }
        val thermalStatus=if(Build.VERSION.SDK_INT>=29) diagnosticOrNull("thermal status") {
            when(checkNotNull(getSystemService(PowerManager::class.java)).currentThermalStatus) {
                PowerManager.THERMAL_STATUS_NONE -> "No throttling reported"
                PowerManager.THERMAL_STATUS_LIGHT -> "Light"
                PowerManager.THERMAL_STATUS_MODERATE -> "Moderate"
                PowerManager.THERMAL_STATUS_SEVERE -> "Severe"
                PowerManager.THERMAL_STATUS_CRITICAL -> "Critical"
                PowerManager.THERMAL_STATUS_EMERGENCY -> "Emergency"
                PowerManager.THERMAL_STATUS_SHUTDOWN -> "Shutdown"
                else -> "Unavailable"
            }
        } ?: "Unavailable" else "Unavailable"
        val cpuTemperature=if(Build.VERSION.SDK_INT>=24) diagnosticOrNull("public CPU sensor") {
            getSystemService(android.os.HardwarePropertiesManager::class.java)?.getDeviceTemperatures(
                android.os.HardwarePropertiesManager.DEVICE_TEMPERATURE_CPU,
                android.os.HardwarePropertiesManager.TEMPERATURE_CURRENT
            )?.filter { it.isFinite() && it > 0 && it < 150 }?.maxOrNull()
        } else null
        val thermal=thermalStatus + if(cpuTemperature==null) " · °C unavailable" else " · CPU "+String.format(Locale.ROOT,"%.1f °C",cpuTemperature)
        val remote=diagnosticOrNull("remote battery") {
            if(Build.VERSION.SDK_INT>=31) InputDevice.getDeviceIds().asSequence().mapNotNull { id ->
                diagnosticOrNull("input battery") {
                    val device=InputDevice.getDevice(id) ?: return@diagnosticOrNull null
                    val battery=device.batteryState
                    if (!device.isExternal || !battery.isPresent || !battery.capacity.isFinite() || battery.capacity !in 0f..1f) null
                    else device.name+" · "+(battery.capacity*100).toInt()+"%"
                }
            }.toList().takeIf { it.isNotEmpty() }?.joinToString("\n")
            else ShieldRemoteBattery.read(this)?.let { "NVIDIA SHIELD Remote · $it% (last reported)" }
        } ?: "Battery level unavailable"
        return Snapshot(System.currentTimeMillis(),memory?.totalMem ?: 0L,memory?.availMem ?: -1L,pss,disks.distinctBy { it.id },thermal,remote,SystemClock.elapsedRealtime())
    }

    private fun readAdvanced(includeCpu:Boolean=false):AdvancedDiagnostics.Result {
        val via=shizuku?.read(includeCpu)
        if(Thread.currentThread().isInterrupted) return via ?: AdvancedDiagnostics.Result(false,false,null,null)
        val access=hasUsageAccess()
        if(via?.processes!=null && via.temperatures!=null) return via.copy(remoteBattery=via.remoteBattery ?: ShieldRemoteBattery.read(this))
        val fallback=diagnosticOrNull("advanced diagnostics") { AdvancedDiagnostics.read(this,access,includeCpu) }
            ?: AdvancedDiagnostics.Result(diagnosticOrNull("DUMP permission fallback") { checkPermission("android.permission.DUMP",Process.myPid(),Process.myUid())==android.content.pm.PackageManager.PERMISSION_GRANTED }==true,access,null,null)
        val remote=via?.remoteBattery ?: ShieldRemoteBattery.read(this)
        return if(via==null) fallback.copy(remoteBattery=remote) else via.copy(temperatures=via.temperatures ?: fallback.temperatures,
            processes=via.processes ?: fallback.processes,cachedPackages=if(via.processes!=null) via.cachedPackages else fallback.cachedPackages,
            samples=if(via.samples.isNotEmpty()) via.samples else fallback.samples,accounting=via.accounting ?: fallback.accounting,remoteBattery=remote)
    }

    private fun onShizukuChanged() {
        if(pool==null || page==Page.OVERVIEW) return
        if(authorizationPending && shizuku?.status()==DeviceShizukuClient.Status.AUTHORIZED) {
            authorizationPending=false
            readPage()
        } else {
            authorizationPending=false
            if(!busy) render()
        }
    }

    private fun authorizeShizuku() {
        val client=shizuku ?: return
        authorizationPending=true
        if(!client.requestPermission()) {
            authorizationPending=false
            Toast.makeText(this,"Open Shizuku manager to allow Luncher, then select Refresh.",Toast.LENGTH_LONG).show()
        }
    }

    /** No permission prompt or service bind here; only the explicit button authorizes. */
    private fun drawShizukuConnection() {
        val status=shizuku?.status()
        if(status==DeviceShizukuClient.Status.AUTHORIZED) return
        full(card("Optional Shizuku (ADB)").apply {
            when(status) {
                DeviceShizukuClient.Status.NEED_PERMISSION -> {
                    addView(label("Shizuku is running. Authorize to read per-app RAM and explicitly stop selected applications.",15f,cardText))
                    addView(action("Authorize Shizuku",cardText,::authorizeShizuku))
                }
                DeviceShizukuClient.Status.UNSUPPORTED -> addView(label("Requires Shizuku 13+ started through ADB (not root). Direct diagnostics remain available.",15f,cardText))
                else -> addView(label("Shizuku is not available. Start its server in Shizuku, then select Refresh. Direct diagnostics remain available.",15f,cardText))
            }
        })
    }

    private fun hasUsageAccess():Boolean {
        if (Build.VERSION.SDK_INT<26) return false
        return runCatching { checkNotNull(getSystemService(AppOpsManager::class.java)).checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS,Process.myUid(),packageName)==AppOpsManager.MODE_ALLOWED }.getOrDefault(false)
    }
    private fun scanApps():InventoryReport {
        val access=hasUsageAccess()
        val stats=if(Build.VERSION.SDK_INT>=26 && access) diagnosticOrNull("storage stats") { getSystemService(StorageStatsManager::class.java) } else null
        val pm=packageManager
        val local=diagnosticOrNull("visible applications") { pm.getInstalledApplications(0) }.orEmpty().associateBy { it.packageName }
        val shell=shizuku?.inventory()
        val all=shell ?: local.values.map { app -> DeviceInventory.Package(app.packageName,app.uid,
            (app.flags and (ApplicationInfo.FLAG_SYSTEM or ApplicationInfo.FLAG_UPDATED_SYSTEM_APP))!=0,app.enabled,null) }
        val uidCount=all.filter { it.uid!=null }.groupingBy { it.uid }.eachCount()
        val used=if(access && Build.VERSION.SDK_INT>=23) diagnosticOrNull("recent usage") {
            val now=System.currentTimeMillis()
            getSystemService(UsageStatsManager::class.java)?.queryUsageStats(UsageStatsManager.INTERVAL_BEST,now-90L*86_400_000,now)
                .orEmpty().groupBy { it.packageName }.mapValues { (_,values) -> values.maxOf { it.lastTimeUsed }.takeIf { it>0 } }
        }.orEmpty() else emptyMap()
        val rows=mutableListOf<AppSpace>()
        for(entry in all) {
            if(Thread.currentThread().isInterrupted) break
            val app=local[entry.name] ?: runCatching { pm.getApplicationInfo(entry.name,0) }.getOrNull()
            val name=app?.let { runCatching { it.loadLabel(pm).toString() }.getOrNull() } ?: entry.name
            val uuid=if(Build.VERSION.SDK_INT>=26 && app!=null) app.storageUuid ?: StorageManager.UUID_DEFAULT
                else when(entry.volume) { "internal"->StorageManager.UUID_DEFAULT; null->null; else->runCatching { UUID.fromString(entry.volume) }.getOrNull() }
            val measured=if(uuid!=null && stats!=null) runCatching { stats.queryStatsForPackage(uuid,entry.name,Process.myUserHandle()) }.getOrNull()
                ?: if(entry.uid!=null && uidCount[entry.uid]==1) runCatching { stats.queryStatsForUid(uuid,entry.uid) }.getOrNull() else null
                else null
            val code=measured?.appBytes?.takeIf { it>=0 }
            val data=measured?.dataBytes?.takeIf { it>=0 }
            val bytes=if(code!=null && data!=null && Long.MAX_VALUE-code>=data) code+data else null
            val cache=measured?.cacheBytes?.takeIf { it>=0 }
            val system=app?.let { (it.flags and (ApplicationInfo.FLAG_SYSTEM or ApplicationInfo.FLAG_UPDATED_SYSTEM_APP))!=0 } ?: entry.system
            val volume=if(Build.VERSION.SDK_INT>=26 && uuid==StorageManager.UUID_DEFAULT) "Internal" else if(uuid!=null) "USB / adopted" else "Volume unavailable"
            rows+=AppSpace(name,entry.name,bytes,cache,volume,code,data,system,app?.enabled ?: entry.enabled,used[entry.name])
        }
        return InventoryReport(rows,access,shell!=null)
    }

    /** History consists solely of the last 40 explicit openings/refreshes; no app activity or names saved. */
    private fun record(s:Snapshot):List<JSONObject> {
        val old=runCatching { JSONArray(history.getString("snapshots","[]")) }.getOrDefault(JSONArray())
        val now=JSONObject().put("at",s.at)
        if(s.ramTotal>0 && s.ramAvailable in 0L..s.ramTotal) now.put("ram",fraction(s.ramTotal,s.ramAvailable).toDouble())
        val disks=JSONObject()
        for(d in s.disks) if(d.total!=null && d.free!=null && d.total>0 && d.free in 0L..d.total) disks.put(d.id,fraction(d.total,d.free).toDouble())
        now.put("disks",disks)
        val list=(0 until old.length()).mapNotNull { old.optJSONObject(it) }.takeLast(39)+now
        val array=JSONArray(); list.forEach { array.put(it) }
        history.edit().putString("snapshots",array.toString()).apply()
        return list
    }

    /** All visual values are from the current menu/profile; the only dimensions are layout metrics. */
    private fun render() {
        if(!::root.isInitialized) return
        val previousScroll=scroll.scrollY
        window.setBackgroundDrawable(ColorDrawable(theme.roles.screen))
        root.background=roundRect(actualRoot,menu.corner(this))
        (root.getChildAt(0) as TextView).setTextColor(rootText)
        tabs.forEachIndexed { index,tab ->
            tab.isActivated=index==page.ordinal
            tab.style(roles)
            (tab.getChildAt(0) as TextView).setTextColor(stateColors(rootText,roles.inverseOnSurface))
        }
        subheading.setTextColor(rootText)
        subheading.text=when {
            busy -> "Reading this page…"
            failure -> "Could not refresh this page"
            page==Page.OVERVIEW -> snapshot?.let { DateFormat.getDateTimeInstance().format(Date(it.at))+" · On-demand snapshot" } ?: "No snapshot yet"
            page==Page.ADVANCED -> (if(shizuku?.status()==DeviceShizukuClient.Status.AUTHORIZED) "Shizuku ADB" else "Optional ADB permission")+" · Local, on-demand only"
            page==Page.PROCESSES -> (if(shizuku?.status()==DeviceShizukuClient.Status.AUTHORIZED) "Shizuku ADB · Confirm selected Force stop" else "App info · Review only")+"; no automatic stops"
            else -> "App storage · Installed inventory and measured sizes"
        }
        dashboard.removeAllViews()
        scroll.nextFocusUpId=tabs[page.ordinal].id
        if(page!=Page.OVERVIEW) drawShizukuConnection()
        when(page) {
            Page.OVERVIEW -> snapshot?.let { drawOverview(it,samples) } ?: emptyCard(if(busy) "Reading RAM and volumes…" else "Select Refresh to read device status.")
            Page.ADVANCED -> drawAdvancedSections()
            Page.STORAGE -> drawStorageSections()
            Page.PROCESSES -> drawManagerSections()
        }
        PopupAppearance.applyFonts(root,menu)
        // Keep position through an asynchronous read or theme change; changing tabs resets it.
        val renderedGeneration=generation
        val renderedPage=page
        if(previousScroll>0) scroll.post { if(generation==renderedGeneration && page==renderedPage) scroll.scrollTo(0,previousScroll) }
    }

    /** Compact overview: only primary categories and a short device strip; details live in their tabs. */
    private fun drawOverview(s:Snapshot, history:List<JSONObject>) {
        val cards=mutableListOf<LinearLayout>()
        cards+=resourceCard("RAM","Available",s.ramTotal.takeIf { it>0 },s.ramAvailable.takeIf { s.ramTotal>0 },
            emptyList(),"Luncher PSS · "+(s.ownPss.takeIf { it>=0L }?.let(::bytes) ?: "Unavailable"),0,true)
        for((index,disk) in s.disks.take(2).withIndex()) {
            cards+=resourceCard(disk.name,"Free",disk.total,disk.free,emptyList(),null,
                if(disk.id=="internal") 1 else 2+index.coerceAtLeast(1).minus(1)%3,true)
        }
        val widthDp=resources.displayMetrics.widthPixels/resources.displayMetrics.density
        val columns=if(widthDp>=850 && menu.textScalePercent<=120) 3 else 2
        for(i in cards.indices step columns) grid(cards.subList(i,minOf(i+columns,cards.size)),columns)
        full(card("Device").apply {
            addView(label(Build.MODEL+" · Android "+Build.VERSION.RELEASE+" · Uptime "+(s.uptime/86_400_000)+"d "+(s.uptime/3_600_000%24)+"h",17f,cardText))
            if(s.disks.size>2) addView(action("All volumes ("+s.disks.size+")",cardText) {
                storageMode=2; select(Page.STORAGE)
            })
        })
    }

    private fun grid(cards:List<LinearLayout>,columns:Int) {
        val row=LinearLayout(this).apply {
            orientation=LinearLayout.HORIZONTAL
            for(index in 0 until columns) addView(cards.getOrNull(index) ?: View(this@DeviceStatusActivity),
                LinearLayout.LayoutParams(0,-2,1f).apply { if(index>0) marginStart=gap })
        }
        dashboard.addView(row,LinearLayout.LayoutParams(-1,-2).apply { topMargin=gap })
    }

    private fun resourceCard(title:String, freeLabel:String,total:Long?,free:Long?,history:List<Float?>,detail:String?,category:Int,compact:Boolean=false):LinearLayout =
        card(title).apply {
            if(total==null || free==null || total<=0L || free !in 0L..total) {
                addView(label("Capacity unavailable",21f,cardText))
                return@apply
            }
            val used=fraction(total,free)
            val dataColor=DeviceChartColors.category(actualCard,category)
            val row=LinearLayout(this@DeviceStatusActivity).apply {
                orientation=LinearLayout.HORIZONTAL
                gravity=Gravity.CENTER_VERTICAL
            }
            val gaugeSize=dp(((if(compact) 68 else 104)*menu.textScalePercent.coerceIn(100,125)/100))
            val gauge=FrameLayout(this@DeviceStatusActivity).apply {
                setBackgroundColor(actualCard)
                val pct=((used*100).roundToInt()).toString()+"%"
                addView(Gauge(this@DeviceStatusActivity,used,dataColor,chartTrack),FrameLayout.LayoutParams(-1,-1))
                addView(label(pct,if(compact) 15f else 19f,adaptiveForeground(actualCard)).apply { gravity=Gravity.CENTER; setPadding(0,0,0,0) },FrameLayout.LayoutParams(-1,-1))
                contentDescription=pct+" used"
            }
            row.addView(gauge,LinearLayout.LayoutParams(gaugeSize,gaugeSize).apply { marginEnd=gap })
            val numbers=column().apply {
                gravity=Gravity.CENTER_VERTICAL
                addView(label(bytes(free.coerceIn(0,total)),if(compact) 20f else 25f,cardText))
                addView(label(freeLabel,14f,cardText))
                addView(label("Used "+bytes((total-free).coerceIn(0,total))+"  /  "+bytes(total),15f,cardText))
                if(detail!=null) addView(label(detail,14f,cardText))
            }
            row.addView(numbers,LinearLayout.LayoutParams(0,-2,1f))
            addView(row)
            val available=history.count { it!=null }
            if(!compact && available>1) {
                addView(Sparkline(this@DeviceStatusActivity,history,dataColor,chartTrack),LinearLayout.LayoutParams(-1,dp(32)).apply { topMargin=dp(6) })
                addView(label("Used · 0–100% · "+available+" readings",12f,cardText))
            } else if(!compact) addView(label("Used · First snapshot",12f,cardText))
        }

    private fun secondaryTabs(names:List<String>,selected:Int,tagPrefix:String="subtab",choose:(Int)->Unit) {
        val row=LinearLayout(this).apply {
            orientation=LinearLayout.HORIZONTAL
            for((index,name) in names.withIndex()) {
                val button=action(name,rootText) { choose(index); dashboard.findViewWithTag<View>(tagPrefix+"-"+index)?.requestFocus() }
                button.tag=tagPrefix+"-"+index
                button.isActivated=index==selected
                addView(button,LinearLayout.LayoutParams(0,-2,1f).apply { if(index>0) marginStart=gap })
            }
        }
        dashboard.addView(row)
    }
    private fun drawAdvancedSections() {
        secondaryTabs(listOf("Memory","Sensors","History"),ramMode) { ramMode=it; scroll.scrollTo(0,0); render() }
        if(ramMode==2) {
            val s=snapshot
            if(s==null) emptyCard("Open Overview first to collect a RAM snapshot.")
            else full(resourceCard("RAM history","Available",s.ramTotal,s.ramAvailable,
                samples.map { it.optDouble("ram").toFloat().takeIf(Float::isFinite) },"Last "+samples.size+" on-demand readings",0))
            return
        }
        val result=advancedResult
        if(result==null) { emptyCard(if(busy) "Reading temperatures and PSS…" else "Select Refresh for advanced diagnostics."); return }
        if(ramMode==1) drawSensors(result) else drawAdvanced(result)
    }
    private fun drawSensors(result:AdvancedDiagnostics.Result) {
        fun temperature(value:Float?)=value?.let { String.format(Locale.ROOT,"%.1f °C",it) } ?: "Unavailable"
        val cpu=card("CPU temperature").apply { addView(label(temperature(result.temperatures?.cpu),28f,cardText)) }
        val gpu=card("GPU temperature").apply { addView(label(temperature(result.temperatures?.gpu),28f,cardText)) }
        val fan=card("Fan cooling state").apply {
            addView(label(result.temperatures?.fanState?.toString() ?: "Unavailable",25f,cardText))
            addView(label("HAL state · Not RPM",13f,cardText))
        }
        val remote=card("SHIELD remote battery").apply {
            addView(label(result.remoteBattery?.let { "$it% (last reported)" } ?: "Unavailable",24f,cardText))
            if(result.remoteBattery==null) {
                addView(label("System did not expose a percentage.",14f,cardText))
                addView(action("SHIELD Accessories",cardText,::openAccessories))
            }
        }
        pair(cpu,gpu); pair(fan,remote)
    }
    private fun openAccessories() {
        val intent=packageManager.getLeanbackLaunchIntentForPackage("com.nvidia.shieldtech.accessoryui")
            ?: packageManager.getLaunchIntentForPackage("com.nvidia.shieldtech.accessoryui")
        if(intent!=null) runCatching { startActivity(intent) }
            .onFailure { Toast.makeText(this,"Open Settings → SHIELD Accessories",Toast.LENGTH_LONG).show() }
        else Toast.makeText(this,"Open Settings → SHIELD Accessories",Toast.LENGTH_LONG).show()
    }
    private fun drawAdvanced(result:AdvancedDiagnostics.Result) {
        val info=card("Memory accounting")
        if(!result.granted) {
            info.addView(label("Optional system diagnostic permission is not granted.",18f,cardText))
            info.addView(label("Authorize Shizuku above, or grant through ADB and select Refresh.",15f,cardText))
            full(info)
            return
        }
        val accounting=result.accounting
        if(accounting!=null) {
            fun value(n:Long?)=n?.let(::bytes) ?: "—"
            info.addView(label("Android used "+value(accounting.used)+" · Free "+value(accounting.free)+" · Kernel "+value(accounting.kernelUsed),17f,cardText))
            info.addView(label("Cached PSS "+value(accounting.cachedPss)+" · Cached kernel "+value(accounting.cachedKernel)+" · Lost "+value(accounting.lost),14f,cardText))
            full(info)
        }
        if(!result.usageAccess) {
            val access=card("Process RAM")
            access.addView(label("Usage access is additionally required for the system's RAM statistics.",18f,cardText))
            access.addView(action("Grant usage access",cardText,::openUsageAccess))
            pair(access,null)
            return
        }
        val rows=result.processes
        if(rows.isNullOrEmpty()) {
            emptyCard(if(result.viaShizuku) "Shizuku did not return process RAM measurements." else "Process RAM unavailable through direct permission. Authorize Shizuku for a shell read.")
            return
        }
        val pm=packageManager
        data class Named(val title:String,val bytes:Long,val system:Boolean,val process:String)
        val named=rows.map { row ->
            val app=runCatching { pm.getApplicationInfo(row.process,0) }.getOrNull()
            val title=app?.let { runCatching { it.loadLabel(pm).toString() }.getOrNull() } ?: row.process
            val system=app==null || (app.flags and android.content.pm.ApplicationInfo.FLAG_SYSTEM)!=0
            Named(title,row.bytes,system,row.process)
        }
        val duplicateTitles=named.groupingBy { it.title }.eachCount()
        val breakdown=DeviceBreakdown.calculate(named.map { DeviceBreakdown.Entry(if((duplicateTitles[it.title] ?: 0)>1) it.process else it.title,it.bytes) })
        if(breakdown!=null) {
            val appBytes=named.filterNot { it.system }.sumOf { it.bytes }
            val systemBytes=breakdown.total-appBytes
            full(breakdownCard("Process RAM","Share of measured process PSS",breakdown,
                "Applications "+bytes(appBytes)+"  ·  System / unclassified "+bytes(systemBytes)+
                "  ·  Proportional RAM, not total physical RAM"+(if(result.viaShizuku) " · Shizuku" else "")))
        } else emptyCard("Measured process PSS unavailable.")
    }

    private fun drawStorageSections() {
        secondaryTabs(listOf("Summary","All apps","Volumes"),storageMode) { index ->
            storageMode=index; storagePage=0; scroll.scrollTo(0,0)
            if(index==2 && snapshot==null || index!=2 && !storageLoaded) readPage() else render()
        }
        if(storageMode==2) {
            val disks=snapshot?.disks
            if(disks==null) { emptyCard("Select Refresh to read storage volumes."); return }
            val count=maxOf(1,(disks.size+1)/2)
            val current=volumePage.coerceIn(0,count-1)
            for((index,disk) in disks.drop(current*2).take(2).withIndex()) full(resourceCard(disk.name,"Free",disk.total,disk.free,
                emptyList(),null,if(disk.id=="internal") 1 else 2+index%3,true))
            if(count>1) pager(current,count) { volumePage=it; render() }
            return
        }
        if(!storageLoaded) { emptyCard(if(busy) "Reading installed inventory and application sizes…" else "Select Refresh to read applications."); return }
        if(storageMode==1) drawInventory(storageRows,storageComplete,false)
        else drawApps(storageRows,storageAccess)
    }

    private fun drawApps(apps:List<AppSpace>,allowed:Boolean) {
        val measured=apps.filter { it.bytes!=null }
        val breakdown=DeviceBreakdown.calculate(measured.map { DeviceBreakdown.Entry(it.name,it.bytes!!) })
        if(breakdown!=null) {
            full(breakdownCard("Application storage","Share of measured package storage",breakdown,
                "Measured "+measured.size+" / "+apps.size+" packages · Code + data · Not total disk usage",
                { storageMode=1; storagePage=0; render() }))
        } else emptyCard("No package sizes available.")
        full(card(if(storageComplete) "Installed applications" else "Visible applications (partial inventory)").apply {
            addView(label(apps.size.toString()+" listed · "+measured.size+" measured",16f,cardText))
            if(!allowed) addView(action("Grant usage access",cardText,::openUsageAccess))
            addView(action("All apps ("+apps.size+")",cardText) { storageMode=1; storagePage=0; render() })
        })
    }

    private fun drawManagerSections() {
        secondaryTabs(listOf("Apps","Processes"),if(managerApps) 0 else 1) { index ->
            managerApps=index==0; managerPage=0; processPage=0
            if((managerApps && managerLoaded) || (!managerApps && processReport!=null)) render() else readPage()
        }
        if(managerApps) {
            if(managerLoaded) drawInventory(managerRows,managerComplete,true)
            else emptyCard(if(busy) "Reading installed applications…" else "Select Refresh for installed application inventory.")
        } else drawProcesses(processReport)
    }

    private fun listPageSize():Int {
        val heightDp=resources.displayMetrics.heightPixels/resources.displayMetrics.density
        val row=(48*menu.textScalePercent/100+menu.rowSpacingDp/2).coerceAtLeast(42)
        return ((heightDp-260)/row).toInt().coerceIn(3,8)
    }
    private fun pager(index:Int,count:Int,change:(Int)->Unit) {
        secondaryTabs(listOf("Previous","Page "+(index+1)+" / "+count,"Next"),1,"pager") {
            if(it==0 && index>0) change(index-1) else if(it==2 && index+1<count) change(index+1)
        }
    }

    private fun drawInventory(rows:List<AppSpace>,complete:Boolean,manage:Boolean) {
        val filtered=rows.filter { when(appFilter) {
            AppFilter.ALL -> true
            AppFilter.USER -> it.system==false
            AppFilter.SYSTEM -> it.system==true
            AppFilter.UNKNOWN -> it.system==null
        } }
        val ordered=when(appSort) {
            AppSort.SIZE -> filtered.sortedWith(compareByDescending<AppSpace> { it.bytes ?: -1L }.thenBy { it.name.lowercase(Locale.ROOT) })
            AppSort.RECENT -> filtered.sortedWith(compareByDescending<AppSpace> { it.lastUsed ?: -1L }.thenBy { it.name.lowercase(Locale.ROOT) })
            AppSort.OLDEST -> filtered.sortedWith(compareBy<AppSpace> { it.lastUsed ?: Long.MAX_VALUE }.thenBy { it.name.lowercase(Locale.ROOT) })
            AppSort.NAME -> filtered.sortedBy { it.name.lowercase(Locale.ROOT) }
        }
        val size=listPageSize()
        val count=maxOf(1,(ordered.size+size-1)/size)
        val index=(if(manage) managerPage else storagePage).coerceIn(0,count-1)
        fun pageChange(next:Int) { if(manage) managerPage=next else storagePage=next; scroll.scrollTo(0,0); render() }
        val heading=if(manage) "Manage apps and processes" else "Application storage details"
        full(card(heading).apply {
            addView(label((if(complete) "Installed " else "Visible (partial) ")+rows.size+" · "+rows.count { it.bytes!=null }+" measured · "+ordered.size+" filtered",14f,cardText))
            val controls=LinearLayout(this@DeviceStatusActivity).apply { orientation=LinearLayout.HORIZONTAL }
            controls.addView(action("Sort: "+appSort.name.lowercase(Locale.ROOT),cardText) {
                appSort=AppSort.entries[(appSort.ordinal+1)%AppSort.entries.size]; pageChange(0)
            },LinearLayout.LayoutParams(0,-2,1f))
            controls.addView(action("Filter: "+appFilter.name.lowercase(Locale.ROOT),cardText) {
                appFilter=AppFilter.entries[(appFilter.ordinal+1)%AppFilter.entries.size]; pageChange(0)
            },LinearLayout.LayoutParams(0,-2,1f))
            addView(controls)
            val displayed=ordered.drop(index*size).take(size)
            if(displayed.isEmpty()) addView(label("No applications in this category.",16f,cardText))
            for(app in displayed) {
                val sizeText=app.bytes?.let(::bytes) ?: "Size unavailable"
                val type=when(app.system) { true->"System";false->"User";null->"Type unknown" }
                val used=app.lastUsed?.let { DateFormat.getDateInstance(DateFormat.SHORT).format(Date(it)) } ?: "not reported"
                val row=action(app.name+" · "+sizeText,cardText) { showAppDetails(app) }
                val title=row.getChildAt(0) as TextView
                title.gravity=Gravity.START
                title.maxLines=1
                title.ellipsize=TextUtils.TruncateAt.END
                row.addView(label(type+(if(app.enabled==false) " · Disabled" else "")+" · Last used: "+used,12f,cardText).apply {
                    isDuplicateParentStateEnabled=true
                    setTextColor(stateColors(cardText,roles.inverseOnSurface))
                    maxLines=1;ellipsize=TextUtils.TruncateAt.END
                })
                addView(row)
            }
        })
        pager(index,count,::pageChange)
    }

    /** The complete chart and six-row legend fit together, without scrolling through dozens of apps. */
    private fun breakdownCard(title:String,denominator:String,breakdown:DeviceBreakdown.Breakdown,footnote:String,otherClick:(()->Unit)?=null):LinearLayout =
        card(title).apply {
            addView(label(denominator,14f,cardText))
            val row=LinearLayout(this@DeviceStatusActivity).apply { orientation=LinearLayout.HORIZONTAL; gravity=Gravity.CENTER_VERTICAL }
            val size=dp((resources.displayMetrics.widthPixels/resources.displayMetrics.density/5).toInt().coerceIn(150,210))
            val shades=breakdown.entries.mapIndexed { index,entry -> DeviceChartColors.category(actualCard,index,entry.isOther) }
            val donut=FrameLayout(this@DeviceStatusActivity).apply {
                setBackgroundColor(actualCard)
                addView(Donut(this@DeviceStatusActivity,breakdown.entries.map { breakdown.fraction(it).toFloat() },shades),FrameLayout.LayoutParams(-1,-1))
                addView(column().apply {
                    gravity=Gravity.CENTER
                    addView(label(bytes(breakdown.total),21f,adaptiveForeground(actualCard)).apply { gravity=Gravity.CENTER })
                    addView(label("Measured",12f,adaptiveForeground(actualCard)).apply { gravity=Gravity.CENTER })
                },FrameLayout.LayoutParams(-1,-1,Gravity.CENTER))
                contentDescription=denominator+" · "+bytes(breakdown.total)
            }
            row.addView(donut,LinearLayout.LayoutParams(size,size).apply { marginEnd=gap*2 })
            val legend=column().apply {
                gravity=Gravity.CENTER_VERTICAL
                for((index,entry) in breakdown.entries.withIndex()) {
                    val line=(if(entry.isOther && otherClick!=null) ListEntry(this@DeviceStatusActivity).apply {
                        isFocusable=true; isFocusableInTouchMode=true; setOnClickListener { otherClick() }
                    } else LinearLayout(this@DeviceStatusActivity)).apply {
                        orientation=LinearLayout.HORIZONTAL; gravity=Gravity.CENTER_VERTICAL
                        addView(View(this@DeviceStatusActivity).apply { background=roundRect(shades[index],menu.corner(this@DeviceStatusActivity).coerceAtMost(dp(4).toFloat())) },
                            LinearLayout.LayoutParams(dp(12),dp(12)).apply { marginEnd=dp(6) })
                        addView(label((index+1).toString()+". "+entry.title,16f,cardText).apply {
                            maxLines=1; ellipsize=TextUtils.TruncateAt.END; contentDescription=entry.title
                        },LinearLayout.LayoutParams(0,-2,1f))
                        addView(label(bytes(entry.bytes),16f,cardText).apply { gravity=Gravity.END },
                            LinearLayout.LayoutParams(-2,-2).apply { marginStart=dp(8) })
                        addView(label(percent(breakdown.fraction(entry)),16f,cardText).apply { gravity=Gravity.END },
                            LinearLayout.LayoutParams(dp(74),-2))
                    }
                    if(line is ListEntry) {
                        line.style(roles)
                        for(i in 0 until line.childCount) (line.getChildAt(i) as? TextView)?.let { text -> text.isDuplicateParentStateEnabled=true; text.setTextColor(stateColors(cardText,roles.inverseOnSurface)) }
                    }
                    addView(line,LinearLayout.LayoutParams(-1,-2).apply { topMargin=dp(3); bottomMargin=dp(3) })
                }
            }
            row.addView(legend,LinearLayout.LayoutParams(0,-2,1f))
            addView(row)
            addView(label(footnote+" · Legend clockwise from top",13f,cardText))
        }

    private fun percent(value:Double):String=if(value>0 && value<.0005) "<0.1%" else String.format(Locale.ROOT,"%.1f%%",value*100)
    private fun full(card:LinearLayout) { dashboard.addView(card,LinearLayout.LayoutParams(-1,-2).apply { topMargin=gap }) }

    /** Resolve only real, visible, ordinary app packages. The active keyboard is also
     * offered when PSS is unavailable, explicitly without a measured size. */
    private fun readProcessReport():ProcessReport {
        val details=readAdvanced(includeCpu=true)
        val keyboard=runCatching { Settings.Secure.getString(contentResolver,Settings.Secure.DEFAULT_INPUT_METHOD)
            ?.let(ComponentName::unflattenFromString)?.packageName }.getOrNull()
        val vpn=runCatching { graph.vpnShortcut.read()?.packageName }.getOrNull()
        val rows=details.processes.orEmpty().associate { it.process to it.bytes }
        val names=rows.keys+listOfNotNull(keyboard,packageName)
        val apps=names.mapNotNull { name ->
            if(Thread.currentThread().isInterrupted) return@mapNotNull null
            if(name==packageName) {
                val ownPss=rows[name] ?: runCatching { Debug.MemoryInfo().also { Debug.getMemoryInfo(it) }.totalPss.toLong()*1024 }
                    .getOrNull()?.takeIf { it>0L }
                return@mapNotNull ManagedApp(name,"Luncher",ownPss,false,false)
            }
            val app=ordinaryApp(name) ?: return@mapNotNull null
            val label=runCatching { app.loadLabel(packageManager).toString() }.getOrDefault(name)
            val protected=ProcessManagement.protectedForPlayback(name,keyboard,vpn) ||
                runCatching {
                    packageManager.queryIntentServices(Intent("android.net.VpnService").setPackage(name),0).isNotEmpty()
                }.getOrDefault(true)
            ManagedApp(name,label,rows[name],name==keyboard,name in details.cachedPackages && !protected)
        }.sortedWith(compareByDescending<ManagedApp> { it.pss ?: -1L }.thenBy { it.label })
        val managed=apps.associateBy { it.packageName }
        val groupedSamples=details.samples.groupBy { row ->
            val prefix=row.name.substringBefore(':')
            if(prefix in rows) prefix else row.name
        }
        val keys=rows.keys+managed.keys+groupedSamples.keys
        val groups=keys.map { key ->
            val app=managed[key]
            val samples=groupedSamples[key].orEmpty()
            ProcessGroup(key,app?.label ?: key,rows[key] ?: app?.pss ?: samples.takeIf { it.isNotEmpty() }?.sumOf { it.bytes },samples,app)
        }.sortedWith(compareByDescending<ProcessGroup> { it.pss ?: -1L }.thenBy { it.label })
        return ProcessReport(apps,details.processes!=null,groups)
    }

    private fun ordinaryApp(name:String):ApplicationInfo? {
        if(!ProcessManagement.validPackage(name,packageName)) return null
        val info=runCatching { packageManager.getApplicationInfo(name,0) }.getOrNull() ?: return null
        val system=(info.flags and (ApplicationInfo.FLAG_SYSTEM or ApplicationInfo.FLAG_UPDATED_SYSTEM_APP))!=0
        return info.takeIf { it.enabled && !system && it.packageName==name }
    }

    private fun openProcessInfo(name:String) {
        if(!knownOrdinary(name)) {
            Toast.makeText(this,"Application is no longer available for management",Toast.LENGTH_SHORT).show()
            return
        }
        runCatching { startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,Uri.fromParts("package",name,null))) }
            .onFailure { Toast.makeText(this,"Android app info is not available",Toast.LENGTH_SHORT).show() }
    }

    /** The selected row alone determines which explicit operation is offered. */
    private fun isDefaultHome(name:String):Boolean=runCatching {
        packageManager.resolveActivity(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME),PackageManager.MATCH_DEFAULT_ONLY)
            ?.activityInfo?.packageName==name
    }.getOrDefault(true)

    private fun knownOrdinary(name:String):Boolean {
        if(!ProcessManagement.validPackage(name,packageName) || isDefaultHome(name)) return false
        if(ordinaryApp(name)!=null) return true
        return shizuku?.status()==DeviceShizukuClient.Status.AUTHORIZED &&
            (managerRows+storageRows).any { it.packageName==name && it.system==false && it.enabled==true }
    }

    private fun openAnyAppInfo(name:String,section:String?=null) {
        if(section!=null) Toast.makeText(this,section,Toast.LENGTH_LONG).show()
        runCatching { startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,Uri.fromParts("package",name,null))) }
            .onFailure { Toast.makeText(this,"Android app info is not available",Toast.LENGTH_SHORT).show() }
    }

    private fun showAppDetails(app:AppSpace) {
        fun value(n:Long?)=n?.let(::bytes) ?: "Unavailable"
        val used=app.lastUsed?.let { DateFormat.getDateTimeInstance().format(Date(it)) } ?: "Not reported in available 90-day history"
        val text=app.packageName+"\n"+(when(app.system){true->"System";false->"User";null->"Type unknown"})+
            "\nStorage: "+value(app.bytes)+" · "+app.volume+"\nCode "+value(app.code)+" · Data "+value(app.data)+" · Cache "+value(app.cache)+" (included in data)\nLast used: "+used
        LuncherAlertDialogBuilder(this).setTitle(app.name).setMessage(text)
            .setNegativeButton(android.R.string.cancel,null)
            .setPositiveButton("Actions") { _,_ -> showAppActions(app.packageName,app.name) }.show()
    }

    private fun showAppActions(name:String,title:String,pss:Long?=null) {
        val choices=mutableListOf<Pair<String,()->Unit>>()
        fun add(title:String,action:()->Unit) { choices+=title to action }
        if(name==packageName) add("Restart Luncher") { confirmRestartLuncher() }
        else if(knownOrdinary(name)) {
            val launch=runCatching { packageManager.getLeanbackLaunchIntentForPackage(name) ?: packageManager.getLaunchIntentForPackage(name) }.getOrNull()
            add("Force stop") { openProcessActions(ManagedApp(name,title,pss,false,false)) }
            if(launch!=null && shizuku?.status()==DeviceShizukuClient.Status.AUTHORIZED) add("Restart app") {
                LuncherAlertDialogBuilder(this).setTitle("Restart "+title+"?")
                    .setMessage("Stops this app, then launches it again. Its current activity or services end.")
                    .setNegativeButton(android.R.string.cancel,null)
                    .setPositiveButton("Restart") { _,_ -> forceStopSelected(ManagedApp(name,title,pss,false,false),launch) }.show()
            }
            add("Uninstall…") {
                LuncherAlertDialogBuilder(this).setTitle("Uninstall "+title+"?")
                    .setMessage("The application and its data may be removed. Android will ask for confirmation.")
                    .setNegativeButton(android.R.string.cancel,null)
                    .setPositiveButton("Continue") { _,_ ->
                        if(knownOrdinary(name)) runCatching { startActivity(Intent(Intent.ACTION_UNINSTALL_PACKAGE,Uri.fromParts("package",name,null))) }
                            .onFailure { openAnyAppInfo(name,"Choose Uninstall in Android") }
                    }.show()
            }
            add("Clear data…") {
                LuncherAlertDialogBuilder(this).setTitle("Clear data for "+title+"?")
                    .setMessage("Resets the app and removes locally stored settings/accounts. Android will confirm Clear data in its Storage screen.")
                    .setNegativeButton(android.R.string.cancel,null)
                    .setPositiveButton("Open Android storage") { _,_ -> openAnyAppInfo(name,"Choose Storage → Clear data; Android confirms") }.show()
            }
        }
        // Android 11's legacy cache-delete binder silently ignores shell-only requests.
        // Never implement cache-only using the destructive pm clear command.
        if(name!=packageName && !isDefaultHome(name)) add("Clear cache…") { openAnyAppInfo(name,"Choose Storage → Clear cache (not Clear data)") }
        add("Permissions…") { openAnyAppInfo(name,"Choose Permissions in Android") }
        add("Android app info") { openAnyAppInfo(name) }
        LuncherAlertDialogBuilder(this).setTitle(title).setItems(choices.map { it.first }.toTypedArray()) { _,index -> choices[index].second() }
            .setNegativeButton(android.R.string.cancel,null).show()
    }

    private fun openProcessActions(app:ManagedApp) {
        when(ProcessManagement.route(app.packageName,packageName)) {
            ProcessManagement.Route.OWN_RESTART -> confirmRestartLuncher()
            ProcessManagement.Route.APP_INFO -> {
                if(!knownOrdinary(app.packageName)) {
                    Toast.makeText(this,"Application is no longer available",Toast.LENGTH_SHORT).show()
                    return
                }
                val authorized=shizuku?.status()==DeviceShizukuClient.Status.AUTHORIZED
                val builder=LuncherAlertDialogBuilder(this)
                    .setTitle(app.label)
                    .setMessage((app.pss?.let { "Measured PSS: "+bytes(it)+". " } ?: "")+
                        if(authorized) "Force stop this selected application? Its current activity or services will end. You may need to open it again afterwards." else
                            "Open Android app info to choose Force stop. You may need to open the app again afterwards.")
                    .setNegativeButton(android.R.string.cancel,null)
                if(authorized) builder.setNeutralButton("Android app info") { _,_ -> openProcessInfo(app.packageName) }
                    .setPositiveButton("Force stop") { _,_ -> forceStopSelected(app) }
                else builder.setPositiveButton("App info / Force stop") { _,_ -> openProcessInfo(app.packageName) }
                builder.show()
            }
            ProcessManagement.Route.NONE -> Unit
        }
    }

    /** User confirmed this one application, never an automatic / batch stop. */
    private fun forceStopSelected(app:ManagedApp,relaunch:Intent?=null) {
        val service=pool ?: return
        val client=shizuku ?: return
        if(!knownOrdinary(app.packageName) || client.status()!=DeviceShizukuClient.Status.AUTHORIZED) {
            Toast.makeText(this,"Shizuku or application no longer available",Toast.LENGTH_SHORT).show()
            return
        }
        task?.cancel(true)
        client.cancel()
        val request=++generation
        val selectedPage=page
        busy=true
        render()
        task=service.submit(Runnable {
            val stopped=client.forceStop(app.packageName)
            if(Thread.currentThread().isInterrupted) return@Runnable
            runOnUiThread {
                if(generation!=request || pool==null || page!=selectedPage) return@runOnUiThread
                busy=false
                if(selectedPage==Page.PROCESSES && !managerApps) processReport=null
                render()
                // Command completion is not a promise that Android won't restart the app.
                Toast.makeText(this,if(stopped==true) "Force-stop command completed. Select Refresh to measure again."
                    else "Force stop could not be confirmed. Use Android app info if needed.",Toast.LENGTH_LONG).show()
                if(stopped==true && relaunch!=null) runCatching { startActivity(relaunch) }
                    .onFailure { Toast.makeText(this,"App stopped; relaunch was unavailable",Toast.LENGTH_SHORT).show() }
            }
        })
    }

    private fun confirmRestartLuncher() {
        if(restartRequested) return
        LuncherAlertDialogBuilder(this)
            .setTitle("Restart Luncher?")
            .setMessage("Only Luncher's running process will be terminated. Layout, settings and files remain. Android should reopen Home; if it does not, press Home on the remote.")
            .setNegativeButton(android.R.string.cancel,null)
            .setPositiveButton("Restart") { _,_ ->
                restartRequested=true
                // Request our existing Home activity, then leave this screen. Termination is
                // posted only after onStop; if the OS restores no Home, the user's Home key will.
                runCatching { startActivity(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
                    .setPackage(packageName).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)) }
                finish()
            }.show()
    }

    private fun drawProcesses(report:ProcessReport?) {
        val controls=card("Running processes").apply {
            addView(label("Actual PSS groups. Native/system process details are read-only.",14f,cardText))
            addView(action(if(playbackReview) "Show all processes" else "Prepare playback · Review cached apps",cardText) {
                playbackReview=!playbackReview; processPage=0; render()
            })
        }
        full(controls)
        if(report==null) {
            emptyCard(if(busy) "Reading processes and recent CPU…" else "Select Refresh to read processes.")
            return
        }
        val shown=if(playbackReview) report.groups.filter { it.app?.cachedCandidate==true } else report.groups
        val size=listPageSize()
        val count=maxOf(1,(shown.size+size-1)/size)
        val index=processPage.coerceIn(0,count-1)
        val list=card(if(playbackReview) "Cached candidates · review only" else "Process groups ("+shown.size+")").apply {
            if(!report.pssAvailable) addView(label("PSS unavailable. Luncher and identified keyboard may still be selected.",14f,cardText))
            if(playbackReview) addView(label("All observed package processes were cached at snapshot time; check still unused before stopping.",14f,cardText))
            if(shown.isEmpty()) addView(label("No groups available.",16f,cardText))
            for(group in shown.drop(index*size).take(size)) {
                val amount=group.pss?.let(::bytes) ?: "PSS unavailable"
                val cpu=group.samples.takeIf { it.isNotEmpty() && it.all { s -> s.cpu!=null } }?.sumOf { it.cpu!!.toDouble() }
                    ?.let { " · CPU "+String.format(Locale.ROOT,"%.1f%%",it) } ?: ""
                val row=action(group.label+" · "+amount+(if(group.samples.isEmpty()) " · Details unavailable" else " · "+group.samples.size+" processes")+cpu,cardText) { openProcessGroup(group) }
                (row.getChildAt(0) as TextView).apply { gravity=Gravity.START; maxLines=1; ellipsize=TextUtils.TruncateAt.END }
                addView(row)
            }
        }
        full(list)
        pager(index,count) { processPage=it; scroll.scrollTo(0,0); render() }
    }

    private fun openProcessGroup(group:ProcessGroup) {
        val choices=mutableListOf<Pair<String,()->Unit>>()
        fun add(title:String,action:()->Unit) { choices+=title to action }
        group.app?.let { app -> add("Manage "+app.label) { showAppActions(app.packageName,app.label,app.pss) } }
        for(sample in group.samples) {
            val cpu=sample.cpu?.let { String.format(Locale.ROOT,"%.1f%%",it) } ?: "—"
            add("PID "+sample.pid+" · "+sample.name+" · "+bytes(sample.bytes)+" · CPU "+cpu) {
                LuncherAlertDialogBuilder(this).setTitle(sample.name)
                    .setMessage("PID "+sample.pid+" · PSS "+bytes(sample.bytes)+" · Recent CPU "+cpu+
                        "\nAndroid state "+(sample.state?.toString() ?: "—")+" · OOM "+(sample.oom?.toString() ?: "—")+
                        "\nRaw PID is read-only; app actions apply to its whole package.")
                    .setPositiveButton(android.R.string.ok,null).show()
            }
        }
        if(choices.isEmpty()) { Toast.makeText(this,"No individual process details available",Toast.LENGTH_SHORT).show(); return }
        LuncherAlertDialogBuilder(this).setTitle(group.label).setItems(choices.map { it.first }.toTypedArray()) { _,index -> choices[index].second() }
            .setNegativeButton(android.R.string.cancel,null).show()
    }

    private fun emptyCard(text:String) { pair(card("Status").apply { addView(label(text,18f,cardText)) },null) }

    private fun action(text:String,restColor:Int=rootText,click:()->Unit):ListEntry = ListEntry(this).apply {
        isFocusable=true
        isFocusableInTouchMode=true
        orientation=LinearLayout.VERTICAL
        minimumHeight=dp(44)
        setPadding(dp(12),dp(8),dp(12),dp(8))
        val name=label(text,17f,restColor)
        name.gravity=Gravity.CENTER
        name.isDuplicateParentStateEnabled=true
        name.setTextColor(stateColors(restColor,roles.inverseOnSurface))
        addView(name)
        style(roles)
        setOnClickListener { click() }
    }

    private fun column()=LinearLayout(this).apply { orientation=LinearLayout.VERTICAL }
    private fun card(title:String):LinearLayout = column().apply {
        setPadding(dp(14),dp((10+menu.rowSpacingDp/4).coerceIn(6,14)),dp(14),dp((10+menu.rowSpacingDp/4).coerceIn(6,14)))
        background=roundRect(actualCard,menu.corner(this@DeviceStatusActivity))
        addView(label(title,18f,cardText))
    }
    private fun pair(left:LinearLayout,right:LinearLayout?) {
        val row=LinearLayout(this).apply {
            orientation=LinearLayout.HORIZONTAL
            addView(left,LinearLayout.LayoutParams(0,-1,1f))
            if(right!=null) addView(right,LinearLayout.LayoutParams(0,-1,1f).apply { marginStart=gap })
            else addView(View(this@DeviceStatusActivity),LinearLayout.LayoutParams(0,0,1f).apply { marginStart=gap })
        }
        dashboard.addView(row,LinearLayout.LayoutParams(-1,-2).apply { topMargin=gap })
    }

    private fun label(value:String,size:Float,color:Int)=TextView(this).apply {
        text=value; textSize=size; setTextColor(color); setPadding(0,dp(2),0,dp(2)); includeFontPadding=false
    }
    private fun dp(n:Int)=(n*resources.displayMetrics.density).toInt()
    private fun fraction(total:Long,free:Long)=if(total>0) ((total-free).toDouble()/total).toFloat().coerceIn(0f,1f) else 0f
    private fun bytes(n:Long):String=if(n>=1024L*1024*1024) String.format(Locale.ROOT,"%.2f GiB",n/(1024.0*1024*1024)) else String.format(Locale.ROOT,"%.0f MiB",n/(1024.0*1024))

    private fun readable(preferred:Int,background:Int,minimum:Double)=if(adaptiveContrast(preferred,background)>=minimum) preferred else adaptiveForeground(background)
    private fun alpha(color:Int,amount:Float)=Color.argb((Color.alpha(color)*amount).roundToInt(),Color.red(color),Color.green(color),Color.blue(color))
    private fun composite(front:Int,back:Int):Int {
        val a=Color.alpha(front)/255f
        fun channel(f:Int,b:Int)=(f*a+b*(1-a)).roundToInt().coerceIn(0,255)
        return Color.rgb(channel(Color.red(front),Color.red(back)),channel(Color.green(front),Color.green(back)),channel(Color.blue(front),Color.blue(back)))
    }

    /** Lightweight drawing primitives: no images, animations, recurring work, or chart library. */
    private class Gauge(context:Context,private val fraction:Float,private val fill:Int,private val track:Int):View(context) {
        private val paint=Paint(Paint.ANTI_ALIAS_FLAG).apply { style=Paint.Style.STROKE; strokeCap=Paint.Cap.ROUND }
        private val oval=RectF()
        override fun onDraw(canvas:Canvas) {
            super.onDraw(canvas)
            val stroke=8*resources.displayMetrics.density
            paint.strokeWidth=stroke
            val radius=(minOf(width,height)-stroke)/2f-1f
            if(radius<=0) return
            oval.set(width/2f-radius,height/2f-radius,width/2f+radius,height/2f+radius)
            paint.color=track
            canvas.drawArc(oval,-90f,360f,false,paint)
            if(fraction>0f) {
                paint.color=fill
                canvas.drawArc(oval,-90f,fraction.coerceIn(0f,1f)*360,false,paint)
            }
        }
    }
    private class Donut(context:Context,private val fractions:List<Float>,private val colors:List<Int>):View(context) {
        private val paint=Paint(Paint.ANTI_ALIAS_FLAG).apply { style=Paint.Style.STROKE; strokeCap=Paint.Cap.BUTT }
        private val oval=RectF()
        override fun onDraw(canvas:Canvas) {
            super.onDraw(canvas)
            val diameter=minOf(width,height).toFloat()
            val stroke=diameter*.20f
            paint.strokeWidth=stroke
            val radius=(diameter-stroke)/2f-1f
            if(radius<=0) return
            oval.set(width/2f-radius,height/2f-radius,width/2f+radius,height/2f+radius)
            var start=-90f
            fractions.forEachIndexed { index,fraction ->
                val sweep=fraction.coerceIn(0f,1f)*360f
                val gap=if(fractions.size>1) minOf(1.8f,sweep/3f) else 0f
                paint.color=colors[index]
                if(sweep>gap) canvas.drawArc(oval,start+gap/2f,sweep-gap,false,paint)
                start+=sweep
            }
        }
    }
    private class Sparkline(context:Context,private val data:List<Float?>,private val fill:Int,private val track:Int):View(context) {
        private val paint=Paint(Paint.ANTI_ALIAS_FLAG)
        override fun onDraw(canvas:Canvas) {
            super.onDraw(canvas)
            if(data.size<2) return
            val inset=2*resources.displayMetrics.density
            val w=(width-2*inset).coerceAtLeast(0f)
            val h=(height-2*inset).coerceAtLeast(0f)
            paint.color=track; paint.strokeWidth=1f
            for(tick in 0..2) {
                val y=inset+h*tick/2
                canvas.drawLine(inset,y,inset+w,y,paint)
            }
            paint.color=fill; paint.strokeWidth=2*resources.displayMetrics.density
            paint.strokeCap=Paint.Cap.ROUND
            fun x(i:Int)=inset+i*w/(data.size-1)
            fun y(v:Float)=inset+h*(1-v.coerceIn(0f,1f))
            for(i in 1 until data.size) {
                val previous=data[i-1] ?: continue
                val current=data[i] ?: continue
                canvas.drawLine(x(i-1),y(previous),x(i),y(current),paint)
            }
            data.forEachIndexed { index,value -> if(value!=null) canvas.drawCircle(x(index),y(value),inset/2,paint) }
        }
    }
}
