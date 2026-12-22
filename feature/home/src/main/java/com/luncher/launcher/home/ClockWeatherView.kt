package com.luncher.launcher.home

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.Typeface
import android.view.View
import com.luncher.domain.weather.WeatherKind
import com.luncher.launcher.ui.WallpaperOutline
import kotlin.math.roundToInt

/** A compact horizontal weather row, scaled to the visible clock digits. */
internal class ClockWeatherView(context: Context) : View(context) {
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.LEFT; typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL) }
    private val textInk = Rect()
    private val outline = WallpaperOutline(context)
    private var label = "–°C"
    private var kind = WeatherKind.UNKNOWN
    private var icon = WeatherIcon(kind, android.graphics.Color.WHITE)
    private var clockHeight = 0
    private var iconSize = 0
    private var gap = 0
    private var color = android.graphics.Color.WHITE

    fun setTypeface(typeface: Typeface) { textPaint.typeface = typeface; requestLayout() }

    fun update(kind: WeatherKind, label: String) {
        if (this.kind != kind) {
            this.kind = kind
            icon = WeatherIcon(kind, color)
        }
        this.label = label
        requestLayout()
        invalidate()
    }

    fun setClockHeight(height: Int, color: Int) {
        clockHeight = height.coerceAtLeast(1)
        if (this.color != color) {
            this.color = color
            icon = WeatherIcon(kind, color)
        }
        textPaint.color = color
        textPaint.textSize = clockHeight * 0.63f
        textPaint.getTextBounds(label, 0, label.length, textInk)
        if (textInk.height() > 0) {
            textPaint.textSize *= clockHeight * 0.50f / textInk.height()
            textPaint.getTextBounds(label, 0, label.length, textInk)
        }
        iconSize = (clockHeight * 0.70f).roundToInt().coerceAtLeast(1)
        gap = (clockHeight * 0.14f).roundToInt().coerceAtLeast(2)
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        setMeasuredDimension(iconSize + gap + textInk.width() + outline.room * 2, maxOf(iconSize, textInk.height() + outline.room * 2))
    }

    override fun onDraw(canvas: Canvas) {
        val iconTop = (height - iconSize) / 2
        icon.setBounds(0, iconTop, iconSize, iconTop + iconSize)
        icon.draw(canvas)
        val x = (iconSize + gap + outline.room - textInk.left).toFloat()
        val baseline = (height - textInk.height()) / 2f - textInk.top
        outline.under(textPaint) { canvas.drawText(label, x, baseline, textPaint) }
        canvas.drawText(label, x, baseline, textPaint)
    }
}
