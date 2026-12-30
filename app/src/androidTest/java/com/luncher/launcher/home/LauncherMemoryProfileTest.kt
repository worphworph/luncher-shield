package com.luncher.launcher.home

import android.app.Activity
import android.content.ContentValues
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.os.Debug
import android.os.ParcelFileDescriptor
import android.os.Process
import android.os.SystemClock
import android.provider.MediaStore
import android.provider.Settings
import android.util.AtomicFile
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import androidx.test.uiautomator.UiDevice
import com.luncher.domain.appearance.BannerQuality
import com.luncher.domain.appearance.Background
import com.luncher.domain.appearance.WallpaperQuality
import com.luncher.domain.apps.AppCustomization
import com.luncher.domain.apps.TileImage
import com.luncher.domain.pictures.ImportResult
import com.luncher.domain.pictures.PictureId
import com.luncher.launcher.LuncherApplication
import com.luncher.launcher.settings.DeviceStatusActivity
import com.luncher.launcher.settings.SettingsActivity
import com.luncher.launcher.testing.waitForFocus
import com.luncher.launcher.testing.waitForHomeScreen
import java.io.File
import java.util.Collections
import java.util.IdentityHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

/** Diagnostic only: fresh emulator, actual main implementation and synthetic graphics, no LAN. */
@RunWith(AndroidJUnit4::class)
class LauncherMemoryProfileTest {
    private val app=ApplicationProvider.getApplicationContext<LuncherApplication>()
    private val ins=InstrumentationRegistry.getInstrumentation()
    private val device=UiDevice.getInstance(ins)
    private val pid=Process.myPid()

