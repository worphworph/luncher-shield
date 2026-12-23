package com.luncher.domain.appearance

import kotlin.math.abs
import kotlin.math.roundToInt

/** Pick a chromatic color from a small sample of the whole picture, ignoring neutral backgrounds. */
fun wallpaperAccent(pixels: IntArray): Int? {
    val bins = 24
    val weights = DoubleArray(bins)
    val reds = DoubleArray(bins)
    val greens = DoubleArray(bins)
    val blues = DoubleArray(bins)
    var useful = 0
    for (p in pixels) {
        if ((p ushr 24) < 128) continue
        val r = (p ushr 16 and 255) / 255.0
        val g = (p ushr 8 and 255) / 255.0
        val b = (p and 255) / 255.0
        val hi = maxOf(r,g,b)
        val lo = minOf(r,g,b)
        val chroma = hi - lo
        if (hi < .14 || chroma < .09 || chroma / hi < .20) continue
        val hue = when (hi) {
            r -> (g-b)/chroma
            g -> 2+(b-r)/chroma
            else -> 4+(r-g)/chroma
        }.let { (it+6)%6 }
        val bin = (hue / 6 * bins).toInt().coerceIn(0,bins-1)
        val weight = chroma * (0.55 + hi*.45)
        useful++
        weights[bin] += weight
        reds[bin] += r*weight; greens[bin] += g*weight; blues[bin] += b*weight
    }
    if (useful < maxOf(12, pixels.size / 200)) return null
    fun neighbor(i:Int, d:Int) = (i+d+bins)%bins
    val best = weights.indices.maxByOrNull { i -> weights[i]+.5*(weights[neighbor(i,-1)]+weights[neighbor(i,1)]) } ?: return null
    var total = 0.0; var r = 0.0; var g = 0.0; var b = 0.0
    for (d in -1..1) {
        val i = neighbor(best,d)
        total += weights[i]; r += reds[i]; g += greens[i]; b += blues[i]
    }
    if (total <= 0) return null
    r /= total; g /= total; b /= total
    val peak = maxOf(r,g,b)
    // Keep the hue, brighten muted/dark colors enough to remain visible on a TV.
    val v = peak.coerceIn(.68,.93)
    val scale = v / peak
    fun channel(x:Double) = (x*scale*255).roundToInt().coerceIn(0,255)
    return 0xff000000.toInt() or (channel(r) shl 16) or (channel(g) shl 8) or channel(b)
}

/** Linear channel interpolation shared by all visual components during a wallpaper transition. */
fun mixThemeColor(from: Int, to: Int, fraction: Float): Int {
    val f = fraction.coerceIn(0f,1f)
    fun channel(shift:Int): Int {
        val a = from ushr shift and 255; val b = to ushr shift and 255
        return (a + (b-a)*f).roundToInt().coerceIn(0,255) shl shift
    }
    return channel(24) or channel(16) or channel(8) or channel(0)
}

/** Tinted surfaces, accent and inverse selection with fixed high-contrast foregrounds. */
fun adaptiveColorRoles(theme: ThemeAppearance, accent: Int): ColorRoles {
    val base = colorRoles(theme.copy(customAccent = accent))
    val black = 0xff000000.toInt()
    val white = 0xffffffff.toInt()
    fun tone(neutral:Int, weight:Float) = mixThemeColor(neutral, accent, weight)
    return if (theme.mode == ThemeMode.DARK) base.copy(
        screen = tone(0xff101418.toInt(), .12f),
        surface = tone(0xff181c20.toInt(), .18f),
        surfaceHigh = tone(0xff23272b.toInt(), .21f),
        surfaceHighest = tone(0xff30343a.toInt(), .24f),
        inverseSurface = tone(white,.32f),
        inverseSurfacePressed = tone(0xffd8d8d8.toInt(),.32f),
        inverseOnSurface = black,
    ) else base.copy(
        screen = tone(0xfff3f5f8.toInt(), .09f),
        surface = tone(white, .12f),
        surfaceHigh = tone(0xffe8ecf1.toInt(), .15f),
        surfaceHighest = tone(0xffdce2e9.toInt(), .17f),
        inverseSurface = tone(black,.34f),
        inverseSurfacePressed = tone(0xff303030.toInt(),.34f),
        inverseOnSurface = white,
    )
}
