package com.luncher.launcher.settings.smarthome

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.os.SystemClock
import android.util.AtomicFile
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.luncher.launcher.settings.SettingsActivity
import com.luncher.launcher.testing.waitForFocus
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** Actual material glyphs in the real panel; injected readback only, no LAN endpoint or commands. */
@RunWith(AndroidJUnit4::class)
class HueToggleVisualTest {
    private val context=ApplicationProvider.getApplicationContext<Context>()
    private fun write(file:AtomicFile,bytes:ByteArray) {
        val stream=file.startWrite()
        try {stream.write(bytes);file.finishWrite(stream)} catch(e:Exception){file.failWrite(stream);throw e}
    }
    private fun buttons(view:View):List<Button> = when(view) {
        is Button -> listOf(view)
        is ViewGroup -> (0 until view.childCount).flatMap { buttons(view.getChildAt(it)) }
        else -> emptyList()
    }
    private data class Ink(val mask:List<Int>,val count:Int,val width:Int,val height:Int)
    private fun ink(button:Button,color:Int):Ink {
        val drawable=checkNotNull(button.compoundDrawables[1])
        val w=drawable.bounds.width();val h=drawable.bounds.height()
        assertTrue(w>0 && h>0)
        val bitmap=Bitmap.createBitmap(w,h,Bitmap.Config.ARGB_8888)
        drawable.draw(Canvas(bitmap))
        val mask=mutableListOf<Int>()
        var count=0
        for(y in 0 until h) for(x in 0 until w) {
            val p=bitmap.getPixel(x,y)
            mask.add(Color.alpha(p))
            if(Color.alpha(p)>150 &&
                kotlin.math.abs(Color.red(p)-Color.red(color))<=10 &&
                kotlin.math.abs(Color.green(p)-Color.green(color))<=10 &&
                kotlin.math.abs(Color.blue(p)-Color.blue(color))<=10) count++
        }
        bitmap.recycle()
        return Ink(mask,count,w,h)
    }

    @Test fun actualToggleGlyphIsIdenticalAcrossStatesAndKeepsTileFocusAndCustomProfile() {
        val file=AtomicFile(File(context.noBackupFilesDir,"smart-home.json"))
        val previous=runCatching {file.readFully()}.getOrNull()
        val pin="b".repeat(64)
        val toggle=JSONObject().put("name","Toggle lights").put("materialIcon","toggle_on")
            .put("iconColor",0xffffc107.toInt()).put("actions",JSONArray().put(
                JSONObject().put("kind","HUE_TOGGLE").put("target","groups/82").put("fade",15)))
        val ordinary=JSONObject().put("name","Bright").put("materialIcon","light_mode")
            .put("iconColor",0xffffc107.toInt()).put("actions",JSONArray().put(
                JSONObject().put("kind","HUE_SCENE").put("target","groups/82").put("detail","scene1")))
        val fixture=JSONObject().put("enabled",true).put("huePin",pin)
            .put("profiles",JSONArray().put(toggle).put(ordinary)).toString().toByteArray(Charsets.UTF_8)
        write(file,fixture)
        try {
            ActivityScenario.launch(SettingsActivity::class.java).use { scenario ->
                waitForFocus(SettingsActivity::class.java)
                SystemClock.sleep(300)
                scenario.onActivity { activity ->
                    val panel=SettingsActivity::class.java.getDeclaredField("panel").apply {isAccessible=true}.get(activity) as View
                    val tile=buttons(panel).single {it.text.toString()=="Toggle lights"}
                    val other=buttons(panel).single {it.text.toString()=="Bright"}
                    val otherGraphic=other.compoundDrawables[1]
                    assertTrue(tile.requestFocus())
                    val status=panel.javaClass.getDeclaredField("toggleStatus").apply {isAccessible=true}.get(panel)
                    val stateClass=Class.forName("com.luncher.launcher.settings.smarthome.HueToggleState")
                    val snapshotClass=Class.forName("com.luncher.launcher.settings.smarthome.HueToggleSnapshot")
                    val constructor=snapshotClass.getDeclaredConstructor(String::class.java,java.lang.Long.TYPE,Map::class.java,Map::class.java).apply {isAccessible=true}
                    val apply=status.javaClass.getDeclaredMethod("apply",snapshotClass).apply {isAccessible=true}
                    val refresh=panel.javaClass.getDeclaredMethod("updateToggleTiles").apply {isAccessible=true}
                    fun set(state:String,revision:Long,expected:Int):Ink {
                        val value=checkNotNull(stateClass.enumConstants).single {(it as Enum<*>).name==state}
                        val snapshot=constructor.newInstance(pin,revision,mapOf("groups/82" to value),emptyMap<String,Set<String>>())
                        assertEquals(true,apply.invoke(status,snapshot))
                        refresh.invoke(panel)
                        assertSame(tile,buttons(panel).single {it.text.toString()=="Toggle lights"})
                        assertSame(tile,panel.findFocus())
                        assertSame(otherGraphic,other.compoundDrawables[1])
                        val result=ink(tile,expected)
                        assertTrue("Expected actual material color for "+state,result.count>0)
                        println("V43_TOGGLE_RENDER state=$state pixels=${result.count} size=${result.width}x${result.height} description=${tile.contentDescription}")
                        return result
                    }
                    val unknown=set("UNKNOWN",1L,0xff9aa7b4.toInt())
                    assertTrue(tile.contentDescription.toString().contains("unknown"))
                    val on=set("ON",2L,0xffffc107.toInt())
                    assertTrue(tile.contentDescription.toString().contains("Lights on"))
                    val off=set("OFF",3L,0xff9e9e9e.toInt())
                    assertTrue(tile.contentDescription.toString().contains("Lights off"))
                    assertEquals(on.width,off.width);assertEquals(on.height,off.height)
                    assertArrayEquals("Saved shortcut configuration unchanged",fixture,file.readFully())
                    // Text rasterization adjusts edge antialias coverage by RGB luminance.
                    // Exact support and opaque core demonstrate the same shape despite that.
                    fun sameGeometry(a:Ink,b:Ink) {
                        assertEquals(a.mask.map { it>0 },b.mask.map { it>0 })
                        assertEquals(a.mask.map { it==255 },b.mask.map { it==255 })
                        assertTrue(a.mask.zip(b.mask).all { (x,y)->kotlin.math.abs(x-y)<=24 })
                    }
                    sameGeometry(on,off);sameGeometry(on,unknown)
                }
            }
        } finally {
            if(previous!=null)write(file,previous) else file.delete()
        }
    }
}
