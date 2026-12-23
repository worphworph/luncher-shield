package com.luncher.launcher.settings

import com.luncher.domain.appearance.adaptiveContrast
import com.luncher.domain.appearance.adaptiveForeground
import com.luncher.domain.appearance.mixThemeColor

/** Categorical DATA colors only; menu surfaces and all other UI still use the chosen profile. */
internal object DeviceChartColors {
    // Same hue order in both themes: teal, blue, amber, coral, violet.
    private val onDark=intArrayOf(0xff48c9b0.toInt(),0xff77b4ee.toInt(),0xffe9b968.toInt(),0xffef9188.toInt(),0xffc1a3e8.toInt())
    private val onLight=intArrayOf(0xff177b71.toInt(),0xff326da6.toInt(),0xffa26a18.toInt(),0xffb84f48.toInt(),0xff7957b2.toInt())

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
