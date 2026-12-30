package com.luncher.launcher.settings.smarthome

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Rect
import android.graphics.drawable.Drawable
import android.widget.Button

/**
 * A normal focusable Button with its existing text layout, styles, and accessibility semantics.
 * Its compound icon and actual text ink are drawn as one visually centered vertical group.
 * Measure icon ink only when the drawable/size changes, never every frame.
 */
internal class CenteredShortcutButton(context:Context,private val requestedGap:Int):Button(context) {
    private var lastIcon:Drawable?=null
    private var lastSize=0 to 0
    private var ink=Rect()
    private val textInk=Rect()

    private fun iconInk(icon:Drawable):Rect {
        val w=icon.bounds.width();val h=icon.bounds.height()
        if(icon===lastIcon && lastSize==(w to h)) return ink
        lastIcon=icon;lastSize=w to h
        if(w<=0 || h<=0) return Rect()
        val image=Bitmap.createBitmap(w,h,Bitmap.Config.ARGB_8888)
        val canvas=Canvas(image);canvas.translate(-icon.bounds.left.toFloat(),-icon.bounds.top.toFloat())
        icon.draw(canvas)
        val pixels=IntArray(w*h);image.getPixels(pixels,0,w,0,0,w,h);image.recycle()
        var l=w;var t=h;var r=0;var b=0
        for(y in 0 until h) for(x in 0 until w) if((pixels[y*w+x] ushr 24)>=32) {
            l=minOf(l,x);t=minOf(t,y);r=maxOf(r,x+1);b=maxOf(b,y+1)
        }
        ink=if(r>l && b>t) Rect(l,t,r,b) else Rect(0,0,w,h)
        return ink
    }

    private var measuredLayout:android.text.Layout?=null
    private var measuredText:String?=null
    private var textTop=Int.MAX_VALUE
    private var textBottom=Int.MIN_VALUE
    private fun prepareTextInk(lines:android.text.Layout) {
        val source=lines.text.toString()
        if(measuredLayout===lines && measuredText==source) return
        measuredLayout=lines;measuredText=source
        textTop=Int.MAX_VALUE;textBottom=Int.MIN_VALUE
        // TextView supplies actual wrapping, ellipsis and baselines. Measure drawn glyphs per line.
        for(line in 0 until lines.lineCount) {
            val from=lines.getLineStart(line);val end=lines.getLineVisibleEnd(line)
            if(end<=from) continue
            var label=source.substring(from,end)
            if(lines.getEllipsisCount(line)>0) label=label.take(lines.getEllipsisStart(line))+"…"
            lines.paint.getTextBounds(label,0,label.length,textInk)
            if(!textInk.isEmpty) {
                textTop=minOf(textTop,lines.getLineBaseline(line)+textInk.top)
                textBottom=maxOf(textBottom,lines.getLineBaseline(line)+textInk.bottom)
            }
        }
    }
    override fun onLayout(changed:Boolean,l:Int,t:Int,r:Int,b:Int) {
        super.onLayout(changed,l,t,r,b)
        compoundDrawables[1]?.let(::iconInk)
        layout?.let(::prepareTextInk)
    }
    override fun onDraw(canvas:Canvas) {
        val icon=compoundDrawables[1]
        val lines=layout
        if(icon==null || lines==null || lines.lineCount==0) {super.onDraw(canvas);return}
        val visible=iconInk(icon)
        prepareTextInk(lines)
        if(textBottom<=textTop || visible.isEmpty) {super.onDraw(canvas);return}
        val textHeight=textBottom-textTop
        val available=(height-paddingTop-paddingBottom).coerceAtLeast(1)
        // Keep the text fully visible; clamp gap and, only if necessary, icon to available space.
        val iconScale=minOf(1f,((available-textHeight).coerceAtLeast(1)).toFloat()/visible.height())
        val iconHeight=visible.height()*iconScale
        val gap=requestedGap.toFloat().coerceIn(0f,(available-textHeight-iconHeight).coerceAtLeast(0f))
        val group=iconHeight+gap+textHeight
        val top=(height-group)/2f
        val cx=(paddingLeft+width-paddingRight)/2f
        val save=canvas.save()
        canvas.translate(cx-visible.exactCenterX()*iconScale,top-visible.top*iconScale)
        canvas.scale(iconScale,iconScale)
        canvas.translate(-icon.bounds.left.toFloat(),-icon.bounds.top.toFloat())
        icon.draw(canvas)
        canvas.restoreToCount(save)
        val textSave=canvas.save()
        canvas.translate(compoundPaddingLeft.toFloat(),top+iconHeight+gap-textTop)
        lines.paint.color=currentTextColor
        lines.draw(canvas)
        canvas.restoreToCount(textSave)
    }
}
