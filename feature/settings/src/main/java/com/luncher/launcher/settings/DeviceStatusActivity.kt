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
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.luncher.domain.appearance.ColorRoles
import com.luncher.launcher.ui.AdaptiveTheme
import com.luncher.launcher.ui.applyPopupAppearance
import com.luncher.launcher.ui.ListEntry
import com.luncher.launcher.ui.LuncherAlertDialogBuilder
import com.luncher.launcher.ui.PopupAppearance
import com.luncher.launcher.ui.roundRect
import com.luncher.launcher.ui.stateColors
import com.luncher.domain.appearance.adaptiveContrast
import com.luncher.domain.appearance.adaptiveForeground
import java.text.DateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.ExecutorService
import java.util.concurrent.Future
import kotlin.math.roundToInt

/** On-demand local diagnostics. No alarm, service, polling, network call or background history collection. */
internal object DeviceChartViewport {
    data class LegendLayout(val diameter:Int,val rows:Int)
    fun legendLayout(available:Int,preferredDiameter:Int,minimumDiameter:Int,rowHeight:Int,count:Int):LegendLayout {
        if(count<=0 || rowHeight<=0) return LegendLayout(0,0)
        val diameter=minOf(preferredDiameter,(available-rowHeight*minOf(count,2)).coerceAtLeast(minimumDiameter))
        return LegendLayout(diameter,((available-diameter)/rowHeight).coerceIn(1,count))
    }
    fun paneHeight(viewport:Int,top:Int,bottomPadding:Int)= (viewport-top-bottomPadding).coerceAtLeast(1)
    fun diameter(preferred:Int,available:Int,heading:Int,legend:Int,minimum:Int):Int = minOf(preferred,(available-heading-legend).coerceAtLeast(minimum))
}

internal object DeviceGlobalSearch {
    fun matches(query:String,fields:List<String>):Boolean {
        val value=query.trim()
        return value.isEmpty() || fields.any { it.contains(value,ignoreCase=true) }
    }
    fun appFor(group:String,processes:List<String>,packages:Set<String>):String? {
        val direct=group.substringBefore(':')
        if(direct in packages) return direct
        return processes.map { it.substringBefore(':') }.filter { it in packages }.distinct().singleOrNull()
    }
}

