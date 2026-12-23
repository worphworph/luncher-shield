package com.luncher.launcher.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import com.luncher.domain.appearance.ThemeAppearance
import com.luncher.domain.appearance.adaptiveColorRoles
import com.luncher.domain.appearance.colorRoles
import com.luncher.domain.appearance.mixThemeColor
import com.luncher.domain.appearance.wallpaperAccent
import com.luncher.domain.pictures.Fit
import com.luncher.domain.pictures.Framing
import com.luncher.domain.pictures.PictureId
import com.luncher.domain.pictures.PictureImages
import com.luncher.domain.pictures.PictureStyle

/** A persistent cache of color integers, keyed by content ID and algorithm version. No bitmaps retained. */
object AdaptiveTheme {
    private fun prefs(c:Context) = c.applicationContext.getSharedPreferences("adaptive_wallpaper_theme", Context.MODE_PRIVATE)
    private fun key(id:PictureId) = "palette.v1."+id.value
    @Volatile private var enabled = false
    @Volatile private var active: Int? = null
    private var picture: PictureId? = null
    private val failed = java.util.Collections.synchronizedSet(LinkedHashSet<PictureId>())

    fun initialize(context: Context) {
        enabled = prefs(context).getBoolean("enabled",false)
        if (!enabled) active = null
    }
    fun isEnabled(context:Context) = prefs(context).getBoolean("enabled",false)
    fun setEnabled(context:Context, value:Boolean) {
        prefs(context).edit().putBoolean("enabled",value).apply()
        enabled = value
        refreshActive(context)
    }
    fun refreshActive(context:Context) {
        active = if (enabled) picture?.let { cached(context,it) } else null
    }
    fun hasPalette(context:Context,id:PictureId) = prefs(context).contains(key(id))
    fun shouldPrepare(context:Context,id:PictureId) = !hasPalette(context,id) && !failed.contains(id)
    fun retry(id:PictureId) { failed.remove(id) }
    fun cached(context:Context,id:PictureId):Int? = prefs(context).getInt(key(id),0).takeUnless { it == 0 }

    /** Background thread; STRETCH samples the entire source, with no extra 4K bitmap or cropping. */
    fun prepare(context:Context,id:PictureId,images:PictureImages<Bitmap>,stopped:()->Boolean = {false}):Boolean {
        if (hasPalette(context,id)) return true
        if (stopped()) return false
        val sample = runCatching { images.render(id,64,64,PictureStyle(framing=Framing(Fit.STRETCH)),stopped) }.getOrNull()
        if(sample == null) {
            if(!stopped()) synchronized(failed) { if(failed.size >= 64) failed.remove(failed.first()); failed.add(id) }
            return false
        }
        val result = try {
            if (stopped()) return false
            val data = IntArray(sample.width*sample.height)
            sample.getPixels(data,0,sample.width,0,0,sample.width,sample.height)
            wallpaperAccent(data) ?: 0 // Neutral image: remember that no color was found.
        } finally { sample.recycle() }
        if (stopped()) return false
        failed.remove(id)
        return prefs(context).edit().putInt(key(id),result).commit()
    }

    fun color():Int? = if(enabled) active else null
    fun roles(theme:ThemeAppearance) = color()?.let { adaptiveColorRoles(theme,it) } ?: colorRoles(theme)
    fun menuColor(manual: Int): Int {
        val accent = color() ?: return manual
        val source = FloatArray(3); val custom = FloatArray(3)
        Color.colorToHSV(accent,source); Color.colorToHSV(manual,custom)
        // Existing brightness and transparency controls remain meaningful; only the tone changes.
        source[2] = custom[2].coerceIn(.13f,.95f)
        source[1] = if (source[2] > .65f) source[1].coerceAtMost(.20f) else source[1].coerceIn(.30f,.62f)
        return Color.HSVToColor(source)
    }
    fun focusColor(foreground:Int):Int? = color()?.let {
        mixThemeColor(if(foreground==Color.WHITE) Color.WHITE else Color.BLACK,it,.32f)
    }

    class Transition internal constructor(private val from:Int, private val to:Int, private val target:Int?) {
        fun apply(fraction:Float) {
            if (!enabled) { active=null; return }
            active = if (fraction >= 1f) target else mixThemeColor(from,to,fraction)
        }
    }
    /** Called at the actual wallpaper display transition, never at a raw D-pad event. */
    fun transition(context:Context,id:PictureId?,manual:Int):Transition? {
        picture = id
        initialize(context)
        val target = if (enabled) id?.let { cached(context,it) } else null
        if (active == null && target == null) return null
        return Transition(active ?: manual,target ?: manual,target)
    }
}
