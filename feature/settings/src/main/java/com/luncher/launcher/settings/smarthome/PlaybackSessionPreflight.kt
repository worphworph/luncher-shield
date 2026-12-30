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
import android.view.Display
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

/** In-memory proof bound to a session generation. The caller additionally requires an
 * uninterrupted mode-event stream and its exact epoch on every cached opening. */
internal class PlaybackModeCache {
    private var key:Any?=null
    private var generation=0L
    private var mode:PanelPlaybackMode?=null
    private var eventEpoch:Long?=null
    fun select(session:Any?):Boolean {
        if(key==session) return false
        key=session
        invalidate()
        return true
    }
    fun invalidate() {generation++;mode=null;eventEpoch=null}
    fun stamp():Long?=generation.takeIf {key!=null}
    fun accepts(stamp:Long):Boolean=key!=null && generation==stamp
    fun remember(stamp:Long,reading:LocalPlaybackBrightness.Reading,epoch:Long) {
        if(!accepts(stamp)) return
        mode=reading.mode.takeIf {reading.sessionVerified && it!=PanelPlaybackMode.UNKNOWN}
        eventEpoch=epoch.takeIf {mode!=null}
    }
    fun cached(epoch:Long?):PanelPlaybackMode? =
        mode?.takeIf {key!=null && epoch!=null && eventEpoch==epoch}
}

/** Lives only with the existing accessibility service. Uses the already enabled notification
 * listener as Android's authorization for media session state events. Never reads metadata
 * fields, notification content, keys, or unrelated logs. Only a playing video session can
 * retain its filtered blocking event pipe; no polling, periodic refresh or persistent mode. */
@Suppress("DEPRECATION")
@android.annotation.TargetApi(27)
internal class PlaybackSessionPreflight(
    private val context:Context,
    private val main:Handler,
    private val changed:()->Unit
) {
    internal data class SessionRead(val stamp:Long,val packageName:String,val stream:FilteredPlaybackEvents?,val epoch:Long?)
    private data class Observed(val controller:MediaController,val callback:MediaController.Callback,var state:Int?)
    private val cache=PlaybackModeCache()
    private val observed=mutableMapOf<MediaSession.Token,Observed>()
    private var selected:MediaSession.Token?=null
    private var started=false
    private var stream:FilteredPlaybackEvents?=null
    private var streamFailed=false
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
        if(different) {stopStream();streamFailed=false}
        if(next!=null) {
            // A relevant system session/display event can retry a previously unavailable
            // stream. EOF itself never restarts it.
            if(stream==null) {streamFailed=false;startStream()}
            else if(stream?.isLive()==true) scheduleSnapshot()
        }
        changed()
    }
    private fun startStream() {
        if(stream!=null || streamFailed || selected==null || !allowed()) return
        lateinit var created:FilteredPlaybackEvents
        created=FilteredPlaybackEvents(main,
            ready={if(stream===created) scheduleSnapshot()},
            changed={
                if(stream===created) {
                    cache.invalidate();cancelWork();scheduleSnapshot();changed()
                }
            },
            ended={
                if(stream===created) {
                    stopStream();streamFailed=true;cache.invalidate();cancelWork();changed()
                }
            })
        stream=created
        created.start()
    }
    private fun stopStream() {
        stream?.stop();stream=null
    }
    private fun scheduleSnapshot() {
        cancelWork()
        val task=Runnable {
            scheduled=null
            val request=currentRead() ?: return@Runnable
            if(request.stream==null || !request.stream.isLive() || !allowed()) return@Runnable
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
    }
    fun cachedMode():PanelPlaybackMode? {
        if(!started || !allowed()) return null
        val current=stream?.takeIf {it.isLive()} ?: return null
        return cache.cached(current.epoch())
    }
    fun currentRead():SessionRead? {
        if(!started || !allowed()) return null
        val controller=selected?.let {observed[it]?.controller} ?: return null
        val stamp=cache.stamp() ?: return null
        val current=stream?.takeIf {it.isLive()}
        return SessionRead(stamp,controller.packageName,current,current?.epoch())
    }
    /** An opening before the preflight finishes takes over its one bounded snapshot. */
    fun takeOverRead():SessionRead?=currentRead()?.also {cancelWork()}
    fun readStillCurrent(request:SessionRead?):Boolean {
        if(request==null) return true
        if(!cache.accepts(request.stamp)) return false
        // A stream event not yet delivered to the main thread must invalidate the read too.
        return request.stream==null || (stream===request.stream && request.stream.isLive() &&
            request.epoch==request.stream.epoch())
    }
    fun remember(request:SessionRead?,reading:LocalPlaybackBrightness.Reading) {
        if(request==null || !started || !allowed() || !readStillCurrent(request)) return
        if(!reading.sessionVerified) {
            // A music-only session or an inaccessible/mismatched decoder is not enough to
            // keep listening. The next relevant playback event can try again.
            stopStream();cache.invalidate();return
        }
        val current=stream?.takeIf {it.isLive()}
        if(current==null) {
            // A user-opened snapshot can discover video after the initial unverified read.
            // Seed a new proof only after its event stream is established.
            startStream();return
        }
        current.ownerPid=reading.sessionPid
        if(request.stream===current && request.epoch!=null) cache.remember(request.stamp,reading,request.epoch)
    }
    private fun cancelWork() {
        scheduled?.let(main::removeCallbacks);scheduled=null
        worker?.shutdownNow();worker=null
    }
    fun stop() {
        cancelWork();stopStream();streamFailed=false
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
