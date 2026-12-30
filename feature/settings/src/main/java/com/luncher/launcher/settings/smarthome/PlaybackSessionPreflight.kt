package com.luncher.launcher.settings.smarthome

import android.app.NotificationManager
import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.hardware.display.DisplayManager
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSession
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.Build
import android.os.Handler
import android.os.SystemClock
import android.view.Display
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

/** A short-lived, in-memory proof. A session event or ambiguous/missing session revokes it.
 * Even a stable MediaSession is not guaranteed to expose seamless internal codec switches;
 * a bounded validity window avoids pretending that such a session is permanent evidence. */
internal class PlaybackModeCache(private val maxAgeMs:Long=60_000L) {
    private var key:Any?=null
    private var generation=0L
    private var mode:PanelPlaybackMode?=null
    private var verifiedAt=0L
    fun select(session:Any?):Boolean {
        if(key==session) return false
        key=session
        invalidate()
        return true
    }
    fun invalidate() {generation++;mode=null}
    fun stamp():Long?=generation.takeIf {key!=null}
    fun accepts(stamp:Long):Boolean=key!=null && generation==stamp
    fun remember(stamp:Long,reading:LocalPlaybackBrightness.Reading,now:Long) {
        if(!accepts(stamp)) return
        mode=reading.mode.takeIf {reading.sessionVerified && it!=PanelPlaybackMode.UNKNOWN}
        if(mode!=null) verifiedAt=now
    }
    fun cached(now:Long):PanelPlaybackMode? =
        mode?.takeIf {key!=null && now>=verifiedAt && now-verifiedAt<=maxAgeMs}
}

/** Lives only with the existing accessibility service. Uses the already enabled notification
 * listener as Android's authorization for media session state events. Never reads metadata
 * fields, notification content, keys, or unrelated logs; each relevant event can start at most
 * one debounced bounded snapshot. No polling, long-running command, or persistent mode. */