    private fun field(obj:Any,name:String):Any? = obj.javaClass.getDeclaredField(name).apply { isAccessible=true }.get(obj)
    private fun walk(v:View):List<View> = listOf(v)+(if(v is ViewGroup) (0 until v.childCount).flatMap { walk(v.getChildAt(it)) } else emptyList())
    private fun syntheticImage(name:String,seed:Int):PictureId {
        val uri=checkNotNull(app.contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
            ContentValues().apply { put(MediaStore.Images.Media.DISPLAY_NAME,"profile-"+name+".png");put(MediaStore.Images.Media.MIME_TYPE,"image/png") }))
        try {
            val bitmap=Bitmap.createBitmap(1280,720,Bitmap.Config.ARGB_8888)
            val canvas=Canvas(bitmap);val paint=Paint()
            canvas.drawColor(Color.rgb(seed,35,75))
            for(i in 0..7) { paint.color=Color.rgb((seed+i*19)%256,(65+i*23)%256,(150+i*13)%256)
                canvas.drawRect(i*160f,0f,(i+1)*160f,720f,paint) }
            app.contentResolver.openOutputStream(uri)!!.use { assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG,100,it)) }
            bitmap.recycle()
            val latch=CountDownLatch(1);var result:ImportResult?=null
            ins.runOnMainSync { app.graph.pictureImport.add(uri,done={ result=it;latch.countDown() }) }
            assertTrue("Synthetic image import timeout",latch.await(30,TimeUnit.SECONDS))
            return when(val r=result) {
                is ImportResult.Added -> r.picture.id
                is ImportResult.AlreadyThere -> r.picture.id
                else -> error("Synthetic image import failed: "+r?.javaClass?.simpleName)
            }
        } finally { app.contentResolver.delete(uri,null,null) }
    }

    private fun writeConfig() {
        val profiles=JSONArray()
        for(i in 0..7) profiles.put(JSONObject().put("name","Fixture "+i).put("materialIcon","light_mode")
            .put("iconColor",0xffa9d7ce.toInt()).put("actions",JSONArray().put(JSONObject().put("kind","HUE_SCENE").put("target","groups/1").put("detail","unused"))))
        val json=JSONObject().put("enabled",true).put("profiles",profiles).put("quickActions",JSONArray().put("DEVICE_STATUS").put("APPEARANCE"))
        val file=AtomicFile(File(app.noBackupFilesDir,"smart-home.json"))
        val out=file.startWrite()
        try {out.write(json.toString().toByteArray());file.finishWrite(out)} catch(e:Exception){file.failWrite(out);throw e}
    }

    private fun tiles(home:HomeActivity):List<View> = walk(home.findViewById(android.R.id.content)).filter { it.javaClass.simpleName=="AppTileView" }
    private fun bitmapInventory(home:HomeActivity?):String {
        if(home==null) return "tiles=0"
        var data=""
        ins.runOnMainSync {
            val unique=Collections.newSetFromMap(IdentityHashMap<Bitmap,Boolean>())
            val tileImages=Collections.newSetFromMap(IdentityHashMap<Bitmap,Boolean>())
            val masks=Collections.newSetFromMap(IdentityHashMap<Bitmap,Boolean>())
            val wallpaper=Collections.newSetFromMap(IdentityHashMap<Bitmap,Boolean>())
            fun add(bitmap:Any?,set:MutableSet<Bitmap>) {
                if(bitmap is Bitmap && !bitmap.isRecycled) { set.add(bitmap);unique.add(bitmap) }
            }
            val views=tiles(home)
            for(v in views) {
                val parts=field(v,"parts") ?: continue
                add(field(parts,"image"),tileImages)
                for(n in listOf("band","shadow")) field(parts,n)?.let { add(field(it,"image"),masks) }
            }
            val wall=checkNotNull(field(home,"wallpaper"))
            for(n in listOf("baseImage","baseFrost","shown","shownFrost","waitingImage")) add(field(wall,n),wallpaper)
            val recent=field(wall,"recent")?.let { field(it,"entries") as? Map<*,*> }
            for(frame in recent?.values.orEmpty()) if(frame!=null) {
                add(field(frame,"image"),wallpaper);add(field(frame,"frost"),wallpaper)
            }
            fun bytes(b:Set<Bitmap>)=b.sumOf { it.allocationByteCount.toLong() }
            val dimensions=tileImages.groupingBy { "${it.width}x${it.height}" }.eachCount()
            val stages=Stage.values().filter { ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(it).contains(home) }.joinToString(",")
            data="tiles=${views.size} tileBitmaps=${tileImages.size} tileBytes=${bytes(tileImages)} tileDimensions=$dimensions masks=${masks.size} maskBytes=${bytes(masks)} wallpaperBitmaps=${wallpaper.size} wallpaperBytes=${bytes(wallpaper)} totalUniqueBytes=${bytes(unique)} wallpaperDimensions=${wallpaper.map { "${it.width}x${it.height}" }} recent=${recent?.size} homeStage=$stages views=${walk(home.findViewById(android.R.id.content)).size}"
        }
        return data
    }

    private fun sample(tag:String,home:HomeActivity?=null) {
        SystemClock.sleep(900)
        assertEquals(pid,Process.myPid())
        val info=Debug.MemoryInfo().also { Debug.getMemoryInfo(it) }
        val shell=ParcelFileDescriptor.AutoCloseInputStream(ins.uiAutomation.executeShellCommand("dumpsys meminfo $pid")).bufferedReader().use { it.readText() }
        val lines=shell.lineSequence().map { it.trim() }.filter { line ->
            listOf("Native Heap","Dalvik Heap","Graphics","Private Other","TOTAL PSS","TOTAL RSS","TOTAL","Views:","Activities:","GL mtrack","EGL mtrack").any { line.startsWith(it) }
        }.joinToString(" | ")
        println("MEM_PROFILE stage=$tag pid=$pid pssKiB=${info.totalPss} nativePssKiB=${info.nativePss} dalvikPssKiB=${info.dalvikPss} otherPssKiB=${info.otherPss} nativeAllocBytes=${Debug.getNativeHeapAllocatedSize()} nativeSizeBytes=${Debug.getNativeHeapSize()} nativeFreeBytes=${Debug.getNativeHeapFreeSize()} ${bitmapInventory(home)}")
        println("MEM_PROFILE_DUMP stage=$tag $lines")
    }

    private fun resumed(cls:Class<out Activity>):Activity {
        var result:Activity?=null
        ins.runOnMainSync { result=ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED).singleOrNull { cls.isInstance(it) } }
        return checkNotNull(result)
    }
    private fun gear(home:HomeActivity) {
        ins.runOnMainSync { assertTrue(home.findViewById<View>(com.luncher.launcher.home.R.id.home_settings).requestFocus()) }
        device.pressDPadCenter();waitForFocus(SettingsActivity::class.java)
    }
    private fun deviceStatus() {
        val panel=resumed(SettingsActivity::class.java)
        ins.runOnMainSync { assertTrue(walk(panel.findViewById(android.R.id.content)).filterIsInstance<TextView>().first { it.text.toString()=="Device Status" }.requestFocus()) }
        device.pressDPadCenter();waitForFocus(DeviceStatusActivity::class.java)
    }
    @Test fun actualLifecycleAndUniqueBitmapAllocationProfile() {
        device.pressHome();waitForHomeScreen()
        sample("cold_before_fixture")
        val base=syntheticImage("base",40)
        val focus=syntheticImage("focus",120)
        val tile=syntheticImage("tile",200)
        val graph=app.graph
        val apps=graph.installedApps.tvApps().filter { it.launchable.packageName!=app.packageName }
        assertTrue("Emulator must have home apps",apps.isNotEmpty())
        val selected=apps.take(6)
        ins.runOnMainSync {
            graph.appearanceSettings.write(graph.appearanceSettings.read().copy(background=Background(picture=base),wallpaperQuality=WallpaperQuality.HD,bannerQuality=BannerQuality.BALANCED))
            graph.appCustomizations.save(selected.associate { it.launchable to AppCustomization(image=TileImage(tile),focusWallpaper=focus) })
            writeConfig()
        }
        println("MEM_FIXTURE installed=${apps.size} custom=${selected.size} wallpaper=HD banner=BALANCED")
        sample("fixture_ready")
        app.startActivity(Intent(app,HomeActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        waitForFocus(HomeActivity::class.java)
        val home=resumed(HomeActivity::class.java) as HomeActivity
        SystemClock.sleep(5000)
        sample("home_loaded",home)
        val chosen=mutableListOf<View>()
        ins.runOnMainSync { chosen.addAll(tiles(home).filter { v ->
            val a=field(v,"app"); a!=null && selected.any { it.launchable==field(field(a,"installed")!!,"launchable") }
        }) }
        assertTrue("Fixture tiles rendered",chosen.isNotEmpty())
        for((i,v) in chosen.take(6).withIndex()) {
            ins.runOnMainSync { assertTrue(v.requestFocus()) }
            SystemClock.sleep(600)
            if(i==0 || i==chosen.lastIndex) sample("focus_shared_"+i,home)
        }
        for(i in 1..3) {
            gear(home);sample("panel_open_"+i,home)
            device.pressBack();waitForFocus(HomeActivity::class.java);sample("panel_closed_"+i,home)
        }
        for(i in 1..2) {
            gear(home);deviceStatus();sample("device_status_open_"+i,home)
            device.pressBack();waitForFocus(HomeActivity::class.java);sample("device_status_closed_"+i,home)
        }
        // External foreground on emulator, no true video decoder; activity STOP is measured.
        app.startActivity(Intent(Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        SystemClock.sleep(2500)
        sample("external_foreground_no_video",home)
        SystemClock.sleep(4000);sample("external_foreground_idle",home)
        app.startActivity(Intent(app,HomeActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        waitForFocus(HomeActivity::class.java);sample("home_return",home)
        ins.runOnMainSync { home.finish() }
        SystemClock.sleep(2500);sample("after_home_finish")
        println("MEM_PROFILE_COMPLETE pid=$pid")
    }
}
