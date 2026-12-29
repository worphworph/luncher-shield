package com.luncher.launcher.settings.smarthome

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Handler
import android.os.Looper

/** One explicit, bounded mDNS discovery; no subnet scanning, periodic discovery, or internet lookup. */
internal class LanDiscovery(context:Context) {
    data class Found(val name:String,val ip:String)
    private val nsd=context.getSystemService(Context.NSD_SERVICE) as NsdManager
    private val main=Handler(Looper.getMainLooper())
    private var listener:NsdManager.DiscoveryListener?=null
    private var generation=0
    private var resolving=false
    private val queue=ArrayDeque<NsdServiceInfo>()
    private val found=linkedMapOf<String,Found>()
    fun discover(type:String,result:(List<Found>)->Unit) {
        require(type in listOf("_hue._tcp.","_philipstv_rpc._tcp.","_airplay._tcp."))
        cancel();val id=++generation;found.clear()
        fun finish() { if(id!=generation) return;val items=found.values.toList();cancel();result(items) }
        val l=object:NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(serviceType:String)=Unit
            override fun onStartDiscoveryFailed(serviceType:String,errorCode:Int) { main.post { finish() } }
            override fun onStopDiscoveryFailed(serviceType:String,errorCode:Int)=Unit
            override fun onDiscoveryStopped(serviceType:String)=Unit
            override fun onServiceLost(serviceInfo:NsdServiceInfo)=Unit
            override fun onServiceFound(serviceInfo:NsdServiceInfo) { main.post {
                if(id==generation && queue.size<30) { queue.addLast(serviceInfo);resolve(id) }
            } }
        }
        listener=l
        runCatching { nsd.discoverServices(type,NsdManager.PROTOCOL_DNS_SD,l) }.onFailure { finish() }
        main.postDelayed({ finish() },5000)
    }
    @Suppress("DEPRECATION")
    private fun resolve(id:Int) {
        if(id!=generation || resolving || queue.isEmpty()) return
        resolving=true
        val item=queue.removeFirst()
        var done=false
        fun next(service:NsdServiceInfo?) { main.post {
            if(id!=generation || done) return@post
            done=true
            val ip=service?.host?.hostAddress
            if(ip!=null && LocalEndpoint.isPrivateAddress(ip)) found[ip]=Found(service.serviceName,ip)
            resolving=false;resolve(id)
        } }
        runCatching { nsd.resolveService(item,object:NsdManager.ResolveListener {
            override fun onResolveFailed(serviceInfo:NsdServiceInfo,errorCode:Int)=next(null)
            override fun onServiceResolved(serviceInfo:NsdServiceInfo)=next(serviceInfo)
        }) }.onFailure { next(null) }
    }
    fun cancel() {
        generation++;listener?.let { runCatching { nsd.stopServiceDiscovery(it) } };listener=null
        queue.clear();resolving=false
    }
}
