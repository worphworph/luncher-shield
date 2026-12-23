package com.luncher.launcher.apps

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import java.util.Calendar
import java.util.Locale

/** Lightweight live calendar artwork, drawn at the same size as other icons. */
internal fun drawDynamicCalendar(canvas: Canvas, width: Int, height: Int, date: Calendar = Calendar.getInstance()) {
    val size = minOf(width, height).toFloat()
    if (size <= 0f) return
    canvas.save()
    canvas.translate((width - size) / 2f, (height - size) / 2f)
    canvas.scale(size / 100f, size / 100f)
    val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    val card = RectF(4f, 4f, 96f, 96f)
    paint.color = 0xfff4f5f7.toInt()
    canvas.drawRoundRect(card, 12f, 12f, paint)
    val header = android.graphics.Path().apply {
        addRoundRect(RectF(4f, 4f, 96f, 33f), floatArrayOf(12f,12f,12f,12f,0f,0f,0f,0f), android.graphics.Path.Direction.CW)
    }
    paint.color = 0xff35465e.toInt()
    canvas.drawPath(header, paint)
    paint.textAlign = Paint.Align.CENTER
    paint.typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    paint.color = Color.WHITE
    paint.textSize = 13f
    val month = date.getDisplayName(Calendar.MONTH, Calendar.SHORT, Locale.getDefault()).orEmpty()
        .uppercase(Locale.getDefault())
    if (month.isNotBlank()) canvas.drawText(month, 50f, 23f, paint)
    paint.color = 0xff1d2634.toInt()
    paint.typeface = Typeface.create("sans-serif", Typeface.BOLD)
    paint.textSize = 48f
    val day = String.format(Locale.getDefault(), "%d", date.get(Calendar.DAY_OF_MONTH))
    val baseline = 62f - (paint.ascent() + paint.descent()) / 2f
    canvas.drawText(day, 50f, baseline, paint)
    canvas.restore()
}
