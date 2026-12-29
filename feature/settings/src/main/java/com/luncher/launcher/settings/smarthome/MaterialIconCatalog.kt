package com.luncher.launcher.settings.smarthome

import android.content.Context
import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.Drawable

/**
 * Local static Google Material Icons Outlined catalog. Names and codepoints are loaded on demand.
 * Google material-design-icons c1eb6286e18cd49bec9f243e5d38a6712fcdbb0b (Apache 2.0).
 */
internal object MaterialIconCatalog {
    data class Entry(val name:String,val codepoint:Int) {
        val title get()=name.replace('_',' ')
    }
    @Volatile private var cached:List<Entry>?=null
    @Volatile private var font:Typeface?=null
    fun entries(context:Context):List<Entry> = cached ?: synchronized(this) {
        cached ?: runCatching {
            context.assets.open("MaterialIconsOutlined-Regular.codepoints").bufferedReader().useLines { lines ->
                lines.mapNotNull { line ->
                    val p=line.trim().split(Regex("\\s+"))
                    if(p.size!=2 || !p[0].matches(Regex("[a-z0-9_]{1,100}"))) null
                    else p[1].toIntOrNull(16)?.let { Entry(p[0],it) }
                }.distinctBy { it.name }.toList()
            }
        }.getOrDefault(emptyList()).also { cached=it }
    }
    fun search(context:Context,query:String):List<Entry> {
        val words=query.trim().lowercase(java.util.Locale.ROOT).split(Regex("[ _-]+")).filter { it.isNotBlank() }
        return entries(context).filter { e -> words.all { it in e.name } }
    }
    fun drawable(context:Context,name:String,color:Int):Drawable? {
        if(name.isBlank()) return null
        val item=entries(context).firstOrNull { it.name==name } ?: return null
        val typeface=font ?: synchronized(this) {
            font ?: runCatching { Typeface.createFromAsset(context.assets,"MaterialIconsOutlined-Regular.otf") }.getOrNull()?.also { font=it }
        } ?: return null
        return Glyph(String(Character.toChars(item.codepoint)),typeface,color)
    }
    private class Glyph(private val glyph:String,typeface:Typeface,color:Int):Drawable() {
        private val paint=Paint(Paint.ANTI_ALIAS_FLAG).apply {
            this.typeface=typeface;this.color=color;textAlign=Paint.Align.CENTER
        }
        override fun draw(canvas:Canvas) {
            paint.textSize=minOf(bounds.width(),bounds.height()).toFloat()
            val m=paint.fontMetrics
            canvas.drawText(glyph,bounds.exactCenterX(),bounds.exactCenterY()-(m.ascent+m.descent)/2f,paint)
        }
        override fun setAlpha(alpha:Int) { paint.alpha=alpha;invalidateSelf() }
        override fun setColorFilter(filter:ColorFilter?) { paint.colorFilter=filter;invalidateSelf() }
        @Suppress("DEPRECATION","OVERRIDE_DEPRECATION") override fun getOpacity()=PixelFormat.TRANSLUCENT
    }
}
