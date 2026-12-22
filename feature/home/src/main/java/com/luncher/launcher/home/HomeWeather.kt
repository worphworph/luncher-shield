package com.luncher.launcher.home

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.drawable.Drawable
import android.os.Handler
import android.os.Looper
import com.luncher.domain.weather.WeatherKind
import com.luncher.launcher.settings.WeatherApi
import com.luncher.launcher.settings.WeatherForecast
import com.luncher.launcher.settings.WeatherLocation
import com.luncher.launcher.settings.WeatherPreferences

/** No service, location permission or continuous polling. A fetch runs only while home is visible;
 * one bounded request may finish on stopping, but won't update a hidden view or schedule another.
 */
internal class HomeWeather(context: Context, private val show: (WeatherLocation?, WeatherForecast?) -> Unit) {
    private val context = context.applicationContext
    private val main = Handler(Looper.getMainLooper())
    private var started = false
    private var generation = 0
    private var busy = false
    private val refresh = Runnable { refresh() }

    fun start() {
        stop()
        started = true
        refresh()
    }

    fun stop() {
        started = false
        generation++
        busy = false
        main.removeCallbacks(refresh)
    }

    private fun refresh() {
        if (!started || busy) return
        val location = WeatherPreferences.read(context)
        if (location == null) {
            show(null, null)
            return
        }
        val cached = WeatherPreferences.readReading(context, location)
        show(location, cached?.first)
        val remaining = cached?.second?.let { REFRESH_MS - (System.currentTimeMillis() - it) } ?: 0
        if (remaining > 0) {
            main.postDelayed(refresh, remaining)
            return
        }
        val token = generation
        busy = true
        Thread {
            val forecast = runCatching { WeatherApi.forecast(location) }.getOrNull()
            main.post {
                if (!started || generation != token) return@post
                busy = false
                if (WeatherPreferences.read(context) != location) {
                    refresh()
                    return@post
                }
                if (forecast != null) {
                    WeatherPreferences.saveReading(context, location, forecast)
                    show(location, forecast)
                }
                main.postDelayed(refresh, if (forecast == null) RETRY_MS else REFRESH_MS)
            }
        }.apply { name = "home-weather"; isDaemon = true }.start()
    }

    private companion object {
        const val REFRESH_MS = 30 * 60 * 1000L
        const val RETRY_MS = 15 * 60 * 1000L
    }
}

/** Tiny vector weather symbol, rendered monochrome with a dark halo on every wallpaper.
 * It is not a bitmap and is only redrawn when forecast or layout changes.
 */
internal class WeatherIcon(private val kind: WeatherKind, private val color: Int) : Drawable() {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private var opacity = 255

    override fun draw(canvas: Canvas) {
        val save = canvas.save()
        canvas.translate(bounds.left.toFloat(), bounds.top.toFloat())
        canvas.scale(bounds.width() / 24f, bounds.height() / 24f)
        // Stroke each complete symbol twice for contrast, without raster allocations.
        paint.color = Color.BLACK
        paint.alpha = opacity * 3 / 4
        paint.strokeWidth = 3.1f
        symbol(canvas)
        paint.color = color
        paint.alpha = opacity
        paint.strokeWidth = 1.7f
        symbol(canvas)
        canvas.restoreToCount(save)
    }

    private fun symbol(canvas: Canvas) {
        fun line(x: Float, y: Float, x2: Float, y2: Float) = canvas.drawLine(x, y, x2, y2, paint)
        fun sun(cx: Float, cy: Float, radius: Float) {
            canvas.drawCircle(cx, cy, radius, paint)
            for (i in 0 until 8) {
                val rad = i * Math.PI / 4
                val dx = kotlin.math.cos(rad).toFloat()
                val dy = kotlin.math.sin(rad).toFloat()
                line(cx + dx * (radius + 2), cy + dy * (radius + 2), cx + dx * (radius + 4), cy + dy * (radius + 4))
            }
        }
        fun cloud(low: Float = 16f) {
            val path = Path().apply {
                moveTo(6f, low)
                cubicTo(1f, low, 2f, low - 8, 8f, low - 7)
                cubicTo(9f, low - 14, 17f, low - 13, 18f, low - 7)
                cubicTo(25f, low - 7, 24f, low, 18f, low)
                close()
            }
            canvas.drawPath(path, paint)
        }
        when (kind) {
            WeatherKind.SUN -> sun(12f, 12f, 5f)
            WeatherKind.MOON -> {
                val path = Path().apply {
                    moveTo(15f, 3f)
                    cubicTo(1f, 0f, 0f, 21f, 15f, 21f)
                    cubicTo(19f, 20f, 21f, 17f, 21f, 14f)
                    cubicTo(10f, 17f, 8f, 8f, 15f, 3f)
                }
                canvas.drawPath(path, paint)
            }
            WeatherKind.PARTLY_CLOUDY -> {
                sun(9f, 8f, 3f)
                cloud(20f)
            }
            WeatherKind.CLOUD -> cloud(18f)
            WeatherKind.FOG -> {
                cloud(14f)
                line(4f, 18f, 20f, 18f)
                line(6f, 22f, 18f, 22f)
            }
            WeatherKind.RAIN -> {
                cloud(14f)
                for (x in listOf(7f, 13f, 19f)) line(x, 17f, x - 2f, 22f)
            }
            WeatherKind.SNOW -> {
                cloud(14f)
                for (x in listOf(7f, 16f)) {
                    line(x - 2f, 19f, x + 2f, 19f)
                    line(x, 17f, x, 21f)
                }
            }
            WeatherKind.THUNDER -> {
                cloud(14f)
                line(13f, 15f, 9f, 19f)
                line(9f, 19f, 14f, 19f)
                line(14f, 19f, 11f, 23f)
            }
            WeatherKind.UNKNOWN -> line(8f, 12f, 16f, 12f)
        }
    }

    override fun setAlpha(alpha: Int) { opacity = alpha; invalidateSelf() }
    override fun setColorFilter(colorFilter: ColorFilter?) { paint.colorFilter = colorFilter; invalidateSelf() }
    @Deprecated("Required by the legacy Drawable API")
    override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
}
