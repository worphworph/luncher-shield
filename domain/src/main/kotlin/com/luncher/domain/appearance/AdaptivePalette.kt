package com.luncher.domain.appearance

import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sqrt
import kotlin.math.floor

/**
 * Nimbus-style baseline for comparison: work on a bounded RGB thumbnail (long edge <= 200),
 * normalize brightness/contrast, blur only the sample, then choose the most frequent RGB bin.
 * Separable box filters approximate a Gaussian and area resampling keeps this independent
 * of Pillow/Kodi. No full-resolution image or blurred wallpaper is created or retained.
 */
fun nimbusAccent(pixels:IntArray,width:Int,height:Int):Int? {
    require(width in 1..200 && height in 1..200 && pixels.size==width*height)
    if(pixels.none { it ushr 24 >= 128 }) return null
    fun rgb(r:Int,g:Int,b:Int)=0xff000000.toInt() or (r.coerceIn(0,255) shl 16) or (g.coerceIn(0,255) shl 8) or b.coerceIn(0,255)
    fun red(p:Int)=p ushr 16 and 255
    fun green(p:Int)=p ushr 8 and 255
    fun blue(p:Int)=p and 255
    fun gray(p:Int)=.299*red(p)+.587*green(p)+.114*blue(p)
    fun colorTransform(p:Int,center:Double,amount:Double)=rgb(
        (center+(red(p)-center)*amount).roundToInt(),
        (center+(green(p)-center)*amount).roundToInt(),
        (center+(blue(p)-center)*amount).roundToInt())
    // Transparent icon areas are black in the comparison (as RGB conversion of transparent art).
    var a=IntArray(pixels.size) { if(pixels[it] ushr 24 >= 128) pixels[it] or 0xff000000.toInt() else 0xff000000.toInt() }
    var scratch=IntArray(a.size)
    var mr=0.0; var mg=0.0; var mb=0.0
    var qr=0.0; var qg=0.0; var qb=0.0
    for(p in a) {
        val r=red(p).toDouble(); val g=green(p).toDouble(); val b=blue(p).toDouble()
        mr+=r;mg+=g;mb+=b;qr+=r*r;qg+=g*g;qb+=b*b
    }
    val size=a.size.toDouble()
    mr/=size;mg/=size;mb/=size
    val contrast=(sqrt(.241*(qr/size-mr*mr).coerceAtLeast(0.0)+.691*(qg/size-mg*mg).coerceAtLeast(0.0)+.068*(qb/size-mb*mb).coerceAtLeast(0.0))/100).coerceAtMost(1.0)
    val brightness=(mr+mg+mb)/765
    if(brightness>.7) {
        val reduction=1-(brightness-.7)*.5
        for(i in a.indices) a[i]=colorTransform(a[i],0.0,reduction)
    }
    for(i in a.indices) a[i]=colorTransform(a[i],gray(a[i]),1.2+.08*(1-contrast))

    // O(width*height) clamped edge box blur in each direction; three boxes approximate each Gaussian.
    fun box(radius:Int,horizontal:Boolean) {
        if(radius==0) return
        val lines=if(horizontal)height else width
        val length=if(horizontal)width else height
        val divisor=2*radius+1
        for(line in 0 until lines) {
            fun index(col:Int)=if(horizontal) line*width+col.coerceIn(0,length-1) else col.coerceIn(0,length-1)*width+line
            var r=0;var g=0;var b=0
            for(k in -radius..radius) { val p=a[index(k)]; r+=red(p);g+=green(p);b+=blue(p) }
            for(col in 0 until length) {
                scratch[index(col)]=rgb((r+divisor/2)/divisor,(g+divisor/2)/divisor,(b+divisor/2)/divisor)
                val out=a[index(col-radius)];val next=a[index(col+radius+1)]
                r+=red(next)-red(out);g+=green(next)-green(out);b+=blue(next)-blue(out)
            }
        }
        val old=a;a=scratch;scratch=old
    }
    for(sigma in intArrayOf(10,20,30)) {
        val ideal=sqrt(4.0*sigma*sigma+1)
        var lower=floor(ideal).toInt()
        if(lower%2==0) lower--
        val upper=lower+2
        val lowCount=((12.0*sigma*sigma-3.0*lower*lower-12.0*lower-9.0)/(-4.0*lower-4)).roundToInt().coerceIn(0,3)
        for(i in 0..2) {
            val radius=((if(i<lowCount)lower else upper)-1)/2
            box(radius,true);box(radius,false)
        }
        if(contrast>.5 && width>2 && height>2) {
            a.copyInto(scratch)
            val amount=.15*contrast
            for(y in 1 until height-1) for(x in 1 until width-1) {
                val index=y*width+x;val p=a[index]
                var r=9*red(p);var g=9*green(p);var b=9*blue(p)
                for(dy in -1..1) for(dx in -1..1) if(dx!=0||dy!=0) {
                    val n=a[(y+dy)*width+x+dx];r-=red(n);g-=green(n);b-=blue(n)
                }
                scratch[index]=mixThemeColor(p,rgb(r,g,b),amount.toFloat())
            }
            val old=a;a=scratch;scratch=old
        }
    }
    val meanGray=a.sumOf { gray(it) }/size
    for(i in a.indices) {
        val adjusted=colorTransform(a[i],meanGray,1.04+.04*(1-contrast))
        a[i]=colorTransform(adjusted,gray(adjusted),1.5*(1.05+.15*(1-contrast)))
    }

    // Reduce to 50 x 50 via area averaging where downsampling, then quantize in 10-level RGB bins.
    // Insertion order breaks equal-frequency ties consistently with raster encounter order.
    val bins=LinkedHashMap<Int,Int>()
    for(y in 0 until 50) for(x in 0 until 50) {
        val x0=x*width/50; val x1=((x+1)*width/50).coerceAtLeast(x0+1).coerceAtMost(width)
        val y0=y*height/50; val y1=((y+1)*height/50).coerceAtLeast(y0+1).coerceAtMost(height)
        var r=0;var g=0;var b=0;var count=0
        for(yy in y0 until y1) for(xx in x0 until x1) {
            val p=a[yy*width+xx];r+=red(p);g+=green(p);b+=blue(p);count++
        }
        val key=rgb(r/count/10*10,g/count/10*10,b/count/10*10)
        bins[key]=(bins[key]?:0)+1
    }
    val dominant=bins.maxByOrNull { it.value }?.key ?: return null
    val peak=maxOf(red(dominant),green(dominant),blue(dominant))
    if(peak/255.0>=.65) return dominant
    val target=(peak/255.0+.45).coerceAtMost(1.0)*255
    if(peak==0) return rgb(target.toInt(),target.toInt(),target.toInt())
    val scale=target/peak
    return rgb((red(dominant)*scale).toInt(),(green(dominant)*scale).toInt(),(blue(dominant)*scale).toInt())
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