class DeviceStatusActivity : Activity() {
    private data class Disk(val id:String,val name:String,val total:Long?,val free:Long?,val adopted:Boolean=false)
    private data class Snapshot(val at:Long,val ramTotal:Long,val ramAvailable:Long,val ownPss:Long,val disks:List<Disk>,
                                val thermal:String,val remote:String,val uptime:Long,val visibleVolumeApps:Map<String,Int>,val vpn:String)
    private data class AppSpace(val name:String,val packageName:String,val bytes:Long?,val cache:Long?,val volume:String,
        val code:Long?,val data:Long?,val system:Boolean?,val enabled:Boolean?,val lastUsed:Long?,val volumeId:String?=null,val uid:Int?=null)
    private data class InventoryReport(val apps:List<AppSpace>,val access:Boolean,val complete:Boolean)
    private enum class AppSort { SIZE, RECENT, OLDEST, NAME }
    private enum class AppFilter { ALL, USER, SYSTEM, UNKNOWN }
    private enum class Page { OVERVIEW, ADVANCED, STORAGE, PROCESSES, USB }
    private enum class ProcessSort { RAM, CPU, NAME }
    private var processSort=ProcessSort.RAM
    private var restoreFocusTag:String?=null
    private var processRenderRevision=0
    private sealed class PageRead {
        data class Overview(val snapshot:Snapshot,val advanced:AdvancedDiagnostics.Result?):PageRead()
        data class Advanced(val result:AdvancedDiagnostics.Result):PageRead()
        data class Storage(val report:InventoryReport):PageRead()
        data class Apps(val report:InventoryReport):PageRead()
        data class Usb(val snapshot:Snapshot,val report:InventoryReport):PageRead()
        data class Processes(val report:ProcessReport):PageRead()
    }
    private data class ManagedApp(val packageName:String,val label:String,val pss:Long?,val keyboard:Boolean,val cachedCandidate:Boolean)
    private data class ProcessGroup(val key:String,val label:String,val pss:Long?,val samples:List<AdvancedDiagnostics.ProcessSample>,val app:ManagedApp?,val cacheState:ProcessManagement.PlaybackState)
    private data class ProcessReport(val apps:List<ManagedApp>,val pssAvailable:Boolean,val groups:List<ProcessGroup>,val details:AdvancedDiagnostics.Result)
    private lateinit var root:LinearLayout
    private lateinit var toolbar:LinearLayout
    private lateinit var statusStrip:LinearLayout
    private lateinit var refreshButton:ListEntry
    private var rdController:RealDebridFooter?=null
    private var rdStatus:com.luncher.domain.accounts.RealDebridAccount.Status?=null
    private var rdHeaderIcon:ListEntry?=null
    private var rdHeaderLabel:TextView?=null
    private var rdHeaderSpacer:View?=null
    private lateinit var subheading:TextView
    private lateinit var dashboard:LinearLayout
    private lateinit var scroll:ScrollView
    private var activeViewportPane:LinearLayout?=null
    private data class Panel(val view:LinearLayout,val pane:LinearLayout?,val scrollY:Int)
    private val panelCache=mutableMapOf<Page,Panel>()
    private var searchResultsChanged:(()->Unit)?=null
    private var globalSearchDialog:android.app.AlertDialog?=null
    private var moveDialog:android.app.AlertDialog?=null
    private var pendingMove:Pair<String,String>?=null
    private data class AppViewState(val sort:AppSort,val filter:AppFilter,val volume:String?)
    private val appViewStates=mutableMapOf<Page,AppViewState>()
    private lateinit var tabs:List<ListEntry>
    private var page=Page.PROCESSES
    private var snapshot:Snapshot?=null
    private var advancedResult:AdvancedDiagnostics.Result?=null
    private var storageRows:List<AppSpace> = emptyList()
    private var managerRows:List<AppSpace> = emptyList()
    private var managerLoaded=false
    private var managerComplete=false
    private var storageComplete=false
    private var appSort=AppSort.RECENT
    private var appVolume:String?=null
    private var appFilter=AppFilter.USER
    private var storageAccess=false
    private var storageLoaded=false
    private var processReport:ProcessReport?=null
    private var playbackReview=false
    private val playbackSelected=mutableSetOf<String>()
    private var restartRequested=false
    private var authorizationPending=false
    private var lifecycleAuthorizing=false
    private var lifecycleRunning=false
    private val lifecycleToken=Any()
    private var lifecycleResult:LocalShizukuLifecycle.Result?=null
    private val shizukuPreference by lazy { DeviceShizukuPreference(this) }
    private val shizukuRaw by lazy { if(Build.VERSION.SDK_INT>=26) DeviceShizukuClient(this,::onShizukuChanged) else null }
    private val shizuku get()=shizukuRaw.takeIf { shizukuPreference.enabled }
    private var busy=false
    private var failure=false
    private var pool:ExecutorService?=null
    private var task:Future<*>?=null
    private var generation=0
    private val theme by lazy { ScreenTheme(graph.appearanceSettings) { panelCache.clear(); render() } }
    private val menu get()=PopupAppearance.read(this)
    private val roles:ColorRoles get()=menu.roles(theme.roles)
    private val gap:Int get()=dp(10)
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
        statusStrip=LinearLayout(this).apply { orientation=LinearLayout.HORIZONTAL; gravity=Gravity.CENTER_VERTICAL }
        root.addView(statusStrip,LinearLayout.LayoutParams(-1,-2))
        refreshButton=action("Refresh") { readPage() }.apply {
            id=View.generateViewId(); tag="refresh"
            gravity=Gravity.CENTER
            setPadding(dp(6),dp(4),dp(6),dp(4))
            (getChildAt(0) as TextView).apply {
                gravity=Gravity.CENTER
                textSize=13f
                layoutParams=LinearLayout.LayoutParams(-2,-2)
            }
        }
        rdController=graph.realDebrid?.let { account -> RealDebridFooter(this,account) { value ->
            rdStatus=value
            updateRealDebridHeader()
        } }
        statusStrip.addOnLayoutChangeListener { _,left,_,right,_,oldLeft,_,oldRight,_ ->
            if(right-left != oldRight-oldLeft) updateRealDebridHeader()
        }
        toolbar=LinearLayout(this).apply { orientation=LinearLayout.HORIZONTAL }
        tabs=listOf(Page.PROCESSES,Page.ADVANCED,Page.USB).map { destination ->
            action("") { select(destination) }
        }
        tabs.forEachIndexed { i,tab ->
            tab.id=View.generateViewId()
            tab.tag="toolbar-"+i
            toolbar.addView(tab,LinearLayout.LayoutParams(0,-2,1f).apply { if(i>0) marginStart=gap })
        }
        root.addView(toolbar,LinearLayout.LayoutParams(-1,-2).apply { topMargin=dp(6) })
        subheading=label("",12f,rootText)
        root.addView(subheading,LinearLayout.LayoutParams(-1,-2))
        dashboard=column().apply { setPadding(0,dp(2),0,dp(8)) }
        scroll=ScrollView(this).apply {
            id=View.generateViewId()
            isFillViewport=true
            isFocusable=true
            isVerticalScrollBarEnabled=true
            addView(dashboard)
        }
        root.addView(scroll,LinearLayout.LayoutParams(-1,0,1f))
        scroll.addOnLayoutChangeListener { _,_,_,_,_,_,_,_,_ -> resizeViewportPane() }
        tabs.forEachIndexed { i,tab ->
            if(i>0) tab.nextFocusLeftId=tabs[i-1].id
            if(i<tabs.lastIndex) tab.nextFocusRightId=tabs[i+1].id
            tab.nextFocusDownId=scroll.id
        }
        setContentView(root)
        loadVisibleApps()
        render()
        tabs.first().requestFocus()
    }

    override fun onStart() {
        super.onStart()
        pool=Executors.newSingleThreadExecutor()
        theme.start()
        rdController?.start()
        shizuku?.start()
        if(!managerLoaded) { loadVisibleApps(); render() }
        if(LocalShizukuLifecycle.enterPanel(applicationContext,lifecycleToken,::onLifecycleResult)) lifecycleRunning=true
        if(!lifecycleRunning) readPage()
    }

    override fun onResume() {
        super.onResume()
        if(::root.isInitialized) render()
    }

    override fun onStop() {
        generation++
        rdController?.stop()
        task?.cancel(true)
        shizukuRaw?.stop()
        if(isFinishing) LocalShizukuLifecycle.leavePanel(applicationContext,lifecycleToken)
        task=null
        moveDialog?.dismiss(); moveDialog=null
        globalSearchDialog?.dismiss(); globalSearchDialog=null; searchResultsChanged=null
        panelCache.clear()
        appViewStates.clear()
        activeViewportPane=null
        dashboard.removeAllViews()
        managerRows=emptyList(); managerLoaded=false; managerComplete=false
        storageRows=emptyList(); storageLoaded=false
        processReport=null; advancedResult=null; snapshot=null; playbackSelected.clear()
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

    override fun onDestroy() {
        if(!isChangingConfigurations) LocalShizukuLifecycle.leavePanel(applicationContext,lifecycleToken)
        super.onDestroy()
    }

    @Suppress("DEPRECATION", "OVERRIDE_DEPRECATION")
    override fun onBackPressed() {
        super.onBackPressed()
    }

    private fun installedShizukuManager():ApplicationInfo? = diagnosticOrNull("installed Shizuku manager") {
        packageManager.getApplicationInfo(DeviceShizukuPreference.MANAGER_PACKAGE,0)
    }

    private fun visibleInstalledApplications():List<ApplicationInfo> {
        val visible=diagnosticOrNull("visible application names") { packageManager.getInstalledApplications(0) }.orEmpty()
        // The manager has a narrow manifest package query, even without its server or TV launcher.
        return (visible+listOfNotNull(installedShizukuManager())).distinctBy { it.packageName }
    }

    private fun unmeasuredApp(app:ApplicationInfo)=AppSpace(
        runCatching { app.loadLabel(packageManager).toString() }.getOrDefault(app.packageName),app.packageName,
        null,null,"—",null,null,(app.flags and (ApplicationInfo.FLAG_SYSTEM or ApplicationInfo.FLAG_UPDATED_SYSTEM_APP))!=0,
        app.enabled,null,DeviceInventory.volumeForApk(app.sourceDir),app.uid)

    private fun loadVisibleApps() {
        if(managerLoaded) return
        managerRows=visibleInstalledApplications().map(::unmeasuredApp)
        managerLoaded=true
    }

    private fun select(next:Page) {
        if(page==next) return
        panelCache[page]=Panel(dashboard,activeViewportPane,scroll.scrollY)
        appViewStates[page]=AppViewState(appSort,appFilter,appVolume)
        page=next
        val settings=appViewStates[next]
        appSort=settings?.sort ?: if(next==Page.USB) AppSort.SIZE else AppSort.RECENT
        appFilter=settings?.filter ?: if(next==Page.USB) AppFilter.ALL else AppFilter.USER
        appVolume=settings?.volume
        val cached=panelCache.remove(next)
        scroll.removeView(dashboard)
        dashboard=cached?.view ?: column().apply { setPadding(0,dp(2),0,dp(8)) }
        activeViewportPane=cached?.pane
        scroll.addView(dashboard)
        scroll.scrollTo(0,cached?.scrollY ?: 0)
        render(reuseExisting=cached!=null)
        val selectedPage=page
        scroll.post { if(page==selectedPage) { scroll.scrollTo(0,cached?.scrollY ?: 0); resizeViewportPane() } }
    }

    /** One snapshot per device-screen opening or explicit refresh; tab switches reuse it. */
    private fun readPage() {
        if(lifecycleRunning) return
        val service=pool ?: return
        task?.cancel(true)
        shizuku?.cancel()
        val request=++generation
        failure=false
        busy=true
        render(reuseExisting=true)
        task=service.submit(Runnable {
            val initial=diagnosticOrNull("device snapshot") { collect() }
            val processes=if(!Thread.currentThread().isInterrupted) diagnosticOrNull("process and sensors snapshot") { readProcessReport() } else null
            if(Thread.currentThread().isInterrupted) return@Runnable
            runOnUiThread {
                if(generation!=request || pool==null) return@runOnUiThread
                panelCache.clear()
                snapshot=initial ?: snapshot
                if(processes!=null) { processReport=processes; advancedResult=processes.details }
                render()
            }
            val inventory=if(!Thread.currentThread().isInterrupted) diagnosticOrNull("installed app inventory") { scanApps() } else null
            val full=if(inventory!=null && !Thread.currentThread().isInterrupted) diagnosticOrNull("volume snapshot") { collect(inventory.apps.mapNotNull { it.volumeId }.toSet()) } else null
            if(Thread.currentThread().isInterrupted) return@Runnable
            runOnUiThread {
                if(generation!=request || pool==null) return@runOnUiThread
                busy=false
                panelCache.clear()
                failure=initial==null && processes==null && inventory==null
                snapshot=full ?: snapshot
                if(inventory!=null) {
                    managerRows=inventory.apps; managerComplete=inventory.complete; managerLoaded=true; storageAccess=inventory.access
                    pendingMove?.let { (name,target) ->
                        if(managerRows.any { it.packageName==name && it.volumeId==target }) {
                            pendingMove=null
                            Toast.makeText(this,"Move verified on fresh inventory.",Toast.LENGTH_LONG).show()
                        }
                    }
                }
                if(processes!=null) playbackSelected.retainAll(processes.apps.filter { it.cachedCandidate }.map { it.packageName }.toSet())
                render()
            }
        })
    }

    private fun refreshProcesses() {
        val service=pool ?: return
        if(busy) return
        val request=++generation
        busy=true
        render()
        task=service.submit(Runnable {
            val result=diagnosticOrNull("fresh process state") { readProcessReport() }
            if(Thread.currentThread().isInterrupted) return@Runnable
            runOnUiThread {
                if(generation!=request || pool==null) return@runOnUiThread
                busy=false
                if(result!=null) {
                    panelCache.remove(Page.ADVANCED)
                    processReport=result; advancedResult=result.details
                    playbackSelected.retainAll(result.apps.filter { it.cachedCandidate }.map { it.packageName }.toSet())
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

    private fun collect(appVolumeIds:Set<String> = emptySet()):Snapshot {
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
        disks+=disk("internal","Internal storage",diagnosticOrNull("internal storage path") { android.os.Environment.getDataDirectory().path })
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
        if(Build.VERSION.SDK_INT>=26) {
            val ownVolume=DeviceInventory.volumeForApk(applicationInfo.sourceDir)
            val adopted=(appVolumeIds+listOfNotNull(ownVolume)).filter { it!="internal" }.distinct()
            val stats=diagnosticOrNull("volume capacity service") { getSystemService(StorageStatsManager::class.java) }
            for(id in adopted) if(disks.none { it.id.equals(id,true) }) {
                val uuid=runCatching { UUID.fromString(id) }.getOrNull() ?: continue
                val total=diagnosticOrNull("adopted total") { stats?.getTotalBytes(uuid) }
                val free=diagnosticOrNull("adopted free") { stats?.getFreeBytes(uuid) }
                disks+=Disk(id,"USB / adopted apps",total?.takeIf { it>0 },free,true)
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
        val visibleApps=diagnosticOrNull("visible installed package counts") {
            packageManager.getInstalledApplications(0).mapNotNull { DeviceInventory.volumeForApk(it.sourceDir) }.groupingBy { it }.eachCount()
        }.orEmpty()
        val vpn=diagnosticOrNull("VPN status") {
            val manager=getSystemService(android.net.ConnectivityManager::class.java)
            val caps=manager?.let { m -> m.activeNetwork?.let(m::getNetworkCapabilities) }
            when { caps==null -> "Unavailable"; caps.hasTransport(android.net.NetworkCapabilities.TRANSPORT_VPN) -> "Connected"; else -> "Not visible" }
        } ?: "Unavailable"
        return Snapshot(System.currentTimeMillis(),memory?.totalMem ?: 0L,memory?.availMem ?: -1L,pss,disks.distinctBy { it.id },thermal,remote,SystemClock.elapsedRealtime(),visibleApps,vpn)
    }

    internal fun autoStopRamSnapshot():Map<String,Long>? =
        processReport?.details?.processes?.associate { it.process to it.bytes }

    /** Reuses the screen's serial executor; no worker or polling when the chooser is closed. */
    internal fun readAutoStopRam(result:(Map<String,Long>?)->Unit):Future<*>? = pool?.submit {
        val rows=diagnosticOrNull("Auto-stop PSS snapshot") {
            shizuku?.readPssOnly() ?: AdvancedDiagnostics.readPssOnly(this)
        }
        if(!Thread.currentThread().isInterrupted) runOnUiThread {
            if(!isFinishing && !isDestroyed) result(rows?.associate { it.process to it.bytes })
        }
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
            samples=if(via.samples.isNotEmpty()) via.samples else fallback.samples,accounting=via.accounting ?: fallback.accounting,remoteBattery=remote,vpn=via.vpn ?: fallback.vpn)
    }

    private fun showGlobalSearch() {
        globalSearchDialog?.dismiss()
        val content=column().apply { setPadding(dp(14),dp(8),dp(14),dp(4)) }
        val query=android.widget.EditText(this).apply {
            setSingleLine(true); hint="App, package or process"; textSize=15f
            inputType=android.text.InputType.TYPE_CLASS_TEXT
            imeOptions=android.view.inputmethod.EditorInfo.IME_ACTION_DONE
        }
        fun styleSearchInput() {
            // Generic popup styling inverts focused TextViews but EditText has no matching
            // filled focus surface. Give it an explicit opaque surface and a non-stateful color.
            val surface=actualCard
            val text=readable(menu.foreground,surface,4.5)
            query.background=roundRect(surface,menu.corner(this))
            query.setPadding(dp(10),dp(5),dp(10),dp(5))
            query.setTextColor(text)
            query.setHintTextColor(text)
            val accent=DeviceChartColors.category(surface,0)
            val selection=composite(alpha(accent,.30f),surface)
            query.highlightColor=if(adaptiveContrast(text,selection)>=4.5) selection else composite(alpha(text,.10f),surface)
            if(Build.VERSION.SDK_INT>=29) query.textCursorDrawable?.mutate()?.let { cursor ->
                cursor.setTint(text); query.textCursorDrawable=cursor
            }
        }
        val controls=LinearLayout(this).apply {
            orientation=LinearLayout.HORIZONTAL
            addView(query,LinearLayout.LayoutParams(0,-2,1f))
            addView(action("×",rootText) { query.text.clear(); query.requestFocus() }.apply { contentDescription="Clear search" },LinearLayout.LayoutParams(dp(40),-2))
        }
        content.addView(controls)
        val results=column()
        val managerFallback=installedShizukuManager()?.let(::unmeasuredApp)
        val resultScroll=ScrollView(this).apply { isFillViewport=false; addView(results) }
        content.addView(resultScroll,LinearLayout.LayoutParams(-1,dp(270)))
        fun finish(action:()->Unit) { globalSearchDialog?.dismiss(); action() }
        fun update() {
            val text=query.text.toString()
            if(text.isBlank()) {
                results.removeAllViews()
                results.addView(label("Type a name, package or process to search",14f,rootText))
                return
            }
            val apps=(managerRows+listOfNotNull(managerFallback)).distinctBy { it.packageName }.sortedBy { it.name.lowercase(Locale.ROOT) }
            val packages=apps.map { it.packageName }.toSet()
            val groups=processReport?.groups.orEmpty().distinctBy { it.key }
            val joined=groups.groupBy { group -> DeviceGlobalSearch.appFor(group.key,group.samples.map { it.name },packages) }
            results.removeAllViews()
            var matches=0
            fun matchesGroup(group:ProcessGroup)=DeviceGlobalSearch.matches(text,listOf(group.key,group.label)+group.samples.map { it.name })
            fun addProcess(group:ProcessGroup,indent:Boolean,includeAll:Boolean) {
                val samples=group.samples.filter { includeAll || DeviceGlobalSearch.matches(text,listOf(it.name,it.pid.toString())) || DeviceGlobalSearch.matches(text,listOf(group.key,group.label)) }
                if(samples.isEmpty()) {
                    val row=action(group.label+" · "+(group.pss?.let(::bytes) ?: "PSS unavailable"),rootText) { finish { openProcessGroup(group) } }
                    row.setPadding(dp(if(indent) 24 else 5),dp(2),dp(5),dp(2)); results.addView(row)
                } else for(sample in samples) {
                    val cpu=sample.cpu?.let { String.format(Locale.ROOT,"%.1f%%",it) } ?: "—"
                    val row=action(sample.name+" · "+bytes(sample.bytes)+" · CPU "+cpu+" · PID "+sample.pid,rootText) { finish { openProcessGroup(group.copy(samples=listOf(sample))) } }
                    row.setPadding(dp(if(indent) 24 else 5),dp(2),dp(5),dp(2))
                    (row.getChildAt(0) as TextView).apply { gravity=Gravity.START; maxLines=1; ellipsize=TextUtils.TruncateAt.END }
                    results.addView(row)
                }
            }
            for(app in apps) {
                val children=joined[app.packageName].orEmpty()
                val appMatch=DeviceGlobalSearch.matches(text,listOf(app.name,app.packageName))
                val childMatches=children.filter(::matchesGroup)
                if(!appMatch && childMatches.isEmpty()) continue
                matches++
                val row=ListEntry(this@DeviceStatusActivity).apply {
                    orientation=LinearLayout.HORIZONTAL; gravity=Gravity.CENTER_VERTICAL
                    minimumHeight=dp(34); isFocusable=true; isFocusableInTouchMode=true
                    addView(ImageView(this@DeviceStatusActivity).apply {
                        setImageDrawable(runCatching { packageManager.getApplicationIcon(app.packageName) }.getOrNull() ?: packageManager.defaultActivityIcon)
                    },LinearLayout.LayoutParams(dp(22),dp(22)).apply { marginEnd=dp(6) })
                    val volume=when { app.volumeId=="internal" -> "Internal"; app.volumeId!=null -> "USB / adopted"; else -> "Volume unavailable" }
                    addView(label(app.name+" · "+volume,14f,rootText).apply { maxLines=1; ellipsize=TextUtils.TruncateAt.END; isDuplicateParentStateEnabled=true; setTextColor(stateColors(rootText,roles.inverseOnSurface)) })
                    contentDescription=app.name+" "+app.packageName+" "+volume
                    style(roles); setOnClickListener { finish { showAppDetails(app) } }
                }
                results.addView(row)
                (if(appMatch) children else childMatches).forEach { addProcess(it,true,appMatch) }
            }
            val unmatched=joined[null].orEmpty().filter(::matchesGroup)
            if(unmatched.isNotEmpty()) results.addView(label("Processes without matched app",15f,rootText))
            unmatched.forEach { matches++; addProcess(it,false,false) }
            if(matches==0) results.addView(label(if(busy) "Reading snapshot…" else "No matches",14f,rootText))
            if(busy && matches>0) results.addView(label("Snapshot still refreshing…",12f,rootText))
        }
        query.addTextChangedListener(object:android.text.TextWatcher {
            override fun beforeTextChanged(s:CharSequence?,start:Int,count:Int,after:Int) {}
            override fun onTextChanged(s:CharSequence?,start:Int,before:Int,count:Int) { update() }
            override fun afterTextChanged(s:android.text.Editable?) {}
        })
        query.setOnEditorActionListener { view,actionId,_ ->
            if(actionId==android.view.inputmethod.EditorInfo.IME_ACTION_DONE) {
                (getSystemService(Context.INPUT_METHOD_SERVICE) as? android.view.inputmethod.InputMethodManager)?.hideSoftInputFromWindow(view.windowToken,0)
                true
            } else false
        }
        val dialog=LuncherAlertDialogBuilder(this).setTitle("Search").setView(content).setNegativeButton(android.R.string.cancel,null).create()
        dialog.setOnShowListener { dialog.applyPopupAppearance(); styleSearchInput() }
        globalSearchDialog=dialog
        dialog.show()
        styleSearchInput()
        searchResultsChanged=::update
        dialog.setOnDismissListener {
            searchResultsChanged=null; globalSearchDialog=null
            root.findViewWithTag<View>("global-search")?.requestFocus()
        }
        update()
        query.requestFocus()
    }

    /** The existing control opens one native, remote-friendly mode selector. */
    private fun showShizukuControl() {
        if(lifecycleRunning || busy) return
        if(shizukuRaw==null) { Toast.makeText(this,"Shizuku unavailable on this device",Toast.LENGTH_LONG).show(); return }
        val modes=DeviceShizukuPreference.Mode.entries
        LuncherAlertDialogBuilder(this)
            .setTitle("Shizuku · "+shizukuPreference.mode.title)
            .setSingleChoiceItems(modes.map { it.title }.toTypedArray(),modes.indexOf(shizukuPreference.mode)) { dialog,index ->
                dialog.dismiss()
                val mode=modes[index]
                generation++
                task?.cancel(true); task=null
                shizukuRaw?.stop()
                lifecycleRunning=true
                lifecycleAuthorizing=false
                authorizationPending=false
                busy=true
                if(mode!=DeviceShizukuPreference.Mode.ALWAYS)
                    Toast.makeText(this,"Stopping the Shizuku server also affects other Shizuku apps.",Toast.LENGTH_LONG).show()
                render(reuseExisting=true)
                LocalShizukuLifecycle.selectMode(applicationContext,lifecycleToken,mode,::onLifecycleResult)
            }
            .setNegativeButton(android.R.string.cancel,null)
            .show()
    }

    private fun onLifecycleResult(result:LocalShizukuLifecycle.Result) {
        runOnUiThread {
            lifecycleRunning=false
            lifecycleResult=result
            if(pool==null || isFinishing || isDestroyed) return@runOnUiThread
            busy=false
            panelCache.clear()
            processReport=null; advancedResult=null; playbackSelected.clear()
            if(shizukuPreference.enabled) {
                lifecycleAuthorizing=result==LocalShizukuLifecycle.Result.RUNNING
                shizukuRaw?.start()
                if(lifecycleAuthorizing) {
                    onShizukuChanged()
                    if(lifecycleAuthorizing) { readPage(); return@runOnUiThread }
                }
            }
            if(result!=LocalShizukuLifecycle.Result.RUNNING && result!=LocalShizukuLifecycle.Result.STOPPED)
                Toast.makeText(this,"Shizuku state could not be verified. Select its mode to authorize local ADB.",Toast.LENGTH_LONG).show()
            readPage()
        }
    }

    private fun openShizukuManager() {
        val intent=packageManager.getLeanbackLaunchIntentForPackage(DeviceShizukuPreference.MANAGER_PACKAGE)
            ?: packageManager.getLaunchIntentForPackage(DeviceShizukuPreference.MANAGER_PACKAGE)
            ?: Intent(Intent.ACTION_MAIN).setComponent(ComponentName(DeviceShizukuPreference.MANAGER_PACKAGE,DeviceShizukuPreference.MANAGER_ACTIVITY))
        runCatching { startActivity(intent) }.onFailure {
            Toast.makeText(this,"Shizuku manager could not be opened. Open it from Android app settings.",Toast.LENGTH_LONG).show()
        }
    }

    private fun onShizukuChanged() {
        if(pool==null) return
        if(lifecycleAuthorizing) {
            when(shizuku?.status()) {
                DeviceShizukuClient.Status.NEED_PERMISSION -> { lifecycleAuthorizing=false; authorizeShizuku() }
                DeviceShizukuClient.Status.AUTHORIZED -> { lifecycleAuthorizing=false; readPage() }
                else -> if(!busy) render(reuseExisting=true)
            }
            return
        }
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
                    addView(panelAction("Authorize Shizuku",cardText,::authorizeShizuku))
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
        val local=visibleInstalledApplications().associateBy { it.packageName }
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
            val volumeId=entry.volume ?: DeviceInventory.volumeForApk(app?.sourceDir)
            val uuid=if(Build.VERSION.SDK_INT>=26) when(volumeId) {
                "internal"->StorageManager.UUID_DEFAULT
                null->app?.storageUuid
                else->runCatching { UUID.fromString(volumeId) }.getOrNull()
            } else null
            val measured=if(uuid!=null && stats!=null) runCatching { stats.queryStatsForPackage(uuid,entry.name,Process.myUserHandle()) }.getOrNull()
                ?: if(entry.uid!=null && uidCount[entry.uid]==1) runCatching { stats.queryStatsForUid(uuid,entry.uid) }.getOrNull() else null
                else null
            val code=measured?.appBytes?.takeIf { it>=0 }
            val data=measured?.dataBytes?.takeIf { it>=0 }
            val bytes=if(code!=null && data!=null && Long.MAX_VALUE-code>=data) code+data else null
            val cache=measured?.cacheBytes?.takeIf { it>=0 }
            val system=app?.let { (it.flags and (ApplicationInfo.FLAG_SYSTEM or ApplicationInfo.FLAG_UPDATED_SYSTEM_APP))!=0 } ?: entry.system
            val volume=if(Build.VERSION.SDK_INT>=26 && uuid==StorageManager.UUID_DEFAULT) "Internal" else if(uuid!=null) "USB / adopted" else "Volume unavailable"
            rows+=AppSpace(name,entry.name,bytes,cache,volume,code,data,system,app?.enabled ?: entry.enabled,used[entry.name],volumeId,entry.uid ?: app?.uid)
        }
        return InventoryReport(rows,access,shell!=null)
    }

    /** History consists solely of the last 40 explicit openings/refreshes; no app activity or names saved. */


    private fun render(reuseExisting:Boolean=false) {
        if(!::root.isInitialized) return
        val processRevision=++processRenderRevision
        val previousScroll=scroll.scrollY
        val previousFocus=restoreFocusTag ?: (currentFocus?.tag as? String)
        restoreFocusTag=null
        window.setBackgroundDrawable(ColorDrawable(theme.roles.screen))
        root.background=roundRect(actualRoot,menu.corner(this))
        renderFixedHeader()
        subheading.visibility=if(busy || failure) View.VISIBLE else View.GONE
        subheading.setTextColor(rootText)
        subheading.text=if(failure) "Could not refresh" else "Refreshing…"
        scroll.nextFocusUpId=tabs[when(page){Page.ADVANCED->1;Page.USB->2;else->0}].id
        if(!reuseExisting || page==Page.ADVANCED) {
            activeViewportPane=null
            dashboard.removeAllViews()
            if(shizukuPreference.enabled && shizuku?.status()==DeviceShizukuClient.Status.NEED_PERMISSION) drawShizukuConnection()
            when(page) {
            Page.OVERVIEW -> snapshot?.let { drawOverview(it) } ?: emptyCard(if(busy) "Reading RAM and volumes…" else "Select Refresh to read device status.")
            Page.ADVANCED -> drawAdvancedSections()
            Page.STORAGE -> drawStorageSections()
            Page.PROCESSES -> drawManagerSections()
            Page.USB -> drawUsb()
            }
        }
        // Dashboard typography is sized for the TV viewport, independent of menu zoom/spacing.
        // Android accessibility font scale and the selected typeface remain respected.
        PopupAppearance.applyFonts(root,menu.copy(textScalePercent=100))
        updateRealDebridHeader()
        emphasizeDashboardTitles(root)
        searchResultsChanged?.invoke()
        // Keep position through an asynchronous read or theme change; changing tabs resets it.
        val renderedGeneration=generation
        val renderedPage=page
        if(renderedPage==Page.ADVANCED) {
            // Restore synchronously, before another D-pad event can land on the rebuilt panel.
            val target=previousFocus?.let { root.findViewWithTag<View>(it) }
                ?.takeIf { it.visibility==View.VISIBLE && it.isFocusable && it.isEnabled }
            val restored=target?.requestFocus()==true
            val focusAfterRender=currentFocus
            scroll.post {
                // A queued refresh must not restore an obsolete focus or override a later key.
                if(generation==renderedGeneration && page==renderedPage && processRevision==processRenderRevision && currentFocus===focusAfterRender) {
                    scroll.scrollTo(0,previousScroll)
                    if(!restored && target!=null) target.requestFocus()
                    else if(target==null && (currentFocus==null || currentFocus==scroll || currentFocus==tabs.first()))
                        dashboard.getFocusables(View.FOCUS_DOWN).firstOrNull { it!==scroll }?.requestFocus()
                }
            }
        } else scroll.post { if(generation==renderedGeneration && page==renderedPage) {
            scroll.scrollTo(0,previousScroll)
            val target=previousFocus?.let { root.findViewWithTag<View>(it) }?.takeIf { it.visibility==View.VISIBLE }
            if(target!=null) target.requestFocus() else if(currentFocus==null || currentFocus==scroll || currentFocus==tabs.first()) dashboard.getFocusables(View.FOCUS_DOWN).firstOrNull { it!==scroll }?.requestFocus()
        } }
    }

    /** Fit only inside the free header spacer. The existing fixed-size controls never shrink. */
    private fun updateRealDebridHeader() {
        val text=rdHeaderLabel ?: return
        val icon=rdHeaderIcon ?: return
        val width=statusStrip.width.takeIf { it>0 }
            ?: ((root.width.takeIf { it>0 } ?: resources.displayMetrics.widthPixels)-root.paddingLeft-root.paddingRight)
        val fixedWidth=(0 until statusStrip.childCount).sumOf { index ->
            val child=statusStrip.getChildAt(index)
            if(child===text || child===rdHeaderSpacer || child.visibility==View.GONE) 0 else {
                val params=child.layoutParams as LinearLayout.LayoutParams
                val measured=if(params.width>=0) params.width else {
                    child.measure(View.MeasureSpec.UNSPECIFIED,View.MeasureSpec.UNSPECIFIED)
                    child.measuredWidth
                }
                measured+params.marginStart+params.marginEnd
            }
        }
        val candidates=RealDebridHeaderText.candidates(rdStatus,System.currentTimeMillis())
        val available=(width-fixedWidth-dp(8)).coerceAtLeast(0)
        val fitted=RealDebridHeaderText.fit(candidates,available) { value ->
            kotlin.math.ceil(text.paint.measureText(value).toDouble()).toInt()+text.paddingLeft+text.paddingRight
        }
        if(text.text.toString()!=fitted) text.text=fitted
        val description=getString(R.string.settings_rd_title)+" · "+candidates.first()
        icon.contentDescription=description+if(rdStatus?.let { it.unavailable && it.checkedAt!=null && !it.needsLink }==true)
            getString(R.string.settings_rd_stale) else ""
    }

    private fun renderFixedHeader() {
        statusStrip.removeAllViews()
        rdHeaderIcon=null
        rdHeaderLabel=null
        rdHeaderSpacer=null
        val result=advancedResult
        fun temp(value:Float?)=value?.let { String.format(Locale.ROOT,"%.1f °C",it) } ?: "—"
        fun metric(kind:OverviewIcon.Kind,text:String,category:Int) {
            statusStrip.addView(LinearLayout(this).apply {
                orientation=LinearLayout.HORIZONTAL; gravity=Gravity.CENTER_VERTICAL
                addView(OverviewIcon(this@DeviceStatusActivity,kind,DeviceChartColors.category(actualRoot,category)),LinearLayout.LayoutParams(dp(22),dp(22)).apply { marginEnd=dp(5) })
                addView(label(text,14f,rootText))
            },LinearLayout.LayoutParams(-2,-2).apply { marginEnd=dp(15) })
        }
        metric(OverviewIcon.Kind.REMOTE,result?.remoteBattery?.let { "$it%" } ?: "—",2)
        metric(OverviewIcon.Kind.CPU,"CPU "+temp(result?.temperatures?.cpu),0)
        metric(OverviewIcon.Kind.GPU,"GPU "+temp(result?.temperatures?.gpu),4)
        fun configIcon(kind:OverviewIcon.Kind,category:Int,description:String,focusTag:String,click:()->Unit):ListEntry {
            val entry=ListEntry(this).apply {
                tag=focusTag; isFocusable=true; isFocusableInTouchMode=true; gravity=Gravity.CENTER
                minimumHeight=dp(36); contentDescription=description
                val glyph=if(kind==OverviewIcon.Kind.REAL_DEBRID) ImageView(this@DeviceStatusActivity).apply {
                    setImageResource(R.drawable.real_debrid_mark)
                    scaleType=ImageView.ScaleType.FIT_CENTER
                    // Match the visible bell height inside the identical 22dp glyph slot.
                    setPadding(dp(3),dp(3),dp(3),dp(3))
                    importantForAccessibility=View.IMPORTANT_FOR_ACCESSIBILITY_NO
                } else OverviewIcon(this@DeviceStatusActivity,kind,DeviceChartColors.category(actualRoot,category))
                addView(glyph,LinearLayout.LayoutParams(dp(22),dp(22)))
                style(roles)
                setOnClickListener { click() }
            }
            statusStrip.addView(entry,LinearLayout.LayoutParams(dp(36),-2))
            return entry
        }
        configIcon(OverviewIcon.Kind.VPN,1,getString(R.string.settings_vpn),"vpn-config") { VpnShortcutEditor.show(this) }
        // The status and bell form a compact group; the spacer belongs after the bell.
        // Cap the text only at the actual room left by the measured sensor labels and controls.
        val headerWidth = statusStrip.width.takeIf { it > 0 }
            ?: ((root.width.takeIf { it > 0 } ?: resources.displayMetrics.widthPixels) - root.paddingLeft - root.paddingRight)
        val usedWidth = (0 until statusStrip.childCount).sumOf { index ->
            val child = statusStrip.getChildAt(index)
            val params = child.layoutParams as LinearLayout.LayoutParams
            val width = if (params.width >= 0) params.width else {
                child.measure(View.MeasureSpec.UNSPECIFIED, View.MeasureSpec.UNSPECIFIED)
                child.measuredWidth
            }
            width + params.marginStart + params.marginEnd
        }
        val statusWidth = (headerWidth - usedWidth - dp(36 + 36 + 92 + 99 + if(rdController!=null) 36 else 0)).coerceAtLeast(0)
        statusStrip.addView(label(snapshot?.let { "VPN "+DeviceVpnStatus.label(advancedResult?.vpn,it.vpn,managerRows.map { app -> DeviceVpnStatus.Installed(app.packageName,app.uid,app.system?.not()) },managerComplete)+" · "+DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(it.at)) } ?: "Device Status",12f,rootText).apply {
            maxLines=1; ellipsize=TextUtils.TruncateAt.END; maxWidth=statusWidth
        },LinearLayout.LayoutParams(-2,-2))
        configIcon(OverviewIcon.Kind.BELL,3,getString(R.string.settings_notification_filters),"notification-config") { NotificationFilterEditor.show(this) }
        rdController?.let { controller ->
            rdHeaderIcon=configIcon(OverviewIcon.Kind.REAL_DEBRID,0,getString(R.string.settings_rd_title),"rd-account") {
                controller.options()
            }.apply { id=R.id.settings_rd_footer }
            rdHeaderLabel=label("",13f,rootText).apply {
                id=R.id.settings_rd_status
                maxLines=1
                isFocusable=false
                isFocusableInTouchMode=false
                isClickable=false
                isLongClickable=false
                importantForAccessibility=View.IMPORTANT_FOR_ACCESSIBILITY_NO
            }.also { statusStrip.addView(it,LinearLayout.LayoutParams(-2,-2)) }
        }
        rdHeaderSpacer=View(this).also { statusStrip.addView(it,LinearLayout.LayoutParams(0,1,1f)) }
        val actual=shizukuRaw?.status()
        val state=when {
            actual==DeviceShizukuClient.Status.AUTHORIZED && shizukuPreference.enabled -> "Authorized"
            actual!=null && actual!=DeviceShizukuClient.Status.OFFLINE || lifecycleResult==LocalShizukuLifecycle.Result.RUNNING -> "Server running"
            else -> "Server unavailable"
        }
        val color=when(shizukuPreference.mode) {
            DeviceShizukuPreference.Mode.ALWAYS -> DeviceChartColors.category(actualRoot,5)
            DeviceShizukuPreference.Mode.AUTO -> DeviceChartColors.category(actualRoot,1)
            DeviceShizukuPreference.Mode.OFF -> rootText
        }
        val control=ListEntry(this).apply {
            tag="shizuku-control"; isFocusable=true; isFocusableInTouchMode=true
            orientation=LinearLayout.HORIZONTAL; gravity=Gravity.CENTER_VERTICAL
            minimumHeight=dp(36); setPadding(dp(6),dp(4),dp(6),dp(4))
            addView(OverviewIcon(this@DeviceStatusActivity,OverviewIcon.Kind.LINK,color),LinearLayout.LayoutParams(dp(20),dp(20)).apply { marginEnd=dp(5) })
            addView(label("Shizuku",13f,rootText).apply { isDuplicateParentStateEnabled=true; setTextColor(stateColors(rootText,roles.inverseOnSurface)) })
            contentDescription="Shizuku · "+shizukuPreference.mode.title+" · "+state+" · Change mode"
            style(roles)
            setOnClickListener { showShizukuControl() }
        }
        statusStrip.addView(ListEntry(this).apply {
            tag="global-search"; isFocusable=true; isFocusableInTouchMode=true; gravity=Gravity.CENTER
            minimumHeight=dp(36); contentDescription="Search apps and processes"; style(roles)
            addView(OverviewIcon(this@DeviceStatusActivity,OverviewIcon.Kind.SEARCH,rootText),LinearLayout.LayoutParams(dp(23),dp(23)))
            setOnClickListener { showGlobalSearch() }
        },LinearLayout.LayoutParams(dp(36),-2))
        statusStrip.addView(refreshButton,LinearLayout.LayoutParams(dp(92),-2))
        statusStrip.addView(control,LinearLayout.LayoutParams(dp(99),-2))
        refreshButton.nextFocusDownId=tabs[when(page){Page.ADVANCED->1;Page.USB->2;else->0}].id
        val snap=snapshot
        val internal=snap?.disks?.firstOrNull { it.id=="internal" }
        val usb=snap?.disks.orEmpty().filter { it.id!="internal" }
        val usbTotal=usb.takeIf { it.isNotEmpty() && it.all { d->d.total!=null } }?.sumOf { it.total!! }
        val usbFree=usb.takeIf { it.isNotEmpty() && it.all { d->d.free!=null } }?.sumOf { it.free!! }
        val labels=listOf("Internal Storage","RAM","USB"+(if(usb.size>1) " · combined" else ""))
        val icons=listOf(OverviewIcon.Kind.DISK,OverviewIcon.Kind.RAM,OverviewIcon.Kind.USB)
        val categories=listOf(0,4,2)
        val totals=listOf(internal?.total,snap?.ramTotal,usbTotal)
        val frees=listOf(internal?.free,snap?.ramAvailable,usbFree)
        val active=when(page) { Page.ADVANCED->1; Page.USB->2; else->0 }
        tabs.forEachIndexed { index,tab ->
            tab.removeAllViews()
            tab.isActivated=index==active
            tab.nextFocusUpId=refreshButton.id
            tab.style(roles)
            val accent=DeviceChartColors.category(actualRoot,categories[index])
            val title=LinearLayout(this).apply {
                orientation=LinearLayout.HORIZONTAL; gravity=Gravity.CENTER_VERTICAL
                addView(OverviewIcon(this@DeviceStatusActivity,icons[index],accent),LinearLayout.LayoutParams(dp(24),dp(24)).apply { marginEnd=dp(7) })
                addView(label(labels[index],16f,readable(accent,actualRoot,4.5)).apply { maxLines=1; isDuplicateParentStateEnabled=true; setTextColor(stateColors(readable(accent,actualRoot,4.5),roles.inverseOnSurface)) })
            }
            tab.addView(title)
            val total=totals[index]
            val free=frees[index]
            val used=if(total!=null && free!=null && total>0 && free in 0L..total) fraction(total,free) else 0f
            tab.addView(label(if(total!=null && free!=null && total>0 && free in 0L..total) bytes(free)+" free / "+bytes(total)+" · "+(used*100).roundToInt()+"% used" else "Capacity unavailable",12f,rootText).apply {
                maxLines=1; isDuplicateParentStateEnabled=true; setTextColor(stateColors(rootText,roles.inverseOnSurface))
            })
            tab.addView(android.widget.ProgressBar(this,null,android.R.attr.progressBarStyleHorizontal).apply {
                max=100; progress=(used*100).roundToInt()
                progressTintList=android.content.res.ColorStateList.valueOf(accent)
                progressBackgroundTintList=android.content.res.ColorStateList.valueOf(chartTrack)
            },LinearLayout.LayoutParams(-1,dp(5)).apply { topMargin=dp(3) })
            tab.contentDescription=labels[index]+(if(index==active) " · selected" else "")
        }
    }

    /** Compact overview: only primary categories and a short device strip; details live in their tabs. */
    private fun drawOverview(s:Snapshot) {
        val internal=s.disks.firstOrNull { it.id=="internal" }
        val external=s.disks.filter { it.id!="internal" }
        val usb=external.firstOrNull()
        val result=advancedResult
        fun volumeCount(id:String):String {
            val count=if(managerComplete) managerRows.count { it.volumeId==id } else s.visibleVolumeApps[id]
            return count?.let { "$it "+(if(managerComplete) "installed apps" else "visible apps") } ?: "App count unavailable"
        }
        fun line(card:LinearLayout,value:String) {
            card.addView(label(value,13f,cardText).apply { gravity=Gravity.CENTER; maxLines=1; ellipsize=TextUtils.TruncateAt.END })
        }
        val storageCard=overviewResource("Internal storage",OverviewIcon.Kind.DISK,internal?.total,internal?.free,"Free",0).apply {
            line(this,volumeCount("internal"))
            managerRows.filter { it.volumeId=="internal" && it.bytes!=null }.sortedByDescending { it.bytes }.take(2).forEach { line(this,it.name+" · "+bytes(it.bytes!!)) }
        }
        val ramCard=overviewResource("RAM",OverviewIcon.Kind.RAM,s.ramTotal.takeIf { it>0 },s.ramAvailable.takeIf { s.ramTotal>0 },"Available",4).apply {
            line(this,"Cached PSS · "+(result?.accounting?.cachedPss?.let(::bytes) ?: "—"))
            line(this,"Processes · "+(result?.samples?.size?.takeIf { it>0 }?.toString() ?: "—"))
            line(this,"Luncher PSS · "+s.ownPss.takeIf { it>=0 }?.let(::bytes).orEmpty().ifEmpty { "—" })
        }
        val usbCard=overviewResource("USB storage",OverviewIcon.Kind.USB,usb?.total,usb?.free,"Free",2).apply {
            if(usb!=null) line(this,if(usb.adopted) "Adopted apps · "+volumeCount(usb.id) else "Portable partition")
            external.drop(1).take(2).forEach { disk ->
                line(this,(if(disk.adopted) "Adopted" else "Portable")+" · "+(disk.free?.let(::bytes) ?: "—")+" / "+(disk.total?.let(::bytes) ?: "—"))
                if(disk.adopted) line(this,volumeCount(disk.id))
            }
        }
        val cards=listOf(storageCard,ramCard,usbCard)
        val destinations=listOf(Page.PROCESSES,Page.ADVANCED,Page.USB)
        cards.forEachIndexed { index,card ->
            card.tag="overview-resource-"+index
            card.isFocusable=true
            card.isFocusableInTouchMode=true
            card.setOnClickListener {
                if(index==0) { appSort=AppSort.RECENT; appFilter=AppFilter.USER; appVolume=null; select(Page.PROCESSES) } else select(destinations[index])
            }
            card.setOnFocusChangeListener { _,focused ->
                val color=if(focused) composite(alpha(cardText,.20f),actualCard) else actualCard
                card.background=roundRect(color,menu.corner(this))
                card.findViewWithTag<TextView>("overview-gauge-label")?.setTextColor(adaptiveForeground(color))
            }
        }
        grid(cards,3)
        fun temp(value:Float?)=value?.let { String.format(Locale.ROOT,"%.1f °C",it) } ?: "—"
        val sensors=listOf(
            sensorCard("CPU",temp(result?.temperatures?.cpu),OverviewIcon.Kind.CPU,0),
            sensorCard("GPU",temp(result?.temperatures?.gpu),OverviewIcon.Kind.GPU,1),
            sensorCard("Remote battery",result?.remoteBattery?.let { "$it%" } ?: "—",OverviewIcon.Kind.REMOTE,2)
        )
        grid(sensors,3)
        val uptimeHours=s.uptime/3600000
        dashboard.addView(label("VPN · "+s.vpn+"     |     Uptime · "+(uptimeHours/24)+"d "+(uptimeHours%24)+"h",14f,rootText).apply { gravity=Gravity.CENTER },LinearLayout.LayoutParams(-1,-2).apply { topMargin=gap })
    }

    private fun overviewResource(title:String,kind:OverviewIcon.Kind,total:Long?,free:Long?,freeLabel:String,category:Int,detail:String?=null):LinearLayout =
        column().apply {
            minimumHeight=dp(184)
            background=roundRect(actualCard,menu.corner(this@DeviceStatusActivity))
            elevation=dp(2).toFloat()
            setPadding(dp(14),dp(10),dp(14),dp(10))
            val accent=DeviceChartColors.category(actualCard,category)
            addView(iconHeading(title,kind,accent))
            if(total!=null && free!=null && total>0 && free in 0L..total) {
                val used=fraction(total,free)
                val gauge=FrameLayout(this@DeviceStatusActivity).apply {
                    // No surface fill: the parent's rounded focus surface must remain visible.
                    addView(Gauge(this@DeviceStatusActivity,used,accent,chartTrack),FrameLayout.LayoutParams(-1,-1))
                    addView(label(((used*100).roundToInt()).toString()+"%",19f,adaptiveForeground(actualCard)).apply {
                        tag="overview-gauge-label"; gravity=Gravity.CENTER; setPadding(0,0,0,0)
                    },FrameLayout.LayoutParams(-1,-1))
                }
                addView(gauge,LinearLayout.LayoutParams(dp(82),dp(82)).apply { gravity=Gravity.CENTER_HORIZONTAL; topMargin=dp(8) })
                addView(label(bytes(free)+" "+freeLabel.lowercase(Locale.ROOT),18f,cardText).apply { gravity=Gravity.CENTER })
                addView(label(bytes(total-free)+" used / "+bytes(total),13f,cardText).apply { gravity=Gravity.CENTER; maxLines=1 })
            } else addView(label("Capacity unavailable",16f,cardText).apply { gravity=Gravity.CENTER },LinearLayout.LayoutParams(-1,0,1f))
            if(detail!=null) addView(label(detail,12f,cardText).apply { gravity=Gravity.CENTER; maxLines=1 })
        }

    private fun iconHeading(title:String,kind:OverviewIcon.Kind,accent:Int)=LinearLayout(this).apply {
        orientation=LinearLayout.HORIZONTAL; gravity=Gravity.CENTER_VERTICAL
        addView(OverviewIcon(this@DeviceStatusActivity,kind,accent),LinearLayout.LayoutParams(dp(26),dp(26)).apply { marginEnd=dp(8) })
        addView(label(title,15f,readable(accent,actualCard,4.5)).apply { maxLines=1; ellipsize=TextUtils.TruncateAt.END },LinearLayout.LayoutParams(0,-2,1f))
    }

    private fun sensorCard(title:String,value:String,kind:OverviewIcon.Kind,category:Int)=column().apply {
        background=roundRect(actualCard,menu.corner(this@DeviceStatusActivity))
        elevation=dp(2).toFloat()
        setPadding(dp(12),dp(9),dp(12),dp(9))
        addView(iconHeading(title,kind,DeviceChartColors.category(actualCard,category)))
        addView(label(value,22f,cardText).apply { gravity=Gravity.CENTER })
    }

    private fun drawUsb() {
        val external=snapshot?.disks.orEmpty().filter { it.id!="internal" }
        val adoptedIds=(external.filter { it.adopted }.map { it.id }+managerRows.mapNotNull { it.volumeId }.filter { it!="internal" }).toSet()
        if(external.isNotEmpty()) {
            val strip=LinearLayout(this).apply {
                orientation=LinearLayout.HORIZONTAL
                external.forEach { disk ->
                    val adopted=disk.adopted || disk.id in adoptedIds
                    val free=disk.free?.let(::bytes) ?: "—"
                    val total=disk.total?.let(::bytes) ?: "—"
                    val used=if(disk.total!=null && disk.free!=null && disk.total>0 && disk.free in 0L..disk.total) ((fraction(disk.total,disk.free)*100).roundToInt()).toString()+"% used" else "—"
                    addView(label((if(adopted) "Adopted" else "Portable")+" · "+free+" free / "+total+" · "+used,12f,rootText),LinearLayout.LayoutParams(0,-2,1f))
                }
            }
            dashboard.addView(strip)
        }
        val apps=managerRows.filter { it.volumeId?.let(adoptedIds::contains)==true }
        if(!managerLoaded) emptyCard("Reading USB apps…")
        else drawInventory(apps,managerComplete,true)
    }

    private fun grid(cards:List<LinearLayout>,columns:Int) {
        val row=LinearLayout(this).apply {
            orientation=LinearLayout.HORIZONTAL
            for(index in 0 until columns) addView(cards.getOrNull(index) ?: View(this@DeviceStatusActivity),
                LinearLayout.LayoutParams(0,-1,1f).apply { if(index>0) marginStart=gap })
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
            val gaugeSize=dp(if(compact) 68 else 104)
            val gauge=FrameLayout(this@DeviceStatusActivity).apply {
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
    private fun drawAdvancedSections() { drawProcesses(processReport) }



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
            access.addView(panelAction("Grant usage access",cardText,::openUsageAccess))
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
        if(!storageLoaded) { emptyCard(if(busy) "Reading installed inventory and application sizes…" else "Select Refresh to read applications."); return }
        val measured=storageRows.filter { it.bytes!=null }
        DeviceBreakdown.calculate(measured.map { DeviceBreakdown.Entry(it.name,it.bytes!!) })?.let { breakdown ->
            full(breakdownCard("Application storage","Share of measured package storage",breakdown,"Measured "+measured.size+" packages · Code + data, not entire disk"))
        }
        if(!storageAccess) full(card("Storage access").apply { addView(panelAction("Grant usage access",cardText,::openUsageAccess)) })
        drawInventory(storageRows,storageComplete,false)
    }



    private fun drawManagerSections() {
        if(managerLoaded) drawInventory(managerRows,managerComplete,true)
        else emptyCard(if(busy) "Reading installed applications…" else "Select Refresh for installed application inventory.")
    }

    private fun uninstallProtected(name:String)=UninstallProtection.isProtected(name,packageName,UninstallProtection.selected(this))
    private fun protectedText():Int=readable(composite(alpha(cardText,.65f),actualCard),actualCard,4.5)

    private fun showUninstallProtection(focusTag:String) {
        val selected=UninstallProtection.selected(this)
        val apps=(visibleInstalledApplications().map(::unmeasuredApp)+managerRows+storageRows)
            .distinctBy { it.packageName }
            .filter { it.system==false && it.packageName!=packageName }
            .sortedWith(compareBy<AppSpace> { it.name.lowercase(Locale.ROOT) }.thenBy { it.packageName })
        val pending=apps.map { it.packageName in selected }.toBooleanArray()
        val labels=apps.map { it.name+" ("+it.packageName+")" }.toTypedArray()
        val dialog=LuncherAlertDialogBuilder(this)
            .setTitle("Protect apps from uninstall · Luncher always protected")
            .setMultiChoiceItems(labels,pending) { _,index,checked -> pending[index]=checked }
            .setNegativeButton(android.R.string.cancel,null)
            .setPositiveButton("Save") { _,_ ->
                val names=apps.map { it.packageName }
                UninstallProtection.configure(this,UninstallProtection.updatedSelection(selected,names,names.filterIndexed { index,_ -> pending[index] }.toSet(),packageName))
                restoreFocusTag=focusTag
                render()
            }.show()
        dialog.listView?.requestFocus()
    }

    private fun drawInventory(rows:List<AppSpace>,complete:Boolean,manage:Boolean) {
        val volumeRows=rows.filter { appVolume==null || it.volumeId?.equals(appVolume,true)==true }
        val filtered=volumeRows.filter { when(appFilter) {
            AppFilter.ALL -> true
            AppFilter.USER -> it.system==false
            AppFilter.SYSTEM -> it.system==true
            AppFilter.UNKNOWN -> it.system==null
        } }
        val sorted=when(appSort) {
            AppSort.SIZE -> filtered.sortedWith(compareByDescending<AppSpace> { it.bytes ?: -1L }.thenBy { it.name.lowercase(Locale.ROOT) })
            AppSort.RECENT -> filtered.sortedWith(compareByDescending<AppSpace> { it.lastUsed ?: -1L }.thenBy { it.name.lowercase(Locale.ROOT) })
            AppSort.OLDEST -> filtered.sortedWith(compareBy<AppSpace> { it.lastUsed ?: Long.MAX_VALUE }.thenBy { it.name.lowercase(Locale.ROOT) })
            AppSort.NAME -> filtered.sortedBy { it.name.lowercase(Locale.ROOT) }
        }
        val protected=UninstallProtection.selected(this)
        val ordered=UninstallProtection.protectedLast(sorted,packageName,protected) { it.packageName }
        val heading=if(manage) "Installed applications" else "Application storage details"
        val left=card(heading).apply {
            addView(label((if(complete) "Installed " else "Visible (partial) ")+rows.size+" · "+rows.count { it.bytes!=null }+" measured · "+ordered.size+" filtered",14f,cardText))
            val controls=LinearLayout(this@DeviceStatusActivity).apply { orientation=LinearLayout.HORIZONTAL }
            controls.addView(panelAction("Sort: "+appSort.name.lowercase(Locale.ROOT),cardText) {
                appSort=AppSort.entries[(appSort.ordinal+1)%AppSort.entries.size]; restoreFocusTag="app-sort"; render()
            }.apply { tag="app-sort" },LinearLayout.LayoutParams(0,-2,1f))
            controls.addView(panelAction("Filter: "+appFilter.name.lowercase(Locale.ROOT),cardText) {
                appFilter=AppFilter.entries[(appFilter.ordinal+1)%AppFilter.entries.size]; restoreFocusTag="app-filter"; render()
            }.apply { tag="app-filter" },LinearLayout.LayoutParams(0,-2,1f))
            addView(controls)
            val volumes=listOf<String?>(null,"internal")+rows.mapNotNull { it.volumeId }.filter { it!="internal" }.distinct()
            addView(panelAction("Volume: "+when(appVolume) { null->"All"; "internal"->"Internal"; else->"USB / adopted" },cardText) {
                appVolume=volumes[(volumes.indexOf(appVolume)+1)%volumes.size]; restoreFocusTag="app-volume"; render()
            }.apply { tag="app-volume" })
            addView(panelAction("Uninstall protection ("+(protected.size+1)+")",cardText) {
                showUninstallProtection("app-uninstall-protection")
            }.apply { tag="app-uninstall-protection" })
            fun columnText(text:String,weight:Float,header:Boolean=false,muted:Boolean=false)=label(text,if(header) 12f else 14f,cardText).apply {
                gravity=Gravity.START
                maxLines=1
                ellipsize=TextUtils.TruncateAt.END
                layoutParams=LinearLayout.LayoutParams(0,-2,weight)
                isDuplicateParentStateEnabled=!header
                if(!header) setTextColor(stateColors(if(muted) protectedText() else cardText,roles.inverseOnSurface))
            }
            addView(LinearLayout(this@DeviceStatusActivity).apply {
                orientation=LinearLayout.HORIZONTAL
                addView(View(this@DeviceStatusActivity),LinearLayout.LayoutParams(dp(26),1))
                addView(columnText("App",2.5f,true)); addView(columnText("Size",1f,true)); addView(columnText("Last used",1.3f,true)); addView(columnText("Type",.85f,true))
            })
            val list=column()
            if(ordered.isEmpty()) list.addView(label("No applications in this category.",16f,cardText))
            for(app in ordered) {
                val guarded=UninstallProtection.isProtected(app.packageName,packageName,protected)
                val sizeText=app.bytes?.let(::bytes) ?: "—"
                val type=when(app.system) { true->"System";false->"User";null->"—" }
                val used=app.lastUsed?.let { DateFormat.getDateInstance(DateFormat.SHORT).format(Date(it)) } ?: "—"
                val row=ListEntry(this@DeviceStatusActivity).apply {
                    tag="app:"+app.packageName
                    isFocusable=true; isFocusableInTouchMode=true
                    minimumHeight=dp(32); setPadding(dp(5),dp(2),dp(5),dp(2))
                    orientation=LinearLayout.HORIZONTAL; gravity=Gravity.CENTER_VERTICAL
                    val image=ImageView(this@DeviceStatusActivity).apply {
                        setImageDrawable(runCatching { packageManager.getApplicationIcon(app.packageName) }.getOrNull() ?: packageManager.defaultActivityIcon)
                        scaleType=ImageView.ScaleType.FIT_CENTER
                        if(guarded) alpha=.65f
                    }
                    addView(image,LinearLayout.LayoutParams(dp(21),dp(21)).apply { marginEnd=dp(5) })
                    addView(columnText(app.name+(if(app.volumeId!=null && app.volumeId!="internal") " · USB" else ""),2.5f,muted=guarded)); addView(columnText(sizeText,1f,muted=guarded)); addView(columnText(used,1.3f,muted=guarded)); addView(columnText(if(guarded) "Protected" else type,.85f,muted=guarded))
                    contentDescription=app.name+" · "+sizeText+" · "+used+" · "+type+(if(guarded) " · Protected from uninstall" else "")
                    style(roles)
                    setOnClickListener { restoreFocusTag="app:"+app.packageName; showAppDetails(app) }
                }
                list.addView(row)
            }
            addView(ScrollView(this@DeviceStatusActivity).apply {
                isFillViewport=false
                isVerticalScrollBarEnabled=true
                addView(list)
            },LinearLayout.LayoutParams(-1,0,1f))
        }
        val measured=volumeRows.filter { it.bytes!=null }
        val entries=measured.map { DeviceBreakdown.Entry(it.name,it.bytes!!) }
        val right=if(DeviceBreakdown.calculate(entries)!=null) responsiveBreakdownCard("App storage","Measured package storage",entries,
            measured.size.toString()+" packages · Code + data")
            else card("App storage").apply { addView(label(if(busy) "Reading package sizes…" else "Package sizes unavailable",16f,cardText))
                if(!hasUsageAccess()) addView(panelAction("Grant usage access",cardText,::openUsageAccess)) }
        addViewportPane(left,right)
    }

    /** The complete chart and six-row legend fit together, without scrolling through dozens of apps. */
    /** Compact chart grows its legend only when the measured viewport has room. */
    private fun responsiveBreakdownCard(title:String,denominator:String,entries:List<DeviceBreakdown.Entry>,footnote:String):LinearLayout =
        card(title).apply {
            val heading=label(denominator+" · "+footnote,11f,cardText).apply { maxLines=2; setPadding(0,0,0,0) }
            addView(heading)
            val body=column().apply { gravity=Gravity.CENTER_HORIZONTAL }
            addView(body,LinearLayout.LayoutParams(-1,0,1f).apply { topMargin=dp(6) })
            val probe=label("Ag 100%",11f,cardText).apply { setPadding(0,0,0,0) }
            probe.measure(View.MeasureSpec.UNSPECIFIED,View.MeasureSpec.UNSPECIFIED)
            val rowHeight=maxOf(probe.measuredHeight,dp(12))+dp(2)
            val validCount=entries.count { it.bytes>0 }
            var previous:DeviceChartViewport.LegendLayout?=null
            fun update(height:Int) {
                if(height<=0 || validCount<=0) return
                val layout=DeviceChartViewport.legendLayout(height-dp(4),dp(132),dp(44),rowHeight,validCount)
                if(layout==previous) return
                previous=layout
                val breakdown=DeviceBreakdown.fit(entries,layout.rows) ?: return
                val shades=breakdown.entries.mapIndexed { index,entry -> DeviceChartColors.category(actualCard,index,entry.isOther) }
                body.removeAllViews()
                val donut=FrameLayout(this@DeviceStatusActivity).apply {
                    addView(Donut(this@DeviceStatusActivity,breakdown.entries.map { breakdown.fraction(it).toFloat() },shades),FrameLayout.LayoutParams(-1,-1))
                    addView(column().apply {
                        gravity=Gravity.CENTER
                        addView(label(bytes(breakdown.total),21f,adaptiveForeground(actualCard)).apply { gravity=Gravity.CENTER })
                        addView(label("Measured",12f,adaptiveForeground(actualCard)).apply { gravity=Gravity.CENTER })
                    },FrameLayout.LayoutParams(-1,-1,Gravity.CENTER))
                    contentDescription=denominator+" · "+bytes(breakdown.total)
                }
                body.addView(donut,LinearLayout.LayoutParams(layout.diameter,layout.diameter).apply { bottomMargin=dp(4) })
                for((index,entry) in breakdown.entries.withIndex()) {
                    val line=LinearLayout(this@DeviceStatusActivity).apply {
                        orientation=LinearLayout.HORIZONTAL; gravity=Gravity.CENTER_VERTICAL
                        addView(View(this@DeviceStatusActivity).apply { background=roundRect(shades[index],dp(3).toFloat()) },LinearLayout.LayoutParams(dp(12),dp(12)).apply { marginEnd=dp(6) })
                        addView(label((index+1).toString()+". "+entry.title,11f,cardText).apply {
                            setPadding(0,0,0,0); maxLines=1; ellipsize=TextUtils.TruncateAt.END; contentDescription=entry.title
                        },LinearLayout.LayoutParams(0,-2,1f))
                        addView(label(bytes(entry.bytes),11f,cardText).apply { gravity=Gravity.END; setPadding(0,0,0,0) },LinearLayout.LayoutParams(-2,-2).apply { marginStart=dp(8) })
                        addView(label(percent(breakdown.fraction(entry)),11f,cardText).apply { gravity=Gravity.END; setPadding(0,0,0,0) },LinearLayout.LayoutParams(dp(46),-2))
                    }
                    body.addView(line,LinearLayout.LayoutParams(-1,rowHeight))
                }
            }
            // Paint a complete initial chart from the retained data, even before the new panel is measured.
            val estimated=(scroll.height-dp(65)).coerceAtLeast(dp(220))
            update(estimated)
            body.addOnLayoutChangeListener { _,_,_,_,_,_,_,_,_ -> body.post { update(body.height) } }
            body.post { update(body.height) }
        }

    private fun breakdownCard(title:String,denominator:String,breakdown:DeviceBreakdown.Breakdown,footnote:String,otherClick:(()->Unit)?=null,compact:Boolean=false):LinearLayout =
        card(title).apply {
            addView(label(if(compact) denominator+" · "+footnote else denominator,if(compact) 11f else 14f,cardText).apply { if(compact) { maxLines=2; setPadding(0,0,0,0) } })
            val row=LinearLayout(this@DeviceStatusActivity).apply { orientation=if(compact) LinearLayout.VERTICAL else LinearLayout.HORIZONTAL; gravity=Gravity.CENTER }
            val size=dp(if(compact) 132 else (resources.displayMetrics.widthPixels/resources.displayMetrics.density/5).toInt().coerceIn(150,210))
            val shades=breakdown.entries.mapIndexed { index,entry -> DeviceChartColors.category(actualCard,index,entry.isOther) }
            val donut=FrameLayout(this@DeviceStatusActivity).apply {
                addView(Donut(this@DeviceStatusActivity,breakdown.entries.map { breakdown.fraction(it).toFloat() },shades),FrameLayout.LayoutParams(-1,-1))
                addView(column().apply {
                    gravity=Gravity.CENTER
                    addView(label(bytes(breakdown.total),21f,adaptiveForeground(actualCard)).apply { gravity=Gravity.CENTER })
                    addView(label("Measured",12f,adaptiveForeground(actualCard)).apply { gravity=Gravity.CENTER })
                },FrameLayout.LayoutParams(-1,-1,Gravity.CENTER))
                contentDescription=denominator+" · "+bytes(breakdown.total)
            }
            row.addView(donut,LinearLayout.LayoutParams(size,size).apply { if(!compact) marginEnd=gap*2 })
            val legend=column().apply {
                gravity=Gravity.CENTER_VERTICAL
                for((index,entry) in breakdown.entries.withIndex()) {
                    val line=(if(entry.isOther && otherClick!=null) ListEntry(this@DeviceStatusActivity).apply {
                        isFocusable=true; isFocusableInTouchMode=true; setOnClickListener { otherClick() }
                    } else LinearLayout(this@DeviceStatusActivity)).apply {
                        orientation=LinearLayout.HORIZONTAL; gravity=Gravity.CENTER_VERTICAL
                        addView(View(this@DeviceStatusActivity).apply { background=roundRect(shades[index],menu.corner(this@DeviceStatusActivity).coerceAtMost(dp(4).toFloat())) },
                            LinearLayout.LayoutParams(dp(12),dp(12)).apply { marginEnd=dp(6) })
                        addView(label((index+1).toString()+". "+entry.title,if(compact) 11f else 16f,cardText).apply {
                            if(compact) setPadding(0,0,0,0)
                            maxLines=1; ellipsize=TextUtils.TruncateAt.END; contentDescription=entry.title
                        },LinearLayout.LayoutParams(0,-2,1f))
                        addView(label(bytes(entry.bytes),if(compact) 11f else 16f,cardText).apply { gravity=Gravity.END; if(compact) setPadding(0,0,0,0) },
                            LinearLayout.LayoutParams(-2,-2).apply { marginStart=dp(8) })
                        addView(label(percent(breakdown.fraction(entry)),if(compact) 11f else 16f,cardText).apply { gravity=Gravity.END; if(compact) setPadding(0,0,0,0) },
                            LinearLayout.LayoutParams(dp(if(compact) 46 else 74),-2))
                    }
                    if(line is ListEntry) {
                        line.style(roles)
                        for(i in 0 until line.childCount) (line.getChildAt(i) as? TextView)?.let { text -> text.isDuplicateParentStateEnabled=true; text.setTextColor(stateColors(cardText,roles.inverseOnSurface)) }
                    }
                    addView(line,LinearLayout.LayoutParams(-1,-2).apply { topMargin=dp(if(compact) 0 else 3); bottomMargin=dp(if(compact) 0 else 3) })
                }
            }
            row.addView(legend,if(compact) LinearLayout.LayoutParams(-1,-2) else LinearLayout.LayoutParams(0,-2,1f))
            addView(row)
            if(!compact) addView(label(footnote+" · Legend clockwise from top",13f,cardText))
            else addOnLayoutChangeListener { _,_,top,_,bottom,_,_,_,_ ->
                val titleHeight=(getChildAt(0)?.height ?: 0)+(getChildAt(1)?.height ?: 0)
                val diameter=DeviceChartViewport.diameter(size,bottom-top-paddingTop-paddingBottom,titleHeight,legend.height,dp(44))
                if(donut.layoutParams.height!=diameter) { donut.layoutParams=LinearLayout.LayoutParams(diameter,diameter); donut.requestLayout() }
            }
        }

    private fun percent(value:Double):String=if(value>0 && value<.0005) "<0.1%" else String.format(Locale.ROOT,"%.1f%%",value*100)
    /** Size once after measurement, then only when the real viewport or row top changes. */
    private fun addViewportPane(left:LinearLayout,right:LinearLayout) {
        val pane=LinearLayout(this).apply {
            orientation=LinearLayout.HORIZONTAL
            addView(left,LinearLayout.LayoutParams(0,-1,1.6f))
            addView(right,LinearLayout.LayoutParams(0,-1,1f).apply { marginStart=gap })
        }
        activeViewportPane=pane
        val viewport=scroll.height-scroll.paddingTop-scroll.paddingBottom
        val initial=if(viewport>0) DeviceChartViewport.paneHeight(viewport,dashboard.paddingTop+gap,dashboard.paddingBottom) else 1
        dashboard.addView(pane,LinearLayout.LayoutParams(-1,initial).apply { topMargin=gap })
        pane.addOnLayoutChangeListener { _,_,_,_,_,_,_,_,_ -> pane.post { resizeViewportPane() } }
        pane.post { resizeViewportPane() }
    }

    private fun resizeViewportPane() {
        val pane=activeViewportPane ?: return
        if(pane.parent!==dashboard || scroll.height<=0 || !pane.isLaidOut) return
        val viewport=scroll.height-scroll.paddingTop-scroll.paddingBottom
        val height=DeviceChartViewport.paneHeight(viewport,pane.top,dashboard.paddingBottom)
        val params=pane.layoutParams
        if(params.height!=height) {
            params.height=height
            pane.layoutParams=params
        }
    }

    private fun full(card:LinearLayout) { dashboard.addView(card,LinearLayout.LayoutParams(-1,-2).apply { topMargin=gap }) }

    /** Resolve only real, visible, ordinary app packages. The active keyboard is also
     * offered when PSS is unavailable, explicitly without a measured size. */
    private fun readProcessReport(details:AdvancedDiagnostics.Result=readAdvanced(includeCpu=true)):ProcessReport {
        val keyboard=runCatching { Settings.Secure.getString(contentResolver,Settings.Secure.DEFAULT_INPUT_METHOD)
            ?.let(ComponentName::unflattenFromString)?.packageName }.getOrNull()
        val configuredVpn=runCatching { graph.vpnShortcut.read()?.packageName }.getOrNull()
        val vpn=DeviceVpnStatus.protectedConfiguredVpn(configuredVpn,details.vpn)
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
            val state=ProcessManagement.playbackState(name in details.cachedPackages,true,name,packageName,keyboard,vpn,isDefaultHome(name))
            ManagedApp(name,label,rows[name],name==keyboard,state.eligible)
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
            val state=ProcessManagement.playbackState(key in details.cachedPackages,app!=null && key!=packageName,key,packageName,keyboard,vpn,isDefaultHome(key))
            ProcessGroup(key,app?.label ?: key,rows[key] ?: app?.pss ?: samples.takeIf { it.isNotEmpty() }?.sumOf { it.bytes },samples,app,state)
        }.sortedWith(compareByDescending<ProcessGroup> { it.pss ?: -1L }.thenBy { it.label })
        return ProcessReport(apps,details.processes!=null,groups,details)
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
            add(if(uninstallProtected(name)) "Uninstall… · Protected" else "Uninstall…") {
                confirmUninstall(name,title)
            }
            if(moveAllowed(name)) add("Move storage…") { showMoveTargets(name,title) }
            else if(name!=packageName) add("Move storage · Android app info") { openAnyAppInfo(name,"Android may offer Change storage if this app is eligible.") }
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

    /** A protected app requires an explicit additional confirmation before the normal flow. */
    private fun confirmUninstall(name:String,title:String) {
        if(!knownOrdinary(name)) return
        fun normalConfirmation(protectionConfirmed:Boolean) {
            if(!knownOrdinary(name)) return
            LuncherAlertDialogBuilder(this).setTitle("Uninstall "+title+"?")
                .setMessage("The application and its data may be removed. Android will ask for confirmation.")
                .setNegativeButton(android.R.string.cancel,null)
                .setPositiveButton("Continue") { _,_ ->
                    if(knownOrdinary(name) && (!uninstallProtected(name) || protectionConfirmed)) {
                        runCatching { startActivity(Intent(Intent.ACTION_DELETE,Uri.fromParts("package",name,null))) }
                            .onFailure { openAnyAppInfo(name,"Choose Uninstall in Android") }
                    }
                }.show().getButton(android.app.AlertDialog.BUTTON_NEGATIVE).requestFocus()
        }
        if(uninstallProtected(name)) {
            LuncherAlertDialogBuilder(this).setTitle("Protected application")
                .setMessage(title+" is protected against accidental uninstall. Are you sure you want to continue?")
                .setNegativeButton(android.R.string.cancel,null)
                .setPositiveButton("Continue to uninstall") { _,_ -> normalConfirmation(true) }
                .show().getButton(android.app.AlertDialog.BUTTON_NEGATIVE).requestFocus()
        } else normalConfirmation(false)
    }

    private fun moveAllowed(name:String):Boolean {
        if(!knownOrdinary(name) || shizuku?.status()!=DeviceShizukuClient.Status.AUTHORIZED || isDefaultHome(name)) return false
        val keyboard=runCatching { Settings.Secure.getString(contentResolver,Settings.Secure.DEFAULT_INPUT_METHOD)?.let(ComponentName::unflattenFromString)?.packageName }.getOrNull()
        val vpn=runCatching { graph.vpnShortcut.read()?.packageName }.getOrNull()
        if(!ProcessManagement.playbackState(true,true,name,packageName,keyboard,vpn).eligible) return false
        return runCatching { packageManager.queryIntentServices(Intent("android.net.VpnService").setPackage(name),0).isEmpty() }.getOrDefault(false)
    }

    private fun showMoveTargets(name:String,title:String) {
        if(!moveAllowed(name) || busy) return
        val current=managerRows.firstOrNull { it.packageName==name }?.volumeId
            ?: runCatching { DeviceInventory.volumeForApk(packageManager.getApplicationInfo(name,0).sourceDir) }.getOrNull()
        if(current==null) { openAnyAppInfo(name,"Current app storage unavailable"); return }
        val targets=snapshot?.disks.orEmpty().filter { (it.id=="internal" || it.adopted) && it.id!=current }
        if(targets.isEmpty()) { openAnyAppInfo(name,"No alternative adopted storage reported"); return }
        val labels=targets.map { (if(it.id=="internal") "Internal storage" else "USB / adopted")+" · "+(it.free?.let(::bytes) ?: "space unavailable")+" free" }
        LuncherAlertDialogBuilder(this).setTitle("Move "+title+" · current "+(if(current=="internal") "Internal" else "USB / adopted"))
            .setItems(labels.toTypedArray()) { _,index ->
                val target=targets[index]
                LuncherAlertDialogBuilder(this).setTitle("Move "+title+"?")
                    .setMessage("Destination: "+labels[index]+". Android decides if this app can be moved. Keep Device Status open until the move finishes; do not disconnect USB.")
                    .setNegativeButton(android.R.string.cancel,null).setPositiveButton("Move") { _,_ -> moveApp(name,target.id,title) }.show()
            }.setNegativeButton(android.R.string.cancel,null).show()
    }

    private fun moveApp(name:String,target:String,title:String) {
        val service=pool ?: return
        val client=shizuku ?: return
        if(busy || pendingMove!=null || !moveAllowed(name)) {
            if(pendingMove!=null) Toast.makeText(this,"Previous move is not confirmed. Check Android app storage before trying again.",Toast.LENGTH_LONG).show()
            return
        }
        pendingMove=name to target
        task?.cancel(true); client.cancel()
        val request=++generation
        busy=true; render()
        moveDialog=LuncherAlertDialogBuilder(this).setTitle("Moving "+title).setMessage("Android is moving this app. Keep the device and USB connected. Please wait.").setCancelable(false).show()
        task=service.submit(Runnable {
            val moved=client.movePackage(name,target)
            if(Thread.currentThread().isInterrupted) return@Runnable
            runOnUiThread {
                moveDialog?.dismiss(); moveDialog=null
                if(generation!=request || pool==null) return@runOnUiThread
                busy=false
                val status=moved?.getString("status")
                if(status in listOf("moved","failed","protected","rejected")) pendingMove=null
                val message=when(status) {
                    "moved" -> "Move completed; new APK location verified."
                    "failed" -> "Android rejected or failed the move."
                    "protected","rejected" -> "Move unavailable for this app or target."
                    else -> "Move not confirmed. Android may still be moving it; verify storage before trying again."
                }
                Toast.makeText(this,message,Toast.LENGTH_LONG).show()
                readPage()
            }
        })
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
        busy=true
        render()
        task=service.submit(Runnable {
            val stopped=client.forceStop(app.packageName)
            val after=if(stopped==true && !Thread.currentThread().isInterrupted) diagnosticOrNull("process refresh after stop") { readProcessReport() } else null
            if(Thread.currentThread().isInterrupted) return@Runnable
            runOnUiThread {
                if(generation!=request || pool==null) return@runOnUiThread
                busy=false
                if(after!=null) { panelCache.remove(Page.ADVANCED); processReport=after; advancedResult=after.details }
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
        val left=card("Running processes").apply {
            val controls=LinearLayout(this@DeviceStatusActivity).apply { orientation=LinearLayout.HORIZONTAL }
            controls.addView(panelAction("Sort: "+processSort.name,cardText) { processSort=ProcessSort.entries[(processSort.ordinal+1)%ProcessSort.entries.size]; restoreFocusTag="process-sort"; render() }.apply { tag="process-sort" },LinearLayout.LayoutParams(0,-2,1f))
            controls.addView(panelAction(if(playbackReview) "View: Cached processes" else "View: All processes",cardText) { playbackReview=!playbackReview; playbackSelected.clear(); restoreFocusTag="playback-toggle"; if(playbackReview) refreshProcesses() else render() }.apply { tag="playback-toggle" },LinearLayout.LayoutParams(0,-2,1.4f))
            addView(controls)
            val exitHistory=panelAction("Exit history",cardText) { ExitHistoryEditor.show(this@DeviceStatusActivity) }.apply { tag="exit-history" }
            val autoStop=panelAction("Auto-stop apps",cardText) { AutoStopAppsEditor.show(this@DeviceStatusActivity) }.apply { tag="auto-stop-apps" }
            addView(LinearLayout(this@DeviceStatusActivity).apply {
                orientation=LinearLayout.HORIZONTAL
                addView(exitHistory,LinearLayout.LayoutParams(0,-2,1f))
                addView(autoStop,LinearLayout.LayoutParams(0,-2,1f))
            })
            val protected=UninstallProtection.selected(this@DeviceStatusActivity)
            val protection=panelAction("Uninstall protection ("+(protected.size+1)+")",cardText) {
                showUninstallProtection("process-uninstall-protection")
            }.apply { tag="process-uninstall-protection" }
            addView(protection)
            val eligibleNow=report?.apps.orEmpty().filter { it.cachedCandidate }
            val pss=eligibleNow.mapNotNull { it.pss }.sum()
            val availability=freeRamAvailability()
            val freeRam=panelAction("Free RAM ("+eligibleNow.size+" apps)"+(if(pss>0) " · "+bytes(pss)+" PSS" else "")+
                (availability.reason?.let { " · "+it } ?: ""),cardText) {
                // A focusable unavailable row can explain its state without ever stopping an app.
                val current=ProcessPanelFocus.request(busy,shizuku?.status()==DeviceShizukuClient.Status.AUTHORIZED,
                    processReport?.apps.orEmpty().count { it.cachedCandidate }) { confirmPlaybackStop(all=true) }
                current.reason?.let { Toast.makeText(this@DeviceStatusActivity,it,Toast.LENGTH_SHORT).show() }
            }.apply { tag="free-ram" }
            addView(freeRam)
            var selectAll:View?=null
            var stopSelected:View?=null
            if(playbackReview) addView(LinearLayout(this@DeviceStatusActivity).apply {
                orientation=LinearLayout.HORIZONTAL
                val eligible=report?.apps.orEmpty().filter { it.cachedCandidate }.map { it.packageName }.toSet()
                selectAll=panelAction(if(eligible.isNotEmpty() && playbackSelected.containsAll(eligible)) "Clear selection" else "Select all eligible",cardText) {
                    if(!busy) {
                        if(playbackSelected.containsAll(eligible)) playbackSelected.clear() else playbackSelected.addAll(eligible)
                        restoreFocusTag="playback-select-all"; render()
                    }
                }.apply { tag="playback-select-all"; isEnabled=eligible.isNotEmpty() && !busy }
                stopSelected=panelAction("Stop selected ("+playbackSelected.size+")",cardText) { confirmPlaybackStop() }
                    .apply { tag="playback-stop"; isEnabled=playbackSelected.isNotEmpty() && !busy }
                addView(checkNotNull(selectAll),LinearLayout.LayoutParams(0,-2,1f))
                addView(checkNotNull(stopSelected),LinearLayout.LayoutParams(0,-2,1f))
            })
            val filtered=report?.groups.orEmpty().filter { !playbackReview || it.cacheState.visible }
            fun cpuValue(group:ProcessGroup)=group.samples.takeIf { it.isNotEmpty() && it.all { s -> s.cpu!=null } }?.sumOf { it.cpu!!.toDouble() }
            val sorted=when(processSort) {
                ProcessSort.RAM -> filtered.sortedByDescending { it.pss ?: -1L }
                ProcessSort.CPU -> filtered.sortedByDescending { cpuValue(it) ?: -1.0 }
                ProcessSort.NAME -> filtered.sortedBy { it.label.lowercase(Locale.ROOT) }
            }
            fun guarded(group:ProcessGroup)=UninstallProtection.isProtected(group.app?.packageName ?: group.key.substringBefore(':'),packageName,protected)
            val shown=if(playbackReview) ProcessManagement.actionableFirst(sorted) { it.cacheState.eligible }
                else UninstallProtection.protectedLast(sorted,packageName,protected) { it.app?.packageName ?: it.key.substringBefore(':') }
            fun columnText(text:String,weight:Float,header:Boolean=false,muted:Boolean=false)=label(text,if(header) 12f else 14f,cardText).apply {
                gravity=Gravity.START
                maxLines=1
                ellipsize=TextUtils.TruncateAt.END
                layoutParams=LinearLayout.LayoutParams(0,-2,weight)
                isDuplicateParentStateEnabled=!header
                if(!header) setTextColor(stateColors(if(muted) protectedText() else cardText,roles.inverseOnSurface))
            }
            addView(LinearLayout(this@DeviceStatusActivity).apply {
                orientation=LinearLayout.HORIZONTAL
                setPadding(dp(5),0,dp(5),0)
                if(playbackReview) addView(View(this@DeviceStatusActivity),LinearLayout.LayoutParams(dp(28),1))
                addView(columnText("Process / app",2.6f,true)); addView(columnText("RAM",1f,true))
                addView(columnText("CPU",.9f,true)); addView(columnText("PIDs",.65f,true))
            })
            val list=column()
            if(shown.isEmpty()) list.addView(label(if(busy) "Reading processes…" else "No eligible processes reported.",16f,cardText))
            for(group in shown) {
                val amount=group.pss?.let(::bytes) ?: "—"
                val cpu=cpuValue(group)?.let { String.format(Locale.ROOT,"%.1f%%",it) } ?: "—"
                val count=group.samples.size.takeIf { it>0 }?.toString() ?: "—"
                val checked=group.app?.packageName?.let { it in playbackSelected }==true
                val protectedRow=!playbackReview && guarded(group)
                val row=ListEntry(this@DeviceStatusActivity).apply {
                    tag="process:"+group.key
                    isFocusable=true; isFocusableInTouchMode=true
                    minimumHeight=dp(34); setPadding(dp(5),dp(3),dp(5),dp(3))
                    orientation=LinearLayout.HORIZONTAL; gravity=Gravity.CENTER_VERTICAL
                    if(playbackReview) addView(label(if(!group.cacheState.eligible) "–" else if(checked) "✓" else "□",14f,cardText).apply {
                        gravity=Gravity.CENTER; isDuplicateParentStateEnabled=true
                        setTextColor(stateColors(cardText,roles.inverseOnSurface))
                    },LinearLayout.LayoutParams(dp(28),-2))
                    addView(columnText(if(playbackReview && group.cacheState.reason!=null) group.label+" · "+group.cacheState.reason else group.label+(if(protectedRow) " · Protected" else ""),2.6f,muted=protectedRow)); addView(columnText(amount,1f,muted=protectedRow))
                    addView(columnText(cpu,.9f,muted=protectedRow)); addView(columnText(count,.65f,muted=protectedRow))
                    contentDescription=group.label+" · RAM "+amount+" · CPU "+cpu+" · PIDs "+count+(if(playbackReview) " · "+(group.cacheState.reason ?: "Cached, selectable") else if(protectedRow) " · Protected from uninstall" else "")
                    style(roles)
                    setOnClickListener {
                        restoreFocusTag="process:"+group.key
                        if(playbackReview) {
                            val app=group.app
                            if(!group.cacheState.eligible) { openProcessGroup(group) }
                            else if(app?.cachedCandidate==true && !busy) {
                                if(!playbackSelected.add(app.packageName)) playbackSelected.remove(app.packageName)
                                render()
                            }
                        } else openProcessGroup(group)
                    }
                }
                list.addView(row)
            }
            ProcessPanelFocus.link(exitHistory,autoStop,protection,freeRam,selectAll,stopSelected,
                list.getChildAt(0)?.takeIf { it.isFocusable })
            addView(ScrollView(this@DeviceStatusActivity).apply { addView(list); isFillViewport=false },LinearLayout.LayoutParams(-1,0,1f))
        }
        val result=report?.details
        val groups=report?.groups.orEmpty().filter { it.pss!=null }
        val entries=groups.map { DeviceBreakdown.Entry(it.label,it.pss!!) }
        val summary=result?.accounting?.let { "Free "+(it.free?.let(::bytes) ?: "—")+" · Used "+(it.used?.let(::bytes) ?: "—")+" · Kernel "+(it.kernelUsed?.let(::bytes) ?: "—") } ?: "Measured process PSS"
        val right=if(DeviceBreakdown.calculate(entries)!=null) responsiveBreakdownCard("Memory","Share of measured process PSS",entries,summary)
            else card("Memory").apply { addView(label(if(busy) "Reading memory…" else "Measured PSS unavailable",16f,cardText)) }
        addViewportPane(left,right)
    }

    private fun freeRamAvailability()=ProcessPanelFocus.availability(
        busy,shizuku?.status()==DeviceShizukuClient.Status.AUTHORIZED,
        processReport?.apps.orEmpty().count { it.cachedCandidate }
    )

    private fun confirmPlaybackStop(all:Boolean=false) {
        if(busy || shizuku?.status()!=DeviceShizukuClient.Status.AUTHORIZED) return
        val report=processReport ?: return
        val selected=report.apps.filter { it.cachedCandidate && (all || it.packageName in playbackSelected) }
        if(selected.isEmpty()) return
        val approved=selected.associate { app -> app.packageName to (report.groups.firstOrNull { it.key==app.packageName }
            ?.samples.orEmpty().map { it.pid }.toSet()) }
        val labels=selected.associate { it.packageName to it.label }
        LuncherAlertDialogBuilder(this).setTitle(if(all) "Free RAM · stop "+selected.size+" cached apps?" else "Stop "+selected.size+" selected apps?")
            .setMessage(selected.joinToString("\n") { it.label }+"\nOnly apps still cached on a fresh check will be stopped. Android may restart them.")
            .setNegativeButton(android.R.string.cancel,null)
            .setPositiveButton(if(all) "Free RAM" else "Stop selected") { _,_ -> stopPlayback(approved,labels) }.show()
    }

    private fun availableRam():Long?=diagnosticOrNull("available RAM") {
        val manager=checkNotNull(getSystemService(ActivityManager::class.java))
        ActivityManager.MemoryInfo().also(manager::getMemoryInfo).availMem.takeIf { it>=0 }
    }

    /** Re-read the app-specific guards at each dispatch. The shell service must also
     * independently confirm the exact cached PIDs immediately before stopping. */
    private fun cachedBatchEligible(name:String):Boolean=runCatching {
        val keyboard=Settings.Secure.getString(contentResolver,Settings.Secure.DEFAULT_INPUT_METHOD)
            ?.let(ComponentName::unflattenFromString)?.packageName
        // The configured VPN is checked from fresh connectivity in the same shell
        // session immediately before stop. Never nest a separate Shizuku call here.
        ProcessManagement.playbackState(true,ordinaryApp(name)!=null,name,packageName,keyboard,null,isDefaultHome(name)).eligible
    }.getOrDefault(false)

    private fun stopPlayback(approved:Map<String,Set<Int>>,labels:Map<String,String>) {
        val service=pool ?: return
        val client=shizuku ?: return
        if(busy || client.status()!=DeviceShizukuClient.Status.AUTHORIZED) return
        task?.cancel(true)
        client.cancel()
        val request=++generation
        busy=true
        render()
        task=service.submit(Runnable {
            val beforeRam=availableRam()
            val batch=client.stopCachedBatch(approved,::cachedBatchEligible) { name ->
                runCatching { graph.vpnShortcut.read()?.packageName==name }.getOrDefault(true)
            }
            val after=batch.after?.takeIf { it.processes!=null }?.let { details ->
                diagnosticOrNull("prepare playback refresh") { readProcessReport(details) }
            }
            val afterRam=availableRam()
            if(Thread.currentThread().isInterrupted) return@Runnable
            runOnUiThread {
                if(generation!=request || pool==null) return@runOnUiThread
                busy=false
                playbackSelected.clear()
                panelCache.remove(Page.ADVANCED)
                if(after!=null) { processReport=after; advancedResult=after.details }
                render()
                val ram=if(beforeRam!=null && afterRam!=null) " Available RAM: "+bytes(beforeRam)+" → "+bytes(afterRam)+"." else ""
                val stopped=batch.outcomes.count { it.value==CachedStopBatch.Outcome.STOPPED }
                val summary="Stopped "+stopped+" of "+approved.size+" approved."+ram+
                    (if(after==null) " Refresh to update the list." else "")
                val issues=batch.outcomes.filterValues { it!=CachedStopBatch.Outcome.STOPPED }
                if(issues.isEmpty()) Toast.makeText(this,summary,Toast.LENGTH_LONG).show()
                else LuncherAlertDialogBuilder(this).setTitle("Free RAM result")
                    .setMessage(summary+"\n\n"+issues.entries.joinToString("\n") { (name,outcome) ->
                        (labels[name] ?: name)+": "+outcome.description
                    }).setPositiveButton(android.R.string.ok,null).show()
            }
        })
    }

    private fun openProcessGroup(group:ProcessGroup) {
        val choices=mutableListOf<Pair<String,()->Unit>>()
        fun add(title:String,action:()->Unit) { choices+=title to action }
        group.app?.let { app ->
            if(group.cacheState.reason!=null && app.packageName!=packageName) add("Android app info · "+group.cacheState.reason) {
                LuncherAlertDialogBuilder(this).setTitle(app.label).setMessage("Protected from batch stop. Android app info allows manual management. Stopping infrastructure may interrupt diagnostics or other connections.")
                    .setNegativeButton(android.R.string.cancel,null).setPositiveButton("App info") { _,_ -> openAnyAppInfo(app.packageName) }.show()
            } else add("Manage "+app.label) { showAppActions(app.packageName,app.label,app.pss) }
        }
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

    /** Panel controls are left-aligned but centered vertically inside the entire focusable row. */
    internal fun panelAction(text:String,restColor:Int,click:()->Unit):ListEntry =
        action(text,restColor,click).apply {
            gravity=Gravity.START or Gravity.CENTER_VERTICAL
            (getChildAt(0) as TextView).apply {
                gravity=Gravity.START or Gravity.CENTER_VERTICAL
                layoutParams=LinearLayout.LayoutParams(-1,-2)
            }
        }

    private fun action(text:String,restColor:Int=rootText,click:()->Unit):ListEntry = ListEntry(this).apply {
        isFocusable=true
        isFocusableInTouchMode=true
        orientation=LinearLayout.VERTICAL
        minimumHeight=dp(36)
        setPadding(dp(10),dp(5),dp(10),dp(5))
        val name=label(text,14f,restColor)
        name.gravity=Gravity.CENTER
        name.isDuplicateParentStateEnabled=true
        name.setTextColor(stateColors(restColor,roles.inverseOnSurface))
        addView(name)
        style(roles)
        setOnClickListener { click() }
    }

    private fun column()=LinearLayout(this).apply { orientation=LinearLayout.VERTICAL }
    private fun emphasizeDashboardTitles(view:View) {
        if(view is TextView && view.textSize>=android.util.TypedValue.applyDimension(android.util.TypedValue.COMPLEX_UNIT_SP,18f,resources.displayMetrics)) {
            view.setTypeface(view.typeface,android.graphics.Typeface.BOLD)
        }
        if(view is android.view.ViewGroup) for(index in 0 until view.childCount) emphasizeDashboardTitles(view.getChildAt(index))
    }
    private fun card(title:String):LinearLayout = column().apply {
        setPadding(dp(14),dp(9),dp(14),dp(9))
        background=roundRect(actualCard,menu.corner(this@DeviceStatusActivity))
        elevation=dp(2).toFloat()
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
    /** Tiny semantic vector symbols, drawn with native paths rather than font emoji. */
    private class OverviewIcon(context:Context,private val kind:Kind,private val tint:Int):View(context) {
        enum class Kind { DISK,RAM,USB,CPU,GPU,REMOTE,FAN,LINK,SEARCH,VPN,BELL,REAL_DEBRID }
        private val paint=Paint(Paint.ANTI_ALIAS_FLAG).apply { style=Paint.Style.STROKE; strokeWidth=1.6f; strokeCap=Paint.Cap.ROUND; strokeJoin=Paint.Join.ROUND }
        private val rect=RectF()
        override fun onDraw(canvas:Canvas) {
            super.onDraw(canvas)
            val scale=minOf(width,height)/24f
            if(scale<=0) return
            canvas.save()
            canvas.translate((width-24*scale)/2f,(height-24*scale)/2f)
            canvas.scale(scale,scale)
            paint.color=tint
            fun line(x1:Float,y1:Float,x2:Float,y2:Float)=canvas.drawLine(x1,y1,x2,y2,paint)
            fun box(l:Float,t:Float,r:Float,b:Float,corner:Float=2f) { rect.set(l,t,r,b); canvas.drawRoundRect(rect,corner,corner,paint) }
            fun circle(x:Float,y:Float,r:Float)=canvas.drawCircle(x,y,r,paint)
            when(kind) {
                Kind.DISK -> { box(3f,5f,21f,19f); line(4f,14f,20f,14f); circle(7f,16.5f,1f); line(12f,16.5f,17f,16.5f) }
                Kind.RAM -> { box(2f,6f,22f,16f,1f); for(x in listOf(5f,10f,15f)) box(x,8f,x+3f,13f,0f); for(x in 4..20 step 3) line(x.toFloat(),16f,x.toFloat(),19f) }
                Kind.USB -> { line(12f,21f,12f,4f); line(12f,12f,6f,12f); line(6f,12f,6f,7f); circle(6f,6f,1.5f); line(12f,15f,18f,15f); line(18f,15f,18f,10f); box(16.5f,7f,19.5f,10f,0f); line(9f,7f,12f,4f); line(12f,4f,15f,7f) }
                Kind.CPU -> { box(6f,6f,18f,18f); box(9f,9f,15f,15f,0f); for(x in 8..16 step 4) { line(x.toFloat(),3f,x.toFloat(),6f); line(x.toFloat(),18f,x.toFloat(),21f); line(3f,x.toFloat(),6f,x.toFloat()); line(18f,x.toFloat(),21f,x.toFloat()) } }
                Kind.GPU -> { box(3f,6f,21f,18f,1f); circle(10f,12f,4f); circle(10f,12f,1f); line(17f,9f,17f,15f); line(2f,4f,2f,20f); line(8f,18f,8f,21f); line(15f,18f,15f,21f) }
                Kind.REMOTE -> { box(7f,2f,17f,22f,3f); circle(12f,8f,2.6f); circle(12f,8f,.8f); line(10f,14f,14f,14f); line(10f,17f,14f,17f) }
                Kind.VPN -> {
                    val path=android.graphics.Path().apply { moveTo(12f,3f); lineTo(20f,6.5f); lineTo(20f,12f); cubicTo(20f,16.5f,16f,20f,12f,22f); cubicTo(8f,20f,4f,16.5f,4f,12f); lineTo(4f,6.5f); close() }
                    canvas.drawPath(path,paint)
                    line(8.5f,12f,11f,14.5f); line(11f,14.5f,16f,9.5f)
                }
                Kind.BELL -> {
                    val path=android.graphics.Path().apply { moveTo(5f,17f); lineTo(7f,14f); lineTo(7f,10f); cubicTo(7f,6f,9f,4f,12f,4f); cubicTo(15f,4f,17f,6f,17f,10f); lineTo(17f,14f); lineTo(19f,17f); close() }
                    canvas.drawPath(path,paint); line(10f,20f,14f,20f); line(12f,2.5f,12f,4f)
                }
                Kind.REAL_DEBRID -> Unit // rendered as the attributed two-color vector in configIcon
                Kind.SEARCH -> { circle(10f,10f,6f); line(14.5f,14.5f,21f,21f) }
                Kind.LINK -> {
                    canvas.save(); canvas.rotate(-45f,12f,12f)
                    box(3f,8f,11f,16f,3f); box(13f,8f,21f,16f,3f); line(8f,12f,16f,12f)
                    canvas.restore()
                }
                Kind.FAN -> { circle(12f,12f,9f); circle(12f,12f,2f); repeat(3) { index -> canvas.save(); canvas.rotate(index*120f,12f,12f); rect.set(11f,4f,15f,10f); canvas.drawOval(rect,paint); canvas.restore() } }
            }
            canvas.restore()
        }
    }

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
