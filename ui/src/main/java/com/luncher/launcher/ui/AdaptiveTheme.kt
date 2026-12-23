package com.luncher.launcher.ui

import android.content.Context
import android.graphics.Bitmap
import com.luncher.domain.appearance.ThemeAppearance
import com.luncher.domain.appearance.adaptiveColorRoles
import com.luncher.domain.appearance.colorRoles
import com.luncher.domain.appearance.mixThemeColor
import com.luncher.domain.appearance.nimbusAccent
import com.luncher.domain.pictures.Fit
import com.luncher.domain.pictures.Framing
import com.luncher.domain.pictures.PictureId
import com.luncher.domain.pictures.PictureImages
import com.luncher.domain.pictures.PictureStyle

/** A persistent cache of color integers, keyed by content ID and algorithm version. No bitmaps retained. */
object AdaptiveTheme {
    private fun prefs(c:Context) = c.applicationContext.getSharedPreferences("adaptive_wallpaper_theme", Context.MODE_PRIVATE)
    enum class Source { WALLPAPER, TILE }
    private fun key(id:PictureId) = "palette.nimbus.v2."+id.value
    @Volatile private var currentSource = Source.WALLPAPER
    @Volatile private var enabled = false
    @Volatile private var active: Int? = null
    private var picture: PictureId? = null
    private val failed = java.util.Collections.synchronizedSet(LinkedHashSet<PictureId>())

    fun initialize(context: Context) {
        enabled = prefs(context).getBoolean("enabled",false)
        val source = source(context)
        if (source != currentSource) {
            currentSource = source
            active = null
            picture = null
        }
        if (!enabled) active = null
    }
    fun isEnabled(context:Context) = prefs(context).getBoolean("enabled",false)
    fun source(context:Context):Source =
        Source.entries.firstOrNull { it.name == prefs(context).getString("source",null) } ?: Source.WALLPAPER
    fun uses(context:Context,source:Source) = isEnabled(context) && this.source(context) == source
    fun setSource(context:Context,source:Source) {
        prefs(context).edit().putString("source",source.name).apply()
        initialize(context)
    }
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
    fun prepare(context:Context,id:PictureId,images:PictureImages<Bitmap>,stopped:()->Boolean = {false},
                sourceWidth:Int = 200, sourceHeight:Int = 200):Boolean {
        val longest=maxOf(sourceWidth,sourceHeight).coerceAtLeast(1)
        val factor=minOf(1.0,200.0/longest)
        val w=(sourceWidth*factor).toInt().coerceIn(1,200)
        val h=(sourceHeight*factor).toInt().coerceIn(1,200)
        return prepareSample(context,id,stopped) { images.render(id,w,h,PictureStyle(framing=Framing(Fit.STRETCH)),stopped) }
    }

    /** App art and library art share the same durable color cache; each owned sample is recycled. */
    fun prepareSample(context:Context,id:PictureId,stopped:()->Boolean = {false},render:()->Bitmap?):Boolean {
        if (hasPalette(context,id)) return true
        if (stopped()) return false
        val sample = runCatching(render).getOrNull()
        if(sample == null) {
            if(!stopped()) synchronized(failed) { if(failed.size >= 64) failed.remove(failed.first()); failed.add(id) }
            return false
        }
        val result = try {
            if (stopped()) return false
            val data = IntArray(sample.width*sample.height)
            sample.getPixels(data,0,sample.width,0,0,sample.width,sample.height)
            nimbusAccent(data,sample.width,sample.height) ?: 0 // No visible pixels, unlike valid gray.
        } finally { sample.recycle() }
        if (stopped()) return false
        failed.remove(id)
        return prefs(context).edit().putInt(key(id),result).commit()
    }

    fun color():Int? = if(enabled) active else null
    fun roles(theme:ThemeAppearance) = color()?.let { adaptiveColorRoles(theme,it) } ?: colorRoles(theme)
    fun menuColor(manual:Int):Int = color()?.let { com.luncher.domain.appearance.adaptiveMenuSurface(it,manual) } ?: manual
    fun focusColor(background:Int):Int? = color()?.let { com.luncher.domain.appearance.adaptiveFocus(it,background) }

    class Transition internal constructor(private val from:Int, private val to:Int, private val target:Int?,private val source:Source) {
        fun apply(fraction:Float) {
            if (!enabled || currentSource != source) return
            active = if (fraction >= 1f) target else mixThemeColor(from,to,fraction)
        }
    }
    /** Only the selected visible source may change the palette. */
    fun transition(context:Context,source:Source,id:PictureId?,manual:Int):Transition? {
        initialize(context)
        if (!enabled || currentSource != source) return null
        picture = id
        val target = id?.let { cached(context,it) }
        if (active == target) return null
        return Transition(active ?: manual,target ?: manual,target,source)
    }
}
