package com.luncher.launcher.settings

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.view.View
import com.luncher.domain.appearance.NowPlayingAppearance
import com.luncher.domain.appearance.nowPlayingSlot

/** Illustrative header preview; never reads another application's session. Same position/scale geometry. */
internal class NowPlayingPreview(context: Context) : View(context) {
    var config = NowPlayingAppearance()
        set(value) { field = value; invalidate() }
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val box = RectF()
    override fun onDraw(c: Canvas) {
        super.onDraw(c)
        val density = resources.displayMetrics.density
        val scale = width / (760f*density)
        if (scale <= 0) return
        c.save()
        c.scale(scale, scale)
        val w = width/scale
        val h = height/scale
        fun block(left: Float, top: Float, right: Float, bottom: Float, color: Int) {
            paint.color = color
            box.set(left,top,right,bottom)
            c.drawRoundRect(box, 5*density, 5*density, paint)
        }
        fun text(t: String, x: Float, y: Float, size: Float, color: Int) {
            paint.color = color
            paint.textSize = size*density
            c.drawText(t,x,y,paint)
        }
        block(0f,0f,w,h,0xff171717.toInt())
        val logoW = 120*density
        val top = 20*density
        block(8*density,top,logoW,top+40*density,0xff486541.toInt())
        text("LOGO",21*density,top+25*density,15f,Color.WHITE)
        val available = (w-logoW-230*density).toInt()
        val slot = nowPlayingSlot(available,density,config)
        if (slot != null) {
            val l = logoW+slot.left
            val t = top+slot.top
            val bh = slot.height-16*density
            block(l,t,l+slot.contentWidth,t+bh,0xff353535.toInt())
            val cover = bh-8*density
            block(l+4*density,t+4*density,l+4*density+cover,t+4*density+cover,0xff557c8e.toInt())
            val tx=l+cover+9*density
            text("Sample track",tx,t+bh*0.44f,13f,Color.WHITE)
            text("Artist · ▶",tx,t+bh*0.78f,11f,0xffdddddd.toInt())
        }
        text("12:45",w-190*density,top+28*density,20f,Color.WHITE)
        text("⚙",w-45*density,top+28*density,20f,Color.WHITE)
        c.restore()
    }
}
