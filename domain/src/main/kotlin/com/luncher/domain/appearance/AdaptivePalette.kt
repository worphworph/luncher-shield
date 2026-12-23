package com.luncher.domain.appearance

import kotlin.math.ceil
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.floor

/** Neutral artwork has a deliberate light gray accent, not a manual/previous color. */
const val NEUTRAL_ARTWORK_ACCENT: Int = -2697514 // #FFD6D6D6

/**
 * Measure the dominant visible hue in the whole, unblurred image thumbnail (maximum 200px
 * on either side). Soft chroma weights reject near-black and near-gray casts, but do not
 * erase visible dark reds. Require 15% effective chromatic area before choosing a hue.
 *
 * Each pixel contributes its weight and weighted RGB to all integer-degree centers within
 * 22.5 degrees of its real hue. Circular difference arrays evaluate all 360 overlapping
 * 45-degree windows in O(pixel count + 360), including those crossing red at 0 degrees.
 * Select the highest weight (lowest center breaks ties), preserve its weighted representative
 * RGB hue and saturation, and only raise brightness to the minimum HSV value .65.
 */
fun artworkAccent(pixels:IntArray,width:Int,height:Int):Int? {
    require(width in 1..200 && height in 1..200 && pixels.size==width*height)
    if(pixels.none { (it ushr 24) >= 128 }) return null
    fun smooth(low:Double,high:Double,x:Int):Double {
        val t=((x-low)/(high-low)).coerceIn(0.0,1.0)
        return t*t*(3-2*t)
    }
    val weights=DoubleArray(361)
    val reds=DoubleArray(361)
    val greens=DoubleArray(361)
    val blues=DoubleArray(361)
    var total=0.0
    fun range(lo:Int,hi:Int,w:Double,r:Int,g:Int,b:Int) {
        if(lo>hi) return
        val end=hi+1
        weights[lo]+=w;weights[end]-=w
        reds[lo]+=r*w;reds[end]-=r*w
        greens[lo]+=g*w;greens[end]-=g*w
        blues[lo]+=b*w;blues[end]-=b*w
    }
    for(pixel in pixels) {
        // Transparent padding contributes neutral area, not a fabricated color.
        if((pixel ushr 24)<128) continue
        val r=pixel ushr 16 and 255
        val g=pixel ushr 8 and 255
        val b=pixel and 255
        val peak=maxOf(r,g,b)
        val chroma=peak-minOf(r,g,b)
        val w=smooth(16.0,40.0,peak)*smooth(8.0,28.0,chroma)
        if(w<=0.0 || chroma==0) continue
        total+=w
        val sector=when(peak) {
            r -> (g-b).toDouble()/chroma
            g -> 2+(b-r).toDouble()/chroma
            else -> 4+(r-g).toDouble()/chroma
        }
        val hue=((sector+6)%6)*60
        val lo=ceil(hue-22.5).toInt()
        val hi=floor(hue+22.5).toInt()
        when {
            lo<0 -> { range(lo+360,359,w,r,g,b);range(0,hi,w,r,g,b) }
            hi>=360 -> { range(lo,359,w,r,g,b);range(0,hi-360,w,r,g,b) }
            else -> range(lo,hi,w,r,g,b)
        }
    }
    if(total/pixels.size < .15) return NEUTRAL_ARTWORK_ACCENT

    var bestWeight=0.0;var bestR=0.0;var bestG=0.0;var bestB=0.0
    var w=0.0;var r=0.0;var g=0.0;var b=0.0
    for(center in 0 until 360) {
        w+=weights[center];r+=reds[center];g+=greens[center];b+=blues[center]
        // Account for floating-point summation noise when genuinely equal windows tie.
        if(w>bestWeight+1e-9) { bestWeight=w;bestR=r;bestG=g;bestB=b }
    }
    if(bestWeight<=0.0) return NEUTRAL_ARTWORK_ACCENT
    val avgR=bestR/bestWeight
    val avgG=bestG/bestWeight
    val avgB=bestB/bestWeight
    val peak=maxOf(avgR,avgG,avgB)
    if(peak<=0.0) return NEUTRAL_ARTWORK_ACCENT
    // Uniform channel scaling preserves hue and saturation; no additive value boost.
    val scale=maxOf(1.0,(.65*255)/peak)
    fun channel(value:Double)=(value*scale).roundToInt().coerceIn(0,255)
    return 0xff000000.toInt() or (channel(avgR) shl 16) or (channel(avgG) shl 8) or channel(avgB)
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

/** Relative luminance in sRGB; contrast is based on the actual selected color. */
private fun luminance(color:Int):Double {
    fun channel(shift:Int):Double {
        val v=(color ushr shift and 255)/255.0
        return if(v<=.04045) v/12.92 else ((v+.055)/1.055).pow(2.4)
    }
    return .2126*channel(16)+.7152*channel(8)+.0722*channel(0)
}
fun adaptiveContrast(a:Int,b:Int):Double {
    val x=luminance(a); val y=luminance(b)
    return (maxOf(x,y)+.05)/(minOf(x,y)+.05)
}
/** Nimbus prefers white text on borderline shades. Retain the preference only if legible. */
fun adaptiveForeground(color:Int):Int {
    val white=0xffffffff.toInt(); val dark=0xff141515.toInt();val black=0xff000000.toInt()
    val wc=adaptiveContrast(white,color);val dc=adaptiveContrast(dark,color)
    return if(wc>=dc*.42 && wc>=4.5) white
        else if(dc>=4.5) dark
        else if(wc>=adaptiveContrast(black,color)) white else black
}

/** Multiplication by the dark neutral texture used by Nimbus's dialogs. */
private fun tint(accent:Int,amount:Double):Int {
    fun channel(shift:Int)=((accent ushr shift and 255)*amount).roundToInt().coerceIn(0,255) shl shift
    return 0xff000000.toInt() or channel(16) or channel(8) or channel(0)
}

/** Nimbus focus and selector use the sampled RGB itself, with no additional saturation or whitening. */
@Suppress("UNUSED_PARAMETER")
fun adaptiveFocus(accent:Int,background:Int):Int = accent or 0xff000000.toInt()

/** Dark dialogs follow the same 31/255 texture multiplication as Nimbus.
 * Keep intentionally light user menus light rather than silently replacing their chosen mode. */
fun adaptiveMenuSurface(accent:Int,manual:Int):Int {
    val level=maxOf(manual ushr 16 and 255,manual ushr 8 and 255,manual and 255)/255.0
    if(level<=.65) return tint(accent,31.0/255)
    val neutral=(level*255).roundToInt()
    val gray=0xff000000.toInt() or (neutral shl 16) or (neutral shl 8) or neutral
    return mixThemeColor(gray,accent,.12f)
}

fun adaptiveColorRoles(theme:ThemeAppearance,accent:Int):ColorRoles {
    val base=colorRoles(theme.copy(customAccent=accent))
    val dark=theme.mode==ThemeMode.DARK
    fun surface(weight:Double,lightWeight:Float)=if(dark) tint(accent,weight)
        else mixThemeColor(0xfffafafa.toInt(),accent,lightWeight)
    val focus=adaptiveFocus(accent,base.surface)
    val focusText=adaptiveForeground(focus)
    val pressed=mixThemeColor(focus,focusText,.10f)
    val pressedSafe=if(adaptiveContrast(pressed,focusText)>=4.5) pressed else focus
    return base.copy(
        screen=surface(.10,.08f),surface=surface(31.0/255,.12f),surfaceHigh=surface(.18,.17f),surfaceHighest=surface(.24,.22f),
        primary=focus,onPrimary=focusText,
        inverseSurface=focus,inverseSurfacePressed=pressedSafe,inverseOnSurface=focusText,
    )
}
