package com.luncher.launcher.settings

import android.app.Activity
import android.app.ActivityManager
import android.app.AppOpsManager
import android.app.usage.StorageStatsManager
import android.content.Context
import android.content.Intent
import android.graphics.Canvas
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
import android.view.InputDevice
import android.view.View
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.luncher.domain.appearance.ColorRoles
import com.luncher.launcher.ui.AdaptiveTheme
import com.luncher.launcher.ui.ListEntry
import com.luncher.launcher.ui.PopupAppearance
import com.luncher.launcher.ui.roundRect
import com.luncher.launcher.ui.stateColors
import org.json.JSONArray
import org.json.JSONObject
import java.text.DateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.ExecutorService

/** On-demand local diagnostics. No alarm, service, polling, network call or background history collection. */
class DeviceStatusActivity : Activity() {
    private data class Disk(val id:String,val name:String,val total:Long?,val free:Long?)
    private data class Snapshot(val at:Long,val ramTotal:Long,val ramAvailable:Long,val ownPss:Long,val disks:List<Disk>,
                                val thermal:String,val remote:String,val uptime:Long)
    private data class AppSpace(val name:String,val bytes:Long,val cache:Long,val volume:String)
    private lateinit var dashboard:LinearLayout
    private lateinit var appsSection:LinearLayout
    private lateinit var refresh:ListEntry
    private lateinit var access:ListEntry
    private var pool:ExecutorService?=null
    private var generation=0
    private val roles:ColorRoles get()=AdaptiveTheme.roles(graph.appearanceSettings.read().theme)
    private val history get()=getSharedPreferences("device_status_history",Context.MODE_PRIVATE)

