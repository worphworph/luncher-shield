package com.luncher.launcher.home

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.media.audiofx.Visualizer
import android.os.Handler
import android.os.Looper
import kotlin.math.sqrt

/** Only reduced FFT magnitudes leave this callback. No recording, persistence, or networking. */
internal class NowPlayingVisualizer(private val context:Context,private val levels:(FloatArray?)->Unit) {
    private var visualizer:Visualizer?=null
    private var active=false
    private var failedForCycle=false
    private var generation=0
    private val main=Handler(Looper.getMainLooper())
    fun permitted()=context.checkSelfPermission(Manifest.permission.RECORD_AUDIO)==PackageManager.PERMISSION_GRANTED
    fun update(wanted:Boolean) {
        if(!wanted || !permitted()) { stop(); failedForCycle=false; return }
        if(active||failedForCycle)return
        active=true
        val token=++generation
        try {
            val effect=Visualizer(0)
            visualizer=effect
            val range=Visualizer.getCaptureSizeRange()
            effect.captureSize=512.coerceIn(range[0],range[1])
            val rate=minOf(Visualizer.getMaxCaptureRate(),18000)
            val result=effect.setDataCaptureListener(object:Visualizer.OnDataCaptureListener {
                override fun onWaveFormDataCapture(v:Visualizer?,bytes:ByteArray?,samplingRate:Int)=Unit
                override fun onFftDataCapture(v:Visualizer?,fft:ByteArray?,samplingRate:Int) {
                    if(fft==null||fft.size<12)return
                    // Android supplies sample rate in mHz; logarithmic frequency bands preserve the music's bass.
                    val bins=FloatArray(20)
                    val count=fft.size/2
                    val hz=samplingRate/1000f
                    if(hz<=0)return
                    for(i in 1 until count) {
                        val frequency=i*hz/fft.size
                        if(frequency<40f||frequency>16000f)continue
                        val index=(kotlin.math.ln((frequency/40f).toDouble())/kotlin.math.ln(400.0)*bins.size).toInt().coerceIn(0,bins.lastIndex)
                        val re=fft[2*i].toFloat()
                        val im=fft[2*i+1].toFloat()
                        bins[index]=maxOf(bins[index],sqrt(re*re+im*im)/128f)
                    }
                    main.post { if(active&&generation==token)levels(bins) }
                }
            },rate,false,true)
            if(result!=Visualizer.SUCCESS || effect.setEnabled(true)!=Visualizer.SUCCESS){stop();failedForCycle=true}
        } catch (_:RuntimeException) { stop();failedForCycle=true }
    }
    fun stop() {
        val effect=visualizer
        if(!active && effect==null)return
        active=false
        generation++
        visualizer=null
        try { effect?.setEnabled(false) } catch (_:RuntimeException) {}
        try { effect?.release() } catch (_:RuntimeException) {}
        levels(null)
    }
}
