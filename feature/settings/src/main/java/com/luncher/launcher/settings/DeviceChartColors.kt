package com.luncher.launcher.settings

import com.luncher.domain.appearance.adaptiveContrast
import com.luncher.domain.appearance.adaptiveForeground
import com.luncher.domain.appearance.mixThemeColor

/** Categorical DATA colors only; menu surfaces and all other UI still use the chosen profile. */
internal object DeviceChartColors {
    // Same hue order in both themes: teal, blue, amber, coral, violet.
    private val onDark=intArrayOf(0xff48c9b0.toInt(),0xff77b4ee.toInt(),0xffe9b968.toInt(),0xffef9188.toInt(),0xffc1a3e8.toInt(),0xff8bd58b.toInt(),0xffee99c9.toInt(),0xff7ed7df.toInt(),0xfff1cf83.toInt(),0xffa8b8ff.toInt(),0xffe8ad80.toInt(),0xffb6dc8a.toInt(),0xffd99eea.toInt(),0xff8bc2ad.toInt(),0xffe8adab.toInt(),0xff9cb7db.toInt(),0xffdfc6a3.toInt(),0xffb0a5cf.toInt())
    private val onLight=intArrayOf(0xff177b71.toInt(),0xff326da6.toInt(),0xffa26a18.toInt(),0xffb84f48.toInt(),0xff7957b2.toInt(),0xff487b37.toInt(),0xffad477f.toInt(),0xff327986.toInt(),0xff98701f.toInt(),0xff555fa1.toInt(),0xffa85f32.toInt(),0xff668335.toInt(),0xff9657a3.toInt(),0xff397d62.toInt(),0xffb16762.toInt(),0xff486c99.toInt(),0xff8a7048.toInt(),0xff655d8c.toInt())

    fun category(background:Int,index:Int,other:Boolean=false):Int {
        val foreground=adaptiveForeground(background)
        val darkBackground=foreground==0xffffffff.toInt()
        val colors=if(darkBackground) onDark else onLight
        val base=if(other) {
            if(darkBackground) 0xffa4a4a4.toInt() else 0xff626262.toInt()
        } else colors[index.coerceAtLeast(0)%colors.size]
        if(adaptiveContrast(base,background)>=3.0) return base
        // Preserve the categorical hue as far as possible, correcting only its readable tone.
        for(step in 1..10) {
            val adjusted=mixThemeColor(base,foreground,step/10f)
            if(adaptiveContrast(adjusted,background)>=3.0) return adjusted
        }
        return foreground
    }
}
