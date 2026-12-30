package com.luncher.launcher.settings.smarthome

import android.app.NotificationManager
import android.content.ComponentName
import android.content.Context
import android.content.BroadcastReceiver
import android.content.Intent
import android.content.IntentFilter
import android.os.PowerManager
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
    /** A completed, current interactive snapshot can retain neutral UNKNOWN too. */
    fun rememberSnapshot(stamp:Long,reading:LocalPlaybackBrightness.Reading,epoch:Long) {
        if(!accepts(stamp)) return
        mode=reading.mode
        eventEpoch=epoch
    }
    fun cached(epoch:Long?):PanelPlaybackMode? =
        mode?.takeIf {key!=null && epoch!=null && eventEpoch==epoch}
}

/** One interactive, configurable event pipe using the existing accessibility service.
 * A snapshot is prepared off the panel-opening path on foreground, session, display and
 * decoder events. Only a mode and codec identity are retained. No polling or raw log storage. */
@Suppress("DEPRECATION")
@android.annotation.TargetApi(27)
internal class PlaybackSessionPreflight(
    private val context:Context,
    private val main:Handler,
    private val changed:()->Unit
) {
    internal data class SessionRead(val stamp:Long,val stream:FilteredPlaybackEvents,val epoch:Long)
    private data class Observed(val controller:MediaController,val callback:MediaController.Callback,var state:Int?)
    private val cache=PlaybackModeCache()
    private val observed=mutableMapOf<MediaSession.Token,Observed>()
    private var selected:MediaSession.Token?=null
    private var started=false
    private var configured=false
    private var receiverRegistered=false
    private var sessionsRegistered=false
    private var foregroundIdentity:String?=null
    private val screenReceiver=object:BroadcastReceiver() {
        override fun onReceive(context:Context?,intent:Intent?) {
            when(intent?.action) {
                Intent.ACTION_SCREEN_OFF -> stopActive()
                Intent.ACTION_SCREEN_ON -> if(configured) startActive()
            }
        }
    }
    private var stream:FilteredPlaybackEvents?=null
    private var streamFailed=false
    private var worker:ExecutorService?=null
    private var scheduled:Runnable?=null
    private var pendingSnapshot=false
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
        context.checkSelfPermission("android.permission.DUMP")==PackageManager.PERMISSION_GRANTED
    private fun sessionAllowed():Boolean = runCatching {
        (context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager)
            .isNotificationListenerAccessGranted(notificationComponent)
    }.getOrDefault(false)
    private fun interactive():Boolean = runCatching {
        (context.getSystemService(Context.POWER_SERVICE) as PowerManager).isInteractive
    }.getOrDefault(false)
    private fun signature():Pair<Int,Float>?=runCatching {
        displays.getDisplay(Display.DEFAULT_DISPLAY)?.let {it.mode.modeId to it.refreshRate}
    }.getOrNull()
    fun configure(enable:Boolean) {
        if(!enable || !allowed()) {stop();return}
        configured=true
        if(!receiverRegistered) {
            try {
                val filter=IntentFilter().apply {
                    addAction(Intent.ACTION_SCREEN_ON);addAction(Intent.ACTION_SCREEN_OFF)
                }
                if(Build.VERSION.SDK_INT>=33) context.registerReceiver(screenReceiver,filter,Context.RECEIVER_NOT_EXPORTED)
                else context.registerReceiver(screenReceiver,filter)
                receiverRegistered=true
            } catch(_:Exception) {stop();return}
        }
        if(interactive()) startActive() else stopActive()
    }
    private fun startActive() {
        if(started || !configured || !allowed() || !interactive()) return
        started=true;cache.select(Any())
        try {
            displays.registerDisplayListener(displayListener,main)
            displaySignature=signature()
        } catch(_:Exception) {stopActive();return}
        if(sessionAllowed()) try {
            manager.addOnActiveSessionsChangedListener(sessionsListener,notificationComponent,main)
            sessionsRegistered=true
            update(manager.getActiveSessions(notificationComponent))
        } catch(_:Exception) {
            if(sessionsRegistered) runCatching {manager.removeOnActiveSessionsChangedListener(sessionsListener)}
            sessionsRegistered=false
            observed.values.forEach {runCatching {it.controller.unregisterCallback(it.callback)}}
            observed.clear();selected=null
        }
        startStream()
    }
    /** Only package identity and own Activity boundary supplied by the existing service. */
    fun foregroundChanged(identity:String) {
        if(!configured || !started || identity==foregroundIdentity) return
        foregroundIdentity=identity
        invalidateAndSchedule()
    }
    private fun invalidateAndSchedule() {
        cache.invalidate()
        if(stream==null) {streamFailed=false;startStream()}
        else if(stream?.isLive()==true) scheduleSnapshot()
        changed()
    }
    private fun displayChanged() {
        val next=signature()
        if(next==displaySignature) return
        displaySignature=next
        invalidateAndSchedule()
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
                            reconcile(true)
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
            reconcile(true)
        } catch(_:Exception) {
            observed.values.forEach {runCatching {it.controller.unregisterCallback(it.callback)}}
            observed.clear();selected=null;invalidateAndSchedule()
        }
    }
    private fun reconcile(force:Boolean) {
        if(!started) return
        val next=observed.entries.filter {it.value.state==PlaybackState.STATE_PLAYING}.singleOrNull()?.key
        if(selected==next && !force) return
        selected=next
        invalidateAndSchedule()
    }
    private fun startStream() {
        if(stream!=null || streamFailed || !started || !allowed()) return
        lateinit var created:FilteredPlaybackEvents
        created=FilteredPlaybackEvents(main,
            ready={if(stream===created) scheduleSnapshot()},
            changed={
                if(stream===created) { cache.invalidate();scheduleSnapshot();changed() }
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
        scheduled?.let(main::removeCallbacks);scheduled=null
        pendingSnapshot=true
        // Do not create competing subprocesses during codec/session event bursts. The
        // current snapshot can finish, but its stale generation cannot be published.
        if(worker!=null) return
        val task=Runnable {
            scheduled=null
            val current=stream?.takeIf {it.isLive()} ?: return@Runnable
            current.snapshotInProgress=true // unknown removals during the read can revoke its epoch
            val request=currentRead() ?: run {current.snapshotInProgress=false;return@Runnable}
            pendingSnapshot=false
            val job=Executors.newSingleThreadExecutor()
            worker=job
            job.execute {
                val reading=runCatching {LocalPlaybackBrightness.read(context,null)}
                    .getOrDefault(LocalPlaybackBrightness.Reading(PanelPlaybackMode.UNKNOWN))
                main.post {
                    if(worker===job) {
                        worker=null
                        rememberSnapshot(request,reading)
                        request.stream.snapshotInProgress=false
                        if(pendingSnapshot) scheduleSnapshot()
                    }
                }
                job.shutdown()
            }
        }
        scheduled=task
        main.postDelayed(task,350)
    }
    /** Nonblocking read: no new process, cache valid only for the live event epoch. */
    fun cachedMode():PanelPlaybackMode? {
        if(!started || !allowed()) return null
        val current=stream?.takeIf {it.isLive()} ?: return null
        return cache.cached(current.epoch())
    }
    private fun currentRead():SessionRead? {
        if(!started || !allowed()) return null
        val stamp=cache.stamp() ?: return null
        val current=stream?.takeIf {it.isLive()} ?: return null
        return SessionRead(stamp,current,current.epoch())
    }
    private fun rememberSnapshot(request:SessionRead,reading:LocalPlaybackBrightness.Reading) {
        if(!started || !allowed() || !cache.accepts(request.stamp) ||
            stream!==request.stream || !request.stream.isLive() || request.epoch!=request.stream.epoch()) return
        request.stream.ownerPid=reading.videoPid
        cache.rememberSnapshot(request.stamp,reading,request.epoch)
    }
    private fun cancelWork() {
        scheduled?.let(main::removeCallbacks);scheduled=null;pendingSnapshot=false
        worker?.shutdownNow();worker=null
    }
    private fun stopActive() {
        cancelWork();stopStream();streamFailed=false
        cache.select(null);cache.invalidate();selected=null;foregroundIdentity=null
        if(started) {
            started=false
            runCatching {displays.unregisterDisplayListener(displayListener)}
        }
        if(sessionsRegistered) {
            sessionsRegistered=false
            runCatching {manager.removeOnActiveSessionsChangedListener(sessionsListener)}
        }
        observed.values.forEach {runCatching {it.controller.unregisterCallback(it.callback)}}
        observed.clear()
    }
    fun stop() {
        configured=false;stopActive()
        if(receiverRegistered) {
            receiverRegistered=false
            runCatching {context.unregisterReceiver(screenReceiver)}
        }
    }
}
