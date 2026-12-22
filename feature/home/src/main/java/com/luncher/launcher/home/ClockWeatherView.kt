package com.luncher.launcher.home

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.view.View
import com.luncher.domain.weather.WeatherKind
import com.luncher.launcher.ui.WallpaperOutline
import kotlin.math.roundToInt

/** A compact weather column whose total height is the measured visible clock digits. */
internal class ClockWeatherView(context: Context) : View(context) {
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.LEFT }
    private val textInk = Rect()
    private val outline = WallpaperOutline(context)
    private var label = "–°C"
    private var kind = WeatherKind.UNKNOWN
    private var icon = WeatherIcon(kind, android.graphics.Color.WHITE)
    private var clockHeight = 0
    private var iconSize = 0
    private var color = android.graphics.Color.WHITE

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
        textPaint.textSize = clockHeight * 0.40f
        textPaint.getTextBounds(label, 0, label.length, textInk)
        if (textInk.height() > 0) {
            textPaint.textSize *= clockHeight * 0.32f / textInk.height()
            textPaint.getTextBounds(label, 0, label.length, textInk)
        }
        iconSize = (clockHeight - textInk.height() - clockHeight * 0.09f - outline.room).roundToInt().coerceAtLeast(1)
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        setMeasuredDimension(maxOf(iconSize, textInk.width() + outline.room * 2), clockHeight)
    }

    override fun onDraw(canvas: Canvas) {
        val iconLeft = (width - iconSize) / 2
        icon.setBounds(iconLeft, 0, iconLeft + iconSize, iconSize)
        icon.draw(canvas)
        val x = (width - textInk.width()) / 2f - textInk.left
        val baseline = (height - textInk.bottom - outline.room).toFloat()
        outline.under(textPaint) { canvas.drawText(label, x, baseline, textPaint) }
        canvas.drawText(label, x, baseline, textPaint)
    }
}
