package com.luncher.launcher.ui

import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ComposeShader
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.RectF
import android.graphics.Shader
import com.luncher.domain.apps.TileLighting
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.sin

/**
 * Immutable drawing resources for a static light. Created only when the tile's size, source,
 * corners or lighting changes. The low-resolution alpha-only cast shadow is prepared once;
 * each redraw uses the prepared bitmap and clipped cached gradients, without allocations.
 */
internal class TileLightingDecoration(
    style: TileLighting,
    private val rect: RectF,
    private val radius: Float,
    image: Bitmap,
    displayWidth: Int,
    displayHeight: Int,
    artworkOnly: Boolean,
    bareScale: Float,
) {
    private val angle = Math.toRadians(style.direction.toDouble())
    private val lightX = sin(angle).toFloat()
    private val lightY = -cos(angle).toFloat()
    private val shortSide = minOf(rect.width(), rect.height())
    private val artworkAlpha = if (artworkOnly) BitmapShader(image, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).apply {
        val cx = rect.centerX()
        val cy = rect.centerY()
        setLocalMatrix(Matrix().apply {
            setScale(displayWidth.toFloat() / image.width * bareScale, displayHeight.toFloat() / image.height * bareScale)
            postTranslate(cx * (1f - bareScale), cy * (1f - bareScale))
        })
    } else null

    private val surfacePaint = if (style.highlight == 0 && style.shadow == 0) null else
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            // Shade and highlight stay modest even at maximum, to keep the artwork legible.
            val highlight = (style.highlight * 255f * 0.45f / 100f).toInt()
            val shade = (style.shadow * 255f * 0.28f / 100f).toInt()
            val halfSpan = (abs(lightX) * rect.width() + abs(lightY) * rect.height()) / 2f
            val cx = rect.centerX()
            val cy = rect.centerY()
            val gradient = LinearGradient(cx + lightX * halfSpan, cy + lightY * halfSpan,
                cx - lightX * halfSpan, cy - lightY * halfSpan,
                intArrayOf(Color.argb(highlight, 255, 255, 255), 0x00ffffff, Color.TRANSPARENT, Color.argb(shade, 0, 0, 0)),
                floatArrayOf(0f, .45f, .55f, 1f), Shader.TileMode.CLAMP)
            // DST_IN keeps the gradient only where the actual transparent artwork exists.
            shader = artworkAlpha?.let { ComposeShader(gradient, it, PorterDuff.Mode.DST_IN) } ?: gradient
        }

    // A thin, opposing inner bevel gives the existing broad light gradient a hint of depth.
    // The two axes are independent, so diagonal light softly catches both illuminated edges.
    // No new texture or mask: transparent icon artwork uses the existing alpha shader.
    private val horizontalEdgePaint = edgePaint(style, horizontal = true, component = lightX)
    private val verticalEdgePaint = edgePaint(style, horizontal = false, component = lightY)

    private fun edgePaint(style: TileLighting, horizontal: Boolean, component: Float): Paint? {
        val weight = abs(component)
        val span = if (horizontal) rect.width() else rect.height()
        if (weight < .02f || span <= 0f || (style.highlight == 0 && style.shadow == 0)) return null
        val width = (shortSide * .055f / span).coerceIn(.015f, .12f)
        val highlight = (style.highlight * 255f * .16f / 100f * weight).toInt()
        val shade = (style.shadow * 255f * .14f / 100f * weight).toInt()
        if (highlight == 0 && shade == 0) return null
        val toward = if (component > 0f) span / 2f else -span / 2f
        val cx = rect.centerX()
        val cy = rect.centerY()
        val gradient = LinearGradient(
            if (horizontal) cx + toward else cx, if (horizontal) cy else cy + toward,
            if (horizontal) cx - toward else cx, if (horizontal) cy else cy - toward,
            intArrayOf(Color.argb(highlight, 255, 255, 255), 0x00ffffff,
                Color.TRANSPARENT, Color.argb(shade, 0, 0, 0)),
            floatArrayOf(0f, width, 1f - width, 1f), Shader.TileMode.CLAMP
        )
        return Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = artworkAlpha?.let { ComposeShader(gradient, it, PorterDuff.Mode.DST_IN) } ?: gradient
        }
    }

    private val shadowPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
        color = Color.BLACK
        alpha = (style.shadow * 255f / 100f).toInt()
    }
    private val shadowRect = RectF()
    private val shadowMask: Bitmap? = if (style.shadow == 0 || (style.softness == 0 && style.depth == 0)) null else {
        // Cap texture size independently of the source image/Shield resolution. Rounded shapes
        // and transparent icon silhouettes are rasterized into a small mask only once.
        val sampleScale = minOf(1f, MAX_MASK_SIDE / maxOf(rect.width(), rect.height()))
        val base = Bitmap.createBitmap(ceil(rect.width() * sampleScale).toInt().coerceAtLeast(1),
            ceil(rect.height() * sampleScale).toInt().coerceAtLeast(1), Bitmap.Config.ARGB_8888)
        Canvas(base).apply {
            scale(sampleScale, sampleScale)
            translate(-rect.left, -rect.top)
            drawRoundRect(rect, radius, radius, Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.WHITE
                shader = artworkAlpha
            })
        }
        val spread = shortSide * .08f * style.softness / 100f * sampleScale
        val offsets = IntArray(2)
        val blur = Paint().apply {
            if (spread > 0f) maskFilter = BlurMaskFilter(spread, BlurMaskFilter.Blur.NORMAL)
        }
        val result = base.extractAlpha(blur, offsets)
        base.recycle()
        val drop = shortSide * .10f * style.depth / 100f
        val left = rect.left + offsets[0] / sampleScale - lightX * drop
        val top = rect.top + offsets[1] / sampleScale - lightY * drop
        shadowRect.set(left, top, left + result.width / sampleScale, top + result.height / sampleScale)
        result
    }

    val castsShadow: Boolean get() = shadowMask != null

    fun drawShadow(canvas: Canvas) {
        shadowMask?.let { canvas.drawBitmap(it, null, shadowRect, shadowPaint) }
    }

    fun drawSurface(canvas: Canvas) {
        surfacePaint?.let { canvas.drawRoundRect(rect, radius, radius, it) }
        horizontalEdgePaint?.let { canvas.drawRoundRect(rect, radius, radius, it) }
        verticalEdgePaint?.let { canvas.drawRoundRect(rect, radius, radius, it) }
    }

    companion object {
        private const val MAX_MASK_SIDE = 256f
    }
}
