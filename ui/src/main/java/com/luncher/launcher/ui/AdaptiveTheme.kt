package com.luncher.launcher.ui

import android.content.Context
import android.graphics.Bitmap
import com.luncher.domain.appearance.ThemeAppearance
import com.luncher.domain.appearance.adaptiveColorRoles
import com.luncher.domain.appearance.colorRoles
import com.luncher.domain.appearance.mixThemeColor
import com.luncher.domain.appearance.artworkAccent
import com.luncher.domain.appearance.NEUTRAL_ARTWORK_ACCENT
import com.luncher.domain.pictures.Fit
import com.luncher.domain.pictures.Framing
import com.luncher.domain.pictures.PictureId
import com.luncher.domain.pictures.PictureImages
import com.luncher.domain.pictures.PictureStyle

/** A persistent cache of color integers, keyed by content ID and algorithm version. No bitmaps retained. */
object AdaptiveTheme {
    private fun prefs(c:Context) = c.applicationContext.getSharedPreferences("adaptive_wallpaper_theme", Context.MODE_PRIVATE)
    enum class Source { WALLPAPER, TILE }
    private fun key(id:PictureId) = "palette.artwork.v4."+id.value
    private var generation:Long = 0
    /** Framed art in two different roles must not share a palette just because its original is identical. */
    fun pictureKey(source:Source,id:PictureId,width:Int,height:Int,style:PictureStyle):PictureId {
        fun gcd(a:Int,b:Int):Int = if(b==0) a else gcd(b,a%b)
        val w=width.coerceAtLeast(1);val h=height.coerceAtLeast(1);val d=gcd(w,h)
        return PictureId("art:${source.name}:${id.value}:${w/d}x${h/d}:${style.framing.fit}:${style.framing.position}:${style.dim}:${style.blur}")
    }
    @Volatile private var currentSource = Source.WALLPAPER
    @Volatile private var enabled = false
    @Volatile private var active: Int? = null
    private var picture: PictureId? = null
    private var pictureVisible=false
    private val failed = java.util.Collections.synchronizedSet(LinkedHashSet<PictureId>())

    fun initialize(context: Context) {
        val nextEnabled = prefs(context).getBoolean("enabled",false)
        if (enabled != nextEnabled) generation++
        enabled = nextEnabled
        val source = source(context)
        if (source != currentSource) {
            generation++
            currentSource = source
            active = null
            picture = null
            pictureVisible=false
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
        if (enabled != value) generation++
        enabled = value
        refreshActive(context)
    }
    fun refreshActive(context:Context) {
        generation++
        active = if (enabled) {
            picture?.let { cached(context,it) } ?: if(pictureVisible) NEUTRAL_ARTWORK_ACCENT else null
        } else null
    }
    fun hasPalette(context:Context,id:PictureId) = prefs(context).contains(key(id))
    fun shouldPrepare(context:Context,id:PictureId) = !hasPalette(context,id) && !failed.contains(id)
    fun retry(id:PictureId) { failed.remove(id) }
    fun cached(context:Context,id:PictureId):Int? = prefs(context).getInt(key(id),0).takeUnless { it == 0 }

    /** Background thread; render only the requested framed thumbnail on a precompute miss. */
    fun prepare(context:Context,id:PictureId,images:PictureImages<Bitmap>,stopped:()->Boolean = {false},
                sourceWidth:Int = 200, sourceHeight:Int = 200,cacheId:PictureId=id,
                style:PictureStyle=PictureStyle(framing=Framing(Fit.STRETCH)),force:Boolean=false):Boolean {
        val longest=maxOf(sourceWidth,sourceHeight).coerceAtLeast(1)
        val factor=minOf(1.0,200.0/longest)
        val w=(sourceWidth*factor).toInt().coerceIn(1,200)
        val h=(sourceHeight*factor).toInt().coerceIn(1,200)
        return prepareSample(context,cacheId,stopped,force) { images.render(id,w,h,style,stopped) }
    }

    /** Read the pixels that are really being displayed. Never recycle the home screen's bitmap. */
    fun prepareVisible(context:Context,id:PictureId,bitmap:Bitmap,stopped:()->Boolean={false},force:Boolean=false):Boolean =
        prepareSample(context,id,stopped,force) {
            val factor=minOf(1.0,200.0/maxOf(bitmap.width,bitmap.height).coerceAtLeast(1))
            val w=(bitmap.width*factor).toInt().coerceAtLeast(1)
            val h=(bitmap.height*factor).toInt().coerceAtLeast(1)
            val sample=Bitmap.createBitmap(w,h,Bitmap.Config.ARGB_8888)
            try {
                android.graphics.Canvas(sample).drawBitmap(bitmap,null,android.graphics.Rect(0,0,w,h),android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG))
                sample
            } catch(t:Throwable) {
                sample.recycle()
                throw t
            }
        }

    /** Every owned sample is recycled; the durable cache holds only ARGB. */
    fun prepareSample(context:Context,id:PictureId,stopped:()->Boolean = {false},force:Boolean=false,render:()->Bitmap?):Boolean {
        if (!force && hasPalette(context,id)) return true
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
            artworkAccent(data,sample.width,sample.height) ?: 0 // No visible pixels, unlike valid gray.
        } finally { sample.recycle() }
        if (stopped()) return false
        failed.remove(id)
        return prefs(context).edit().putInt(key(id),result).commit()
    }

    fun color():Int? = if(enabled) active else null
    fun roles(theme:ThemeAppearance) = color()?.let { adaptiveColorRoles(theme,it) } ?: colorRoles(theme)
    fun menuColor(manual:Int):Int = color()?.let { com.luncher.domain.appearance.adaptiveMenuSurface(it,manual) } ?: manual
    fun focusColor(background:Int):Int? = color()?.let { com.luncher.domain.appearance.adaptiveFocus(it,background) }

    class Transition internal constructor(private val from:Int,private val to:Int,private val target:Int?,private val source:Source,
                                          private val request:Long,private val key:PictureId?) {
        fun apply(fraction:Float) {
            if (!enabled || currentSource != source || generation != request || picture != key) return
            active = if (fraction >= 1f) target else mixThemeColor(from,to,fraction)
        }
    }
    /** Only the selected visible source may change the palette. */
    fun transition(context:Context,source:Source,id:PictureId?,manual:Int,visibleArt:Boolean=false):Transition? {
        initialize(context)
        if (!enabled || currentSource != source) return null
        val request=++generation
        picture = id
        pictureVisible=visibleArt
        // A visible image whose source failed is not the same as a screen with no image. Keep
        // neutral while unavailable, never substitute an unrelated manual purple or previous hue.
        val target = id?.let { cached(context,it) } ?: if(visibleArt) NEUTRAL_ARTWORK_ACCENT else null
        if (active == target) return null
        return Transition(active ?: manual,target ?: manual,target,source,request,id)
    }
}
