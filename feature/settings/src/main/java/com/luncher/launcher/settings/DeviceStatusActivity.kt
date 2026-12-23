package com.luncher.launcher.settings

import android.app.Activity
import android.app.ActivityManager
import android.app.AppOpsManager
import android.app.usage.StorageStatsManager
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
    private data class AppSpace(val name:String,val bytes:Long,val cache:Long,val volume:String)
    private enum class Page { OVERVIEW, ADVANCED, STORAGE, PROCESSES }
    private sealed class PageRead {
        data class Overview(val snapshot:Snapshot,val samples:List<JSONObject>):PageRead()
        data class Advanced(val result:AdvancedDiagnostics.Result):PageRead()
        data class Storage(val access:Boolean,val apps:List<AppSpace>):PageRead()
        data class Processes(val report:ProcessReport):PageRead()
    }
    private data class ManagedApp(val packageName:String,val label:String,val pss:Long?,val keyboard:Boolean,val cachedCandidate:Boolean)
    private data class ProcessReport(val apps:List<ManagedApp>,val pssAvailable:Boolean)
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
    private var storageAccess=false
    private var storageLoaded=false
    private var processReport:ProcessReport?=null
    private var playbackReview=false
    private var restartRequested=false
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
            action("Manage processes") { select(Page.PROCESSES) },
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
        readPage()
    }

    override fun onResume() {
        super.onResume()
        if(::root.isInitialized) render()
    }

    override fun onStop() {
        generation++
        task?.cancel(true)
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
        val request=++generation
        val selected=page
        failure=false
        busy=true
        if(selected==Page.ADVANCED) advancedResult=null
        if(selected==Page.STORAGE) storageLoaded=false
        if(selected==Page.PROCESSES) processReport=null
        render()
        task=service.submit(Runnable {
            val value=runCatching {
                when(selected) {
                    Page.OVERVIEW -> collect().let { PageRead.Overview(it,if(!Thread.currentThread().isInterrupted) diagnosticOrNull("snapshot history") { record(it) }.orEmpty() else emptyList()) }
                    Page.ADVANCED -> PageRead.Advanced(readAdvanced())
                    Page.STORAGE -> hasUsageAccess().let { PageRead.Storage(it,if(it) scanApps() else emptyList()) }
                    Page.PROCESSES -> PageRead.Processes(readProcessReport())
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
                    is PageRead.Storage -> { storageAccess=loaded.access; storageRows=loaded.apps; storageLoaded=true }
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

    private fun readAdvanced():AdvancedDiagnostics.Result {
        val access=hasUsageAccess()
        return diagnosticOrNull("advanced diagnostics") { AdvancedDiagnostics.read(this,access) }
            ?: AdvancedDiagnostics.Result(diagnosticOrNull("DUMP permission fallback") { checkPermission("android.permission.DUMP",Process.myPid(),Process.myUid())==android.content.pm.PackageManager.PERMISSION_GRANTED }==true,access,null,null)
    }

    private fun hasUsageAccess():Boolean {
        if (Build.VERSION.SDK_INT<26) return false
        return runCatching { checkNotNull(getSystemService(AppOpsManager::class.java)).checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS,Process.myUid(),packageName)==AppOpsManager.MODE_ALLOWED }.getOrDefault(false)
    }
    private fun scanApps():List<AppSpace> {
        if(Build.VERSION.SDK_INT<26) return emptyList()
        val stats=getSystemService(StorageStatsManager::class.java) ?: return emptyList()
        val pm=packageManager
        val installed=pm.getInstalledApplications(0).groupBy { it.storageUuid to it.uid }
        val rows=mutableListOf<AppSpace>()
        for ((key,group) in installed) {
            if(Thread.currentThread().isInterrupted) break
            val app=group.first()
            val size=runCatching { stats.queryStatsForUid(key.first ?: StorageManager.UUID_DEFAULT,app.uid) }.getOrNull() ?: continue
            val name=runCatching { app.loadLabel(pm).toString() }.getOrDefault(app.packageName)
            val label=if(group.size>1) "$name (+${group.size-1} shared UID)" else name
            val volume=if(key.first==StorageManager.UUID_DEFAULT) "Internal" else "External / adopted"
            rows+=AppSpace(label,size.appBytes+size.dataBytes,size.cacheBytes,volume)
        }
        return rows.sortedByDescending { it.bytes }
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
            page==Page.ADVANCED -> "Optional ADB permission · Local, on-demand only"
            page==Page.PROCESSES -> "App info · Review only; no automatic stops"
            else -> "Visible applications · Storage statistics on demand"
        }
        dashboard.removeAllViews()
        scroll.nextFocusUpId=tabs[page.ordinal].id
        when(page) {
            Page.OVERVIEW -> snapshot?.let { drawOverview(it,samples) } ?: emptyCard(if(busy) "Reading RAM and volumes…" else "Select Refresh to read device status.")
            Page.ADVANCED -> advancedResult?.let(::drawAdvanced) ?: emptyCard(if(busy) "Reading temperatures and PSS…" else "Select Refresh for advanced diagnostics.")
            Page.STORAGE -> if(storageLoaded) drawApps(storageRows,storageAccess) else emptyCard(if(busy) "Reading application sizes…" else "Select Refresh to read application sizes.")
            Page.PROCESSES -> drawProcesses(processReport)
        }
        PopupAppearance.applyFonts(root,menu)
        // Keep position through an asynchronous read or theme change; changing tabs resets it.
        val renderedGeneration=generation
        val renderedPage=page
        if(previousScroll>0) scroll.post { if(generation==renderedGeneration && page==renderedPage) scroll.scrollTo(0,previousScroll) }
    }

    private fun drawOverview(s:Snapshot, history:List<JSONObject>) {
        val cards=mutableListOf<LinearLayout>()
        cards+=resourceCard("RAM","Available",s.ramTotal.takeIf { it>0 },s.ramAvailable.takeIf { s.ramTotal>0 },
            history.map { it.optDouble("ram").toFloat().takeIf(Float::isFinite) },
            "Luncher PSS  ·  "+(s.ownPss.takeIf { it>=0L }?.let(::bytes) ?: "Unavailable"),0)
        for((index,disk) in s.disks.withIndex()) {
            cards+=resourceCard(disk.name,"Free",disk.total,disk.free,
                history.map { it.optJSONObject("disks")?.optDouble(disk.id)?.toFloat()?.takeIf(Float::isFinite) },null,
                if(disk.id=="internal") 1 else 2+index.coerceAtLeast(1).minus(1)%3)
        }
        cards+=card("Device details").apply {
            addView(label(Build.MODEL,22f,cardText))
            addView(label("Android "+Build.VERSION.RELEASE+"  ·  Uptime "+(s.uptime/86_400_000)+"d "+(s.uptime/3_600_000%24)+"h",16f,cardText))
            addView(label("Thermal: "+s.thermal,16f,cardText))
            addView(label("Remote: "+s.remote,16f,cardText))
            addView(label("History: "+history.size+" of 40 snapshots",14f,cardText))
        }
        for(i in cards.indices step 2) pair(cards[i],cards.getOrNull(i+1))
    }

    private fun resourceCard(title:String, freeLabel:String,total:Long?,free:Long?,history:List<Float?>,detail:String?,category:Int):LinearLayout =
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
            val gaugeSize=dp((104*menu.textScalePercent.coerceIn(100,125)/100))
            val gauge=FrameLayout(this@DeviceStatusActivity).apply {
                setBackgroundColor(actualCard)
                val pct=((used*100).roundToInt()).toString()+"%"
                addView(Gauge(this@DeviceStatusActivity,used,dataColor,chartTrack),FrameLayout.LayoutParams(-1,-1))
                addView(label(pct,19f,adaptiveForeground(actualCard)).apply { gravity=Gravity.CENTER; setPadding(0,0,0,0) },FrameLayout.LayoutParams(-1,-1))
                contentDescription=pct+" used"
            }
            row.addView(gauge,LinearLayout.LayoutParams(gaugeSize,gaugeSize).apply { marginEnd=gap })
            val numbers=column().apply {
                gravity=Gravity.CENTER_VERTICAL
                addView(label(bytes(free.coerceIn(0,total)),25f,cardText))
                addView(label(freeLabel,14f,cardText))
                addView(label("Used "+bytes((total-free).coerceIn(0,total))+"  /  "+bytes(total),15f,cardText))
                if(detail!=null) addView(label(detail,14f,cardText))
            }
            row.addView(numbers,LinearLayout.LayoutParams(0,-2,1f))
            addView(row)
            val available=history.count { it!=null }
            if(available>1) {
                addView(Sparkline(this@DeviceStatusActivity,history,dataColor,chartTrack),LinearLayout.LayoutParams(-1,dp(32)).apply { topMargin=dp(6) })
                addView(label("Used · 0–100% · "+available+" readings",12f,cardText))
            } else addView(label("Used · First snapshot",12f,cardText))
        }

    private fun drawAdvanced(result:AdvancedDiagnostics.Result) {
        val info=card("Temperature sensors")
        if(!result.granted) {
            info.addView(label("Optional system diagnostic permission is not granted.",18f,cardText))
            info.addView(label("Grant through ADB, then select Refresh.",15f,cardText))
            info.addView(label("adb shell pm grant $packageName android.permission.DUMP",15f,cardText))
            pair(info,null)
            return
        }
        fun temperature(value:Float?)=value?.let { String.format(Locale.ROOT,"%.1f °C",it) } ?: "Unavailable"
        val cpu=card("CPU temperature").apply { addView(label(temperature(result.temperatures?.cpu),28f,cardText)) }
        val gpu=card("GPU temperature").apply {
            addView(label(temperature(result.temperatures?.gpu),28f,cardText))
            val fan=result.temperatures?.fanState
            addView(label(if(fan!=null) "Fan cooling state: $fan (not RPM)" else "Fan state unavailable",16f,cardText))
        }
        if(!result.usageAccess) {
            pair(cpu,gpu)
            val access=card("Process RAM")
            access.addView(label("Usage access is additionally required for the system's RAM statistics.",18f,cardText))
            access.addView(action("Grant usage access",cardText,::openUsageAccess))
            pair(access,null)
            return
        }
        val rows=result.processes
        if(rows.isNullOrEmpty()) {
            pair(cpu,gpu)
            emptyCard("Process RAM unavailable. Android or the device vendor restricts this diagnostic even with permission.")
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
                "  ·  Proportional RAM, not total physical RAM"))
        } else emptyCard("Measured process PSS unavailable.")
        pair(cpu,gpu)
    }

    private fun drawApps(apps:List<AppSpace>,allowed:Boolean) {
        if(!allowed) {
            val access=card("App storage access")
            access.addView(label("Enable usage access to read package sizes. No usage history is collected.",18f,cardText))
            access.addView(action("Grant usage access",cardText,::openUsageAccess))
            pair(access,null)
            return
        }
        val breakdown=DeviceBreakdown.calculate(apps.map { DeviceBreakdown.Entry(it.name,it.bytes) })
        if(breakdown==null) { emptyCard("Package storage details not available"); return }
        val internal=apps.filter { it.bytes>0 && it.volume=="Internal" }.sumOf { it.bytes }
        val cache=if(apps.all { it.cache>=0 && it.cache<=it.bytes }) apps.sumOf { it.cache } else null
        val note="Measured groups only · Internal "+bytes(internal)+" · External/adopted "+bytes(breakdown.total-internal)+
            (cache?.let { " · Cache "+bytes(it)+" included" } ?: "")+" · Not total disk usage"
        full(breakdownCard("Application storage","Share of measured visible app storage",breakdown,note))
    }

    /** The complete chart and six-row legend fit together, without scrolling through dozens of apps. */
    private fun breakdownCard(title:String,denominator:String,breakdown:DeviceBreakdown.Breakdown,footnote:String):LinearLayout =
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
                    val line=LinearLayout(this@DeviceStatusActivity).apply {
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
        val details=readAdvanced()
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
        return ProcessReport(apps,details.processes!=null)
    }

    private fun ordinaryApp(name:String):ApplicationInfo? {
        if(!ProcessManagement.validPackage(name,packageName)) return null
        val info=runCatching { packageManager.getApplicationInfo(name,0) }.getOrNull() ?: return null
        val system=(info.flags and (ApplicationInfo.FLAG_SYSTEM or ApplicationInfo.FLAG_UPDATED_SYSTEM_APP))!=0
        return info.takeIf { it.enabled && !system && it.packageName==name }
    }

    private fun openProcessInfo(name:String) {
        if(ordinaryApp(name)==null) {
            Toast.makeText(this,"Application is no longer available for management",Toast.LENGTH_SHORT).show()
            return
        }
        runCatching { startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,Uri.fromParts("package",name,null))) }
            .onFailure { Toast.makeText(this,"Android app info is not available",Toast.LENGTH_SHORT).show() }
    }

    /** The selected row alone determines which explicit operation is offered. */
    private fun openProcessActions(app:ManagedApp) {
        when(ProcessManagement.route(app.packageName,packageName)) {
            ProcessManagement.Route.OWN_RESTART -> confirmRestartLuncher()
            ProcessManagement.Route.APP_INFO -> {
                if(ordinaryApp(app.packageName)==null) {
                    Toast.makeText(this,"Application is no longer available",Toast.LENGTH_SHORT).show()
                    return
                }
                LuncherAlertDialogBuilder(this)
                    .setTitle(app.label)
                    .setMessage((app.pss?.let { "Measured PSS: "+bytes(it)+". " } ?: "")+
                        "Open Android app info to choose Force stop. You may need to open the app again afterwards.")
                    .setNegativeButton(android.R.string.cancel,null)
                    .setPositiveButton("App info / Force stop") { _,_ -> openProcessInfo(app.packageName) }
                    .show()
            }
            ProcessManagement.Route.NONE -> Unit
        }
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
        val controls=card("Process management").apply {
            addView(label("Select a process or app to manage it. Nothing is stopped automatically.",15f,cardText))
            val review=action(if(playbackReview) "Show all measured apps" else "Prepare playback · Review cached apps",cardText) {
                playbackReview=!playbackReview
                render()
                dashboard.findViewWithTag<View>("playback-review")?.requestFocus()
            }
            review.tag="playback-review"
            addView(review)
        }
        full(controls)
        if(report==null) {
            emptyCard(if(busy) "Reading process groups…" else "Select Refresh to read processes.")
            return
        }
        val shown=if(playbackReview) report.apps.filter { it.cachedCandidate } else report.apps
        val list=card(if(playbackReview) "Review cached apps" else "Measured applications").apply {
            addView(label(if(playbackReview)
                "Only apps whose observed package-name processes were cached. This is a snapshot, not proof they are unused. Verify before stopping. Android may restart them."
                else "Select an application for its actions. System services and raw process IDs are excluded.",15f,cardText))
            if(!report.pssAvailable) addView(label("Other process PSS unavailable; Luncher and an identifiable active keyboard can still be selected.",15f,cardText))
            if(shown.isEmpty()) addView(label(if(playbackReview) "No verified cached candidates." else "No applications available.",17f,cardText))
            for(app in shown) {
                val amount=app.pss?.let(::bytes) ?: "PSS unavailable"
                val row=action(app.label+" · "+amount+(if(app.keyboard) " · Active keyboard" else ""),cardText) { openProcessActions(app) }
                (row.getChildAt(0) as TextView).gravity=Gravity.START or Gravity.CENTER_VERTICAL
                addView(row)
            }
        }
        full(list)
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