@Suppress("DEPRECATION")
@android.annotation.TargetApi(27)
internal class PlaybackSessionPreflight(
    private val context:Context,
    private val main:Handler,
    private val changed:()->Unit
) {
    internal data class SessionRead(val stamp:Long,val packageName:String)
    private data class Observed(val controller:MediaController,val callback:MediaController.Callback,var state:Int?)
    private val cache=PlaybackModeCache()
    private val observed=mutableMapOf<MediaSession.Token,Observed>()
    private var selected:MediaSession.Token?=null
    private var started=false
    private var worker:ExecutorService?=null
    private var scheduled:Runnable?=null
    private val notificationComponent=ComponentName(context.packageName,"com.luncher.launcher.home.HomeNotificationListener")
    private val manager by lazy {context.getSystemService(Context.MEDIA_SESSION_SERVICE) as MediaSessionManager}
    private val displays by lazy {context.getSystemService(Context.DISPLAY_SERVICE) as DisplayManager}
    private var displaySignature:Pair<Int,Float>?=null
    private val sessionsListener=MediaSessionManager.OnActiveSessionsChangedListener { controllers ->
        if(started) update(controllers.orEmpty())
    }
    private val displayListener=object:DisplayManager.DisplayListener {
        override fun onDisplayAdded(displayId:Int) {if(displayId==Display.DEFAULT_DISPLAY) displayChanged()}
        override fun onDisplayRemoved(displayId:Int) {if(displayId==Display.DEFAULT_DISPLAY) displayChanged()}
        override fun onDisplayChanged(displayId:Int) {if(displayId==Display.DEFAULT_DISPLAY) displayChanged()}
    }
    private fun allowed():Boolean =
        Build.VERSION.SDK_INT>=27 && LocalPlaybackBrightness.supported(context) &&
        context.checkSelfPermission("android.permission.DUMP")==PackageManager.PERMISSION_GRANTED &&
        runCatching { (context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager)
            .isNotificationListenerAccessGranted(notificationComponent) }.getOrDefault(false)
    private fun signature():Pair<Int,Float>?=runCatching {
        displays.getDisplay(Display.DEFAULT_DISPLAY)?.let {it.mode.modeId to it.refreshRate}
    }.getOrNull()
    fun configure(enable:Boolean) {
        if(!enable || !allowed()) {stop();return}
        if(started) return
        started=true
        try {
            manager.addOnActiveSessionsChangedListener(sessionsListener,notificationComponent,main)
            displays.registerDisplayListener(displayListener,main)
            displaySignature=signature()
            update(manager.getActiveSessions(notificationComponent))
        } catch(_:Exception) {stop()}
    }
    private fun displayChanged() {
        val next=signature()
        if(next==displaySignature) return
        displaySignature=next
        reconcile(true)
    }
    private fun update(controllers:List<MediaController>) {
        val current=controllers.takeIf {it.size<=16}.orEmpty().associateBy {it.sessionToken}
        try {
            observed.keys.filter {it !in current}.forEach {token ->
                observed.remove(token)?.let {it.controller.unregisterCallback(it.callback)}
            }
            current.forEach { (token,controller) ->
                if(token !in observed) {
                    val callback=object:MediaController.Callback() {
                        override fun onPlaybackStateChanged(state:PlaybackState?) {
                            val item=observed[token] ?: return
                            val next=state?.state
                            if(item.state==next) return
                            item.state=next
                            reconcile(false)
                        }
                        override fun onMetadataChanged(metadata:MediaMetadata?) {
                            // The event itself revokes the evidence; do not inspect metadata.
                            if(token==selected) reconcile(true)
                        }
                        override fun onSessionDestroyed() {
                            observed.remove(token)?.let {runCatching {it.controller.unregisterCallback(it.callback)}}
                            reconcile(false)
                        }
                    }
                    observed[token]=Observed(controller,callback,controller.playbackState?.state)
                    controller.registerCallback(callback,main)
                }
            }
            reconcile(false)
        } catch(_:Exception) {stop();changed()}
    }
    private fun reconcile(force:Boolean) {
        if(!started) return
        val next=observed.entries.filter {it.value.state==PlaybackState.STATE_PLAYING}.singleOrNull()?.key
        val different=cache.select(next)
        if(!different && !force) return
        selected=next
        if(force && !different) cache.invalidate()
        cancelWork()
        val request=currentRead()
        if(request==null) {changed();return}
        val task=Runnable {
            scheduled=null
            if(!cache.accepts(request.stamp) || !allowed()) return@Runnable
            val job=Executors.newSingleThreadExecutor()
            worker=job
            job.execute {
                val reading=runCatching {LocalPlaybackBrightness.read(context,request.packageName)}
                    .getOrDefault(LocalPlaybackBrightness.Reading(PanelPlaybackMode.UNKNOWN))
                main.post {
                    if(worker===job) {
                        worker=null
                        remember(request,reading)
                    }
                }
                job.shutdown()
            }
        }
        scheduled=task
        main.postDelayed(task,350)
        changed()
    }
    fun cachedMode():PanelPlaybackMode? {
        if(!started || !allowed()) return null
        return cache.cached(SystemClock.elapsedRealtime())
    }
    fun currentRead():SessionRead? {
        if(!started || !allowed()) return null
        val controller=selected?.let {observed[it]?.controller} ?: return null
        val stamp=cache.stamp() ?: return null
        return SessionRead(stamp,controller.packageName)
    }
    /** If a user opens before preflight completed or after expiry, the opening snapshot takes
     * over. It can renew the proof for subsequent opens only with exact video/PID correlation. */
    fun takeOverRead():SessionRead?=currentRead()?.also {cancelWork()}
    fun remember(request:SessionRead?,reading:LocalPlaybackBrightness.Reading) {
        if(request!=null && started && allowed()) cache.remember(request.stamp,reading,SystemClock.elapsedRealtime())
    }
    private fun cancelWork() {
        scheduled?.let(main::removeCallbacks);scheduled=null
        worker?.shutdownNow();worker=null
    }
    fun stop() {
        cancelWork()
        cache.select(null);cache.invalidate();selected=null
        if(started) {
            started=false
            runCatching {manager.removeOnActiveSessionsChangedListener(sessionsListener)}
            runCatching {displays.unregisterDisplayListener(displayListener)}
        }
        observed.values.forEach {runCatching {it.controller.unregisterCallback(it.callback)}}
        observed.clear()
    }
}
