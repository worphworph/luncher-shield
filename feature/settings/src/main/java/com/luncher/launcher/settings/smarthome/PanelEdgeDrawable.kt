package com.luncher.launcher.settings.smarthome

import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.Outline
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Region
import android.graphics.drawable.Drawable
import android.os.Build

/**
 * Keeps the original rounded gradient/stroke outside the narrow straight right-edge strip.
 * The alternate draw has the same fill and radius with only the right stroke alpha changed.
 * Using the fill outline prevents a half-stroke inset clipping the flush edge at zero opacity.
 */
internal class PanelEdgeDrawable(
    private val normal:Drawable,
    private val right:Drawable,
    private val fillOutline:Drawable,
    private val radiusPx:Float,
    private val strokePx:Int
):Drawable() {
    private val rightStrip=RectF()
    override fun onBoundsChange(bounds:Rect) {
        super.onBoundsChange(bounds)
        normal.bounds=bounds;right.bounds=bounds;fillOutline.bounds=bounds
        val strip=panelRightEdgeStrip(bounds.left,bounds.top,bounds.right,bounds.bottom,radiusPx,strokePx)
        rightStrip.set(strip.left,strip.top,strip.right,strip.bottom)
    }

    @Suppress("DEPRECATION")
    override fun draw(canvas:Canvas) {
        if(rightStrip.isEmpty) {normal.draw(canvas);return}
        val outside=canvas.save()
        if(Build.VERSION.SDK_INT>=26) canvas.clipOutRect(rightStrip)
        else canvas.clipRect(rightStrip,Region.Op.DIFFERENCE)
        normal.draw(canvas)
        canvas.restoreToCount(outside)

        val inside=canvas.save()
        canvas.clipRect(rightStrip)
        right.draw(canvas)
        canvas.restoreToCount(inside)
    }
    override fun getOutline(outline:Outline) {fillOutline.getOutline(outline)}
    override fun setAlpha(alpha:Int) {
        normal.alpha=alpha;right.alpha=alpha;fillOutline.alpha=alpha;invalidateSelf()
    }
    override fun setColorFilter(colorFilter:ColorFilter?) {
        normal.colorFilter=colorFilter;right.colorFilter=colorFilter;fillOutline.colorFilter=colorFilter;invalidateSelf()
    }
    @Suppress("DEPRECATION","OVERRIDE_DEPRECATION") override fun getOpacity():Int=PixelFormat.TRANSLUCENT
}

internal data class PanelEdgeStrip(val left:Float,val top:Float,val right:Float,val bottom:Float)
internal fun panelRightEdgeStrip(left:Int,top:Int,right:Int,bottom:Int,radiusPx:Float,strokePx:Int):PanelEdgeStrip {
    val tangent=maxOf(radiusPx,strokePx.toFloat())
    return PanelEdgeStrip(maxOf(left.toFloat(),right-strokePx*2f),top+tangent,right.toFloat(),bottom-tangent)
}
