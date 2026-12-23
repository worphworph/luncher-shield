package com.luncher.launcher.home

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.drawable.Drawable
import android.os.SystemClock
import com.luncher.domain.appearance.focusPulseOpacity

/** The same accent and breathing cycle as tile frames, on the circular icon highlights. */
internal class IconFocusPulse(
    private var accent: Int,
    opacity: Int,
    private val animated: Boolean,
) : Drawable() {
    private val opacityPercent = opacity.coerceIn(0,100)
    private val configuredAlpha get() = Color.alpha(accent) * opacityPercent / 100
    fun updateAccent(color:Int) { if (accent != color) { accent = color; invalidateSelf() } }
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val oval = RectF()
    private var focused = false
    private var started = 0L
    private var drawableAlpha = 255
    private val nextFrame = Runnable { invalidateSelf() }

    override fun isStateful() = true

    override fun onStateChange(state: IntArray): Boolean {
        val next = android.R.attr.state_focused in state
        if (next == focused) return false
        focused = next
        unscheduleSelf(nextFrame)
        if (focused) started = SystemClock.uptimeMillis()
        invalidateSelf()
        return true
    }

    override fun draw(canvas: Canvas) {
        if (!focused || configuredAlpha == 0 || !isVisible) return
        val now = SystemClock.uptimeMillis()
        paint.color = accent
        val pulse = if (animated) focusPulseOpacity(now - started) else 1f
        paint.alpha = (configuredAlpha * drawableAlpha / 255f * pulse).toInt().coerceIn(0,255)
        oval.set(bounds)
        canvas.drawOval(oval, paint)
        if (animated) {
            unscheduleSelf(nextFrame)
            scheduleSelf(nextFrame, now + 33L)
        }
    }

    override fun setAlpha(alpha: Int) { drawableAlpha = alpha.coerceIn(0,255); invalidateSelf() }
    override fun setColorFilter(colorFilter: ColorFilter?) { paint.colorFilter = colorFilter; invalidateSelf() }
    @Deprecated("Required by the legacy Drawable API")
    override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
}