    override fun onCreate(state:Bundle?) {
        super.onCreate(state)
        AdaptiveTheme.initialize(this)
        val root=LinearLayout(this).apply {
            orientation=LinearLayout.VERTICAL
            setPadding(dp(32),dp(16),dp(32),dp(16))
            setBackgroundColor(roles.screen)
        }
        root.addView(label("Device Status",28f,roles.onSurface))
        val controls=LinearLayout(this).apply { orientation=LinearLayout.HORIZONTAL }
        refresh=action("Refresh snapshot") { read() }
        access=action("App storage access") {
            if (Build.VERSION.SDK_INT>=26) runCatching { startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS)) }
                .onFailure { Toast.makeText(this,"Usage access settings are not available on this device",Toast.LENGTH_LONG).show() }
            else Toast.makeText(this,"Requires Android 8 or newer",Toast.LENGTH_SHORT).show()
        }
        controls.addView(refresh,LinearLayout.LayoutParams(0,-2,1f))
        controls.addView(access,LinearLayout.LayoutParams(0,-2,1f).apply { marginStart=dp(12) })
        root.addView(controls)
        dashboard=LinearLayout(this).apply { orientation=LinearLayout.VERTICAL; setPadding(0,dp(12),0,dp(12)) }
        val scroll=ScrollView(this).apply { isFillViewport=true; isFocusable=true; addView(dashboard); isVerticalScrollBarEnabled=true }
        root.addView(scroll,LinearLayout.LayoutParams(-1,0,1f))
        setContentView(root)
        refresh.requestFocus()
    }

    override fun onStart() {
        super.onStart()
        pool=Executors.newSingleThreadExecutor()
        read()
    }

    override fun onStop() {
        generation++
        pool?.shutdownNow()
        pool=null
        super.onStop()
    }

    private fun read() {
        val service=pool ?: return
        val request=++generation
        refresh.isEnabled=false
        dashboard.removeAllViews()
        dashboard.addView(label("Reading device status…",20f,roles.onSurfaceVariant))
        service.execute {
            val snap=runCatching { collect() }.getOrNull()
            val samples=if (snap!=null) runCatching { record(snap) }.getOrDefault(emptyList()) else emptyList()
            runOnUiThread {
                if (generation!=request || pool==null) return@runOnUiThread
                if(snap==null) {
                    dashboard.removeAllViews()
                    dashboard.addView(label("Device status could not be read",20f,roles.onSurfaceVariant))
                    refresh.isEnabled=true
                } else {
                    draw(snap,samples)
                }
            }
            if (snap==null || Thread.currentThread().isInterrupted) return@execute
            val allowed=hasUsageAccess()
            val apps=if(allowed) runCatching { scanApps() }.getOrDefault(emptyList()) else emptyList()
            runOnUiThread {
                if(generation!=request || pool==null) return@runOnUiThread
                drawApps(apps,allowed)
                refresh.isEnabled=true
            }
        }
    }

    private fun collect():Snapshot {
        val manager=checkNotNull(getSystemService(ActivityManager::class.java))
        val memory=ActivityManager.MemoryInfo()
        manager.getMemoryInfo(memory)
        val pss=Debug.MemoryInfo().also { Debug.getMemoryInfo(it) }.totalPss.toLong()*1024
        val disks=mutableListOf<Disk>()
        fun disk(id:String,name:String,path:String?):Disk {
            val stats=path?.let { runCatching { StatFs(it) }.getOrNull() }
            return Disk(id,name,stats?.totalBytes,stats?.availableBytes)
        }
        disks+=disk("internal","Internal storage",filesDir.path)
        val storage=checkNotNull(getSystemService(StorageManager::class.java))
        if (Build.VERSION.SDK_INT>=30) {
            storage.storageVolumes.filter { it.isRemovable || !it.isPrimary && !it.isEmulated }.forEach { vol ->
                val name=vol.getDescription(this)
                disks+=disk(vol.uuid ?: "external:"+name,"USB / external · "+name,vol.directory?.path)
            }
        } else if(Build.VERSION.SDK_INT>=24) {
            val paths=getExternalFilesDirs(null).filterNotNull()
            for (file in paths) {
                val volume=storage.getStorageVolume(file) ?: continue
                if (!volume.isRemovable) continue
                val name=volume.getDescription(this)
                disks+=disk(volume.uuid ?: "external:"+name,"USB / external · "+name,file.path)
            }
        }
        val thermalStatus=if(Build.VERSION.SDK_INT>=29) runCatching {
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
        }.getOrDefault("Unavailable") else "Unavailable"
        val cpuTemperature=if(Build.VERSION.SDK_INT>=24) runCatching {
            getSystemService(android.os.HardwarePropertiesManager::class.java)?.getDeviceTemperatures(
                android.os.HardwarePropertiesManager.DEVICE_TEMPERATURE_CPU,
                android.os.HardwarePropertiesManager.TEMPERATURE_CURRENT
            )?.filter { it.isFinite() && it > 0 && it < 150 }?.maxOrNull()
        }.getOrNull() else null
        val thermal=thermalStatus + if(cpuTemperature==null) " · °C unavailable" else " · CPU "+String.format(Locale.ROOT,"%.1f °C",cpuTemperature)
        val remote=if(Build.VERSION.SDK_INT>=31) InputDevice.getDeviceIds().asSequence().mapNotNull { id ->
            runCatching {
                val device=InputDevice.getDevice(id) ?: return@runCatching null
                val battery=device.batteryState
                if (!device.isExternal || !battery.isPresent || !battery.capacity.isFinite()) null
                else device.name+" · "+(battery.capacity*100).toInt()+"%"
            }.getOrNull()
        }.toList().takeIf { it.isNotEmpty() }?.joinToString("\n") ?: "Not reported by device"
        else "Not exposed by Android 11's public input API"
        return Snapshot(System.currentTimeMillis(),memory.totalMem,memory.availMem,pss,disks.distinctBy { it.id },thermal,remote,SystemClock.elapsedRealtime())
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
        return rows.sortedByDescending { it.bytes }.take(20)
    }

    /** History consists solely of the last 40 explicit openings/refreshes; no app activity or names saved. */
    private fun record(s:Snapshot):List<JSONObject> {
        val old=runCatching { JSONArray(history.getString("snapshots","[]")) }.getOrDefault(JSONArray())
        val now=JSONObject().put("at",s.at).put("ram",fraction(s.ramTotal,s.ramAvailable).toDouble())
        val disks=JSONObject()
        for(d in s.disks) if(d.total!=null && d.free!=null) disks.put(d.id,fraction(d.total,d.free).toDouble())
        now.put("disks",disks)
        val list=(0 until old.length()).mapNotNull { old.optJSONObject(it) }.takeLast(39)+now
        val array=JSONArray(); list.forEach { array.put(it) }
        history.edit().putString("snapshots",array.toString()).apply()
        return list
    }

    private fun draw(s:Snapshot, samples:List<JSONObject>) {
        dashboard.removeAllViews()
        dashboard.addView(label(Build.MODEL+" · Android "+Build.VERSION.RELEASE+" · "+DateFormat.getDateTimeInstance().format(Date(s.at)),16f,roles.onSurfaceVariant))
        val memory=card("RAM")
        metric(memory,bytes(s.ramAvailable)+" available · "+bytes(s.ramTotal)+" total",fraction(s.ramTotal,s.ramAvailable))
        memory.addView(label("Luncher PSS: "+bytes(s.ownPss)+" · Per-app RAM is restricted on Android 10+",16f,roles.onSurfaceVariant))
        trend(memory,samples.map { it.optDouble("ram").toFloat() }.filter { it.isFinite() })
        val disks=card("Storage volumes")
        for(disk in s.disks) {
            disks.addView(label(disk.name,19f,roles.onSurface))
            val total=disk.total; val free=disk.free
            if(total!=null && free!=null) {
                metric(disks,bytes(free)+" free · "+bytes(total-free)+" used · "+bytes(total)+" total",fraction(total,free))
                trend(disks,samples.mapNotNull { it.optJSONObject("disks")?.optDouble(disk.id)?.toFloat()?.takeIf { v -> v.isFinite() } })
            } else disks.addView(label("Capacity unavailable",16f,roles.onSurfaceVariant))
        }
        val device=card("Device details")
        device.addView(label("Thermal status: "+s.thermal,18f,roles.onSurface))
        device.addView(label("Remote / input battery: "+s.remote,18f,roles.onSurface))
        device.addView(label("Uptime: "+(s.uptime/86_400_000)+"d "+(s.uptime/3_600_000%24)+"h "+(s.uptime/60_000%60)+"m",18f,roles.onSurface))
        device.addView(label("History: last "+samples.size+" on-demand snapshots only",16f,roles.onSurfaceVariant))
        appsSection=card("Largest visible applications")
        appsSection.addView(label("Reading app storage…",16f,roles.onSurfaceVariant))
    }
    private fun drawApps(apps:List<AppSpace>,allowed:Boolean) {
        if(!::appsSection.isInitialized) return
        while(appsSection.childCount>1) appsSection.removeViewAt(1)
        if(!allowed) {
            appsSection.addView(label("Grant App storage access above for package sizes. No usage history is collected.",18f,roles.onSurfaceVariant))
            return
        }
        if(apps.isEmpty()) { appsSection.addView(label("Package storage details not available",16f,roles.onSurfaceVariant));return }
        val max=apps.maxOf { it.bytes }.coerceAtLeast(1)
        for(app in apps) {
            appsSection.addView(label(app.name+" · "+bytes(app.bytes)+" · "+app.volume,18f,roles.onSurface))
            appsSection.addView(Graphic(this,listOf((app.bytes.toDouble()/max).toFloat()),roles.primary,roles.surfaceHighest,false),LinearLayout.LayoutParams(-1,dp(9)))
            appsSection.addView(label("Cache: "+bytes(app.cache),14f,roles.onSurfaceVariant))
        }
    }

    private fun action(text:String,click:()->Unit):ListEntry = ListEntry(this).apply {
        isFocusable=true; isFocusableInTouchMode=true; orientation=LinearLayout.VERTICAL
        setPadding(dp(12),dp(12),dp(12),dp(12))
        val name=label(text,18f,roles.onSurface)
        name.isDuplicateParentStateEnabled=true
        name.setTextColor(stateColors(roles.onSurface,roles.inverseOnSurface))
        addView(name)
        style(roles)
        setOnClickListener { click() }
    }
    private fun card(title:String):LinearLayout = LinearLayout(this).apply {
        orientation=LinearLayout.VERTICAL; setPadding(dp(16),dp(12),dp(16),dp(12))
        background=roundRect(roles.surface,PopupAppearance.read(this@DeviceStatusActivity).corner(this@DeviceStatusActivity))
        addView(label(title,22f,roles.onSurface))
        dashboard.addView(this,LinearLayout.LayoutParams(-1,-2).apply { topMargin=dp(12) })
    }
    private fun metric(card:LinearLayout,text:String,used:Float) {
        card.addView(label(text,18f,roles.onSurface))
        card.addView(Graphic(this,listOf(used),roles.primary,roles.surfaceHighest,false),LinearLayout.LayoutParams(-1,dp(14)))
    }
    private fun trend(card:LinearLayout,data:List<Float>) {
        if(data.size<2) return
        card.addView(Graphic(this,data,roles.primary,roles.surfaceHighest,true),LinearLayout.LayoutParams(-1,dp(42)).apply { topMargin=dp(6) })
    }
    private fun label(value:String,size:Float,color:Int)=TextView(this).apply { text=value;textSize=size;setTextColor(color);setPadding(0,dp(4),0,dp(4)) }
    private fun dp(n:Int)=(n*resources.displayMetrics.density).toInt()
    private fun fraction(total:Long,free:Long)=if(total>0) ((total-free).toDouble()/total).toFloat().coerceIn(0f,1f) else 0f
    private fun bytes(n:Long):String=if(n>=1024L*1024*1024) String.format(Locale.ROOT,"%.2f GiB",n/(1024.0*1024*1024)) else String.format(Locale.ROOT,"%.0f MiB",n/(1024.0*1024))

    /** Canvas-only charts; no chart library, bitmap, animation, timer or retained activity outside this view. */
    private class Graphic(context:Context,private val values:List<Float>,private val color:Int,private val track:Int,private val history:Boolean):View(context) {
        private val paint=Paint(Paint.ANTI_ALIAS_FLAG)
        override fun onDraw(canvas:Canvas) {
            super.onDraw(canvas)
            paint.color=track; paint.style=Paint.Style.FILL
            val radius=if(history) 0f else height/2f
            canvas.drawRoundRect(0f,0f,width.toFloat(),height.toFloat(),radius,radius,paint)
            paint.color=color
            if(!history) canvas.drawRoundRect(0f,0f,width*values.first().coerceIn(0f,1f),height.toFloat(),radius,radius,paint)
            else if(values.size>1) {
                paint.strokeWidth=2*resources.displayMetrics.density
                for(i in 1 until values.size) {
                    val x0=(i-1)*width.toFloat()/(values.size-1)
                    val x1=i*width.toFloat()/(values.size-1)
                    canvas.drawLine(x0,height*(1-values[i-1].coerceIn(0f,1f)),x1,height*(1-values[i].coerceIn(0f,1f)),paint)
                }
            }
        }
    }
}
