package com.luncher.launcher.settings.smarthome

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.AccessibilityServiceInfo
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.view.Display
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import java.lang.ref.WeakReference
import java.util.concurrent.Executors
import java.util.concurrent.ExecutorService

/** Width 20 is the exact installed 1.0.38 geometry (387px on a 1920px display).
 * Custom width does not change the independent icon/text metrics. */
internal fun legacySmartHomePanelWidthPx(screenWidth:Int,density:Float):Int {
    val available=screenWidth.coerceAtLeast(1)
    val scale=density.coerceAtLeast(.1f)
    val min=(180*scale).toInt().coerceAtLeast(1)
    val max=(420*scale).toInt().coerceAtLeast(min)
    return (available*.202f).toInt().coerceIn(min,max).coerceAtMost(available)
}
internal fun smartHomePanelWidthPx(screenWidth:Int,density:Float,percent:Int=20):Int {
    if(percent==20) return legacySmartHomePanelWidthPx(screenWidth,density)
    val available=screenWidth.coerceAtLeast(1)
    val readable=(160*density.coerceAtLeast(.1f)).toInt().coerceAtLeast(1)
    if(available<=2*readable) return available
    val max=(available*.28f).toInt().coerceAtLeast(1)
    return (available*percent.coerceIn(18,28)/100f).toInt().coerceIn(minOf(readable,max),max)
}
internal fun screenVisualScale(screenWidth:Int,density:Float)=minOf(density.coerceAtLeast(.1f),legacySmartHomePanelWidthPx(screenWidth,density)/387f)

/** At film cadence this gives ~6 displayed-frame opportunities instead of ~4; the easing and rate stay unchanged. */
internal fun panelSlideDuration(refreshRate:Float):Long =
    if(refreshRate in 23f..25.5f) 360L else 160L

/** No window-content or text capture. Optional local mode preflight uses system playback changes, never polling. */
class SmartHomeHotkeyService:AccessibilityService() {
    private lateinit var store:SmartHomeStore
    private var config=SmartHomeConfig()
    private var panel:SmartHomePanel?=null
    private var panelSlide:ControlCenterSlide?=null
    private var launcherEntry=false
    private val opening=PendingPanelOpen()
    private var openingWorker:ExecutorService?=null
    private var openingTimeout:Runnable?=null
    private var openingCachedMode:PanelPlaybackMode?=null
    private var keys=HotkeySequence()
    private var captureCallback:((Int?)->Unit)?=null
    private var captureDown:Pair<Int,Int>?=null
    private var captureDownCallback:((Int?)->Unit)?=null
    private var ownScreenOff=false
    private var waking=false
    // Transient, non-identifying state for diagnosing an unavailable overlay; no key/text logs.
    private var matchedToggles=0L
    private var receivedAssignedEvents=0L
    private var lastOverlayFailure:String?=null
    private val windowManager by lazy { getSystemService(WINDOW_SERVICE) as WindowManager }
    private val main=Handler(Looper.getMainLooper())
    private val playbackPreflight by lazy { PlaybackSessionPreflight(this,main,::onPlaybackChanged) }

    override fun onServiceConnected() {
        super.onServiceConnected()
        store=SmartHomeStore(this); active=WeakReference(this); reload()
    }
    internal fun reload() {
        if(!::store.isInitialized) return
        val previous=config
        config=store.read()
        if(previous!=config) { keys.reset(); if(opening.pending) cancelPendingOpen() }
        if(previous!=config && panelSlide?.isClosing==true) closePanel()
        val centerEnabled=config.enabled && SafeRemoteKeys.allowed(config.key)
        val enabled=config.enabled && (centerEnabled || config.wakeTv.validFor(config.key))
        refreshKeyFilter()
        playbackPreflight.configure(centerEnabled && config.appearance.needsPlaybackBrightnessDetection())
        if(!enabled) { closePanel(); ownScreenOff=false }
    }
    override fun onAccessibilityEvent(event:AccessibilityEvent?) = Unit
    override fun onInterrupt() { keys.reset();captureDown=null;captureDownCallback=null;val callback=captureCallback;endKeyCapture();callback?.invoke(null);closePanel() }

    private fun refreshKeyFilter() {
        val info=serviceInfo ?: return
        info.eventTypes=0
        val enabled=config.enabled && (SafeRemoteKeys.allowed(config.key) || config.wakeTv.validFor(config.key))
        info.flags=if(enabled || captureCallback!=null || captureDown!=null)
            info.flags or AccessibilityServiceInfo.FLAG_REQUEST_FILTER_KEY_EVENTS
        else info.flags and AccessibilityServiceInfo.FLAG_REQUEST_FILTER_KEY_EVENTS.inv()
        serviceInfo=info
    }
    private fun beginKeyCapture(callback:(Int?)->Unit) {
        keys.reset();cancelPendingOpen()
        captureCallback=callback
        refreshKeyFilter()
    }
    private fun endKeyCapture() {
        captureCallback=null;captureDownCallback=null
        // Consume a matching UP even if the dialog closed after its DOWN.
        refreshKeyFilter()
    }
    private fun captureKey(event:KeyEvent):Boolean? {
        val key=event.keyCode
        val identity=key to event.deviceId
        if(captureDown==identity) {
            if(event.action==KeyEvent.ACTION_DOWN && event.repeatCount==0 && captureDownCallback==null && captureCallback!=null)
                captureDownCallback=captureCallback
            if(event.action==KeyEvent.ACTION_UP) {
                captureDown=null
                val callback=captureDownCallback
                captureDownCallback=null
                val current=callback!=null && captureCallback===callback
                if(current) captureCallback=null
                refreshKeyFilter()
                if(current) callback?.invoke(if(event.isCanceled || key==KeyEvent.KEYCODE_BACK) null else key)
            }
            return true
        }
        if(captureCallback==null) return null
        if(key!=KeyEvent.KEYCODE_BACK && !SafeRemoteKeys.allowed(key)) return false
        if(event.action==KeyEvent.ACTION_DOWN && event.repeatCount==0 && (captureDown==null || captureDownCallback==null)) {
            captureDown=identity;captureDownCallback=captureCallback
        }
        return true
    }

    override fun onKeyEvent(event:KeyEvent):Boolean {
        captureKey(event)?.let { return it }
        if(config.enabled && event.keyCode==config.key) receivedAssignedEvents++
        val result=keys.accept(event.keyCode,event.deviceId,event.action,event.repeatCount,
            config.enabled,config.key,ownScreenOff,config.wakeTv,event.eventTime,event.isCanceled,
            android.view.ViewConfiguration.getLongPressTimeout().toLong(),android.view.ViewConfiguration.getDoubleTapTimeout().toLong())
        when(result) {
            HotkeySequence.Result.PASS -> return false
            HotkeySequence.Result.CONSUME -> {
                if(event.action==KeyEvent.ACTION_DOWN && event.repeatCount==0 && event.keyCode==config.key &&
                    panel==null && !opening.pending && !ownScreenOff && config.appearance.needsPlaybackBrightnessDetection())
                    preparePanelOpen()
                return true
            }
            HotkeySequence.Result.TOGGLE -> {
                if(event.isCanceled) {cancelPendingOpen();return true}
                matchedToggles++
                if(panel!=null) toggleVisiblePanel() else if(opening.released) closePanel() else openPanel()
                return true
            }
            HotkeySequence.Result.WAKE -> { wakeScreen(); return true }
            HotkeySequence.Result.WAKE_TV -> { if(event.keyCode==config.key) cancelPendingOpen();wakeTv();return true }
            HotkeySequence.Result.CANCEL -> { if(event.keyCode==config.key) cancelPendingOpen();return true }
        }
    }
    private fun wakeTv() {
        val snapshot=config
        if(snapshot.tvEndpoint()==null) {
            android.widget.Toast.makeText(this,"Connect the television first.",android.widget.Toast.LENGTH_SHORT).show()
            return
        }
        val worker=Executors.newSingleThreadExecutor()
        worker.execute {
            val result=runCatching { PhilipsClient().wakeTv(snapshot) }
            main.post {
                when(result.getOrNull()) {
                    WakeTvOutcome.SCREEN_ON_VERIFIED -> ownScreenOff=false
                    WakeTvOutcome.SCREEN_ON_UNCONFIRMED -> android.widget.Toast.makeText(this,"TV Back sent; screen on not confirmed.",android.widget.Toast.LENGTH_SHORT).show()
                    WakeTvOutcome.BACK_SENT -> Unit
                    null -> android.widget.Toast.makeText(this,"Wake TV failed; check connection.",android.widget.Toast.LENGTH_SHORT).show()
                }
            }
            worker.shutdown()
        }
    }
    private fun wakeScreen() {
        if(!ownScreenOff || waking) return
        waking=true
        val snapshot=config
        val worker=Executors.newSingleThreadExecutor()
        worker.execute {
            val result=runCatching { PhilipsClient().apply(snapshot,HomeAction(ActionKind.TV_SCREEN_ON)) }.getOrNull()
            main.post {
                waking=false
                if(result=="Verified") ownScreenOff=false
            }
            worker.shutdown()
        }
    }
    private fun openLauncherPanel():Boolean {
        if(captureCallback!=null || !config.enabled || !SafeRemoteKeys.allowed(config.key) || ownScreenOff) return false
        if(panel!=null) { toggleVisiblePanel();return true }
        if(launcherEntry && opening.released) {closePanel();return true}
        cancelPendingOpen()
        launcherEntry=true
        openPanel()
        return true
    }
    private fun openPanel() {
        if(panel!=null || !config.enabled) return
        if(!config.appearance.needsPlaybackBrightnessDetection()) {
            cancelPendingOpen();attachPanel(PanelPlaybackMode.UNKNOWN);return
        }
        // The event reader revokes the cache atomically even if its main-thread callback has
        // not yet arrived. Do not attach a proof staged on DOWN after a relevant transition.
        if(openingCachedMode!=null && playbackPreflight.cachedMode()!=openingCachedMode) cancelPendingOpen()
        if(!opening.pending) preparePanelOpen()
        opening.release()?.let { openingCachedMode=null;attachPanel(it) }
    }
    private fun onPlaybackChanged() {
        // A prepared mode can become obsolete between DOWN and UP, including an in-flight read.
        if(!opening.pending) return
        val released=opening.released
        cancelPendingOpen()
        // A transition during an already released opening is ambiguous. Never repeatedly
        // reset the opening deadline or repaint a brighter/dimmer panel after attachment.
        if(released && panel==null && config.enabled) attachPanel(PanelPlaybackMode.UNKNOWN)
    }
    /** Begin the same on-demand snapshot on the accepted first key-down; never show before key-up. */
    private fun preparePanelOpen() {
        if(panel!=null || !config.enabled) return
        val request=opening.begin() ?: return
        playbackPreflight.cachedMode()?.let {
            openingCachedMode=it
            finishOpeningRead(request,it)
            return
        }
        val worker=Executors.newSingleThreadExecutor()
        openingWorker=worker
        val timeout=Runnable {
            if(opening.acceptsResult(request)) {
                openingWorker?.shutdownNow()
                finishOpeningRead(request,PanelPlaybackMode.UNKNOWN)
            }
        }
        openingTimeout=timeout;main.postDelayed(timeout,3000)
        val session=playbackPreflight.takeOverRead()
        worker.execute {
            val reading=runCatching {LocalPlaybackBrightness.read(this,session?.packageName)}
                .getOrDefault(LocalPlaybackBrightness.Reading(PanelPlaybackMode.UNKNOWN))
            main.post {
                if(opening.acceptsResult(request)) {
                    val stillCurrent=playbackPreflight.readStillCurrent(session)
                    if(stillCurrent) {
                        playbackPreflight.remember(session,reading)
                        openingCachedMode=reading.mode.takeIf {playbackPreflight.cachedMode()==it}
                    }
                    finishOpeningRead(request,if(stillCurrent) reading.mode else PanelPlaybackMode.UNKNOWN)
                }
            }
            worker.shutdown()
        }
    }
    private fun finishOpeningRead(request:Long,mode:PanelPlaybackMode) {
        if(!opening.acceptsResult(request)) return
        openingTimeout?.let(main::removeCallbacks);openingTimeout=null;openingWorker=null
        opening.offer(request,mode)?.let { openingCachedMode=null;if(config.enabled) attachPanel(it) }
    }
    private fun cancelPendingOpen() {
        opening.cancel();openingCachedMode=null
        openingTimeout?.let(main::removeCallbacks);openingTimeout=null
        openingWorker?.shutdownNow()
        openingWorker=null
    }
    @Suppress("DEPRECATION")
    private fun attachPanel(mode:PanelPlaybackMode) {
        if(panel!=null || !config.enabled) return
        val metrics=resources.displayMetrics
        val width=smartHomePanelWidthPx(metrics.widthPixels,metrics.density,config.appearance.widthPercent)
        val margin=(7*screenVisualScale(metrics.widthPixels,metrics.density)).toInt().coerceAtLeast(1)
        var view:SmartHomePanel?=null
        try {
            val created=SmartHomePanel(this,store,::closePanel,mode,launcherEntry=launcherEntry,
                screenOffAvailable={config.enabled && SafeRemoteKeys.allowed(config.key)}) { off ->
                if(off) { ownScreenOff=true; closePanel() }
                else ownScreenOff=false
            }
            view=created
            val lp=WindowManager.LayoutParams(width,(metrics.heightPixels-2*margin).coerceAtLeast(1),
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT).apply { gravity=Gravity.END or Gravity.TOP; x=margin; y=margin; title="Luncher Control Center" }
            // The first layout is offscreen, at its final brightness. Start the unchanged
            // slide only after the layout (including icon/text measurements) is ready.
            val slide=ControlCenterSlide(created,width.toFloat(),{
                runCatching {
                    (getSystemService(DISPLAY_SERVICE) as DisplayManager).getDisplay(Display.DEFAULT_DISPLAY)?.refreshRate ?: 60f
                }.getOrDefault(60f)
            }) { if(panel===created) closePanel() }
            if(launcherEntry) created.launcherToggle=::toggleVisiblePanel
            windowManager.addView(created,lp)
            panel=created
            panelSlide=slide
            lastOverlayFailure=null
            created.viewTreeObserver.addOnPreDrawListener(object:android.view.ViewTreeObserver.OnPreDrawListener {
                override fun onPreDraw():Boolean {
                    if(created.viewTreeObserver.isAlive) created.viewTreeObserver.removeOnPreDrawListener(this)
                    if(panel===created) slide.start()
                    return true
                }
            })
            created.requestFirstFocus()
        } catch(e:Exception) {
            lastOverlayFailure=e.javaClass.simpleName
            val fallback=launcherEntry
            launcherEntry=false
            if(panel===view && panel!=null) closePanel() else view?.dispose()
            if(fallback) {
                // A failed overlay must not lock the user out of launcher settings.
                runCatching {
                    startActivity(android.content.Intent(this,com.luncher.launcher.settings.SettingsActivity::class.java)
                        .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
                }.onFailure { android.widget.Toast.makeText(this,"Control Center unavailable.",android.widget.Toast.LENGTH_SHORT).show() }
            } else android.widget.Toast.makeText(this,"Smart Home overlay unavailable.",android.widget.Toast.LENGTH_SHORT).show()
        }
    }
    private fun toggleVisiblePanel() {
        panelSlide?.toggle()
    }
    private fun closePanel() {
        launcherEntry=false
        cancelPendingOpen()
        val current=panel ?: return
        panel=null
        panelSlide?.cancel()
        panelSlide=null
        current.animate().cancel()
        current.dispose()
        runCatching { windowManager.removeViewImmediate(current) }
    }
    override fun onDestroy() {
        captureCallback=null;captureDown=null;captureDownCallback=null
        playbackPreflight.stop(); closePanel(); if(active?.get()===this) active=null
        super.onDestroy()
    }
    companion object {
        private var active:WeakReference<SmartHomeHotkeyService>?=null
        internal fun startKeyCapture(callback:(Int?)->Unit):Boolean {
            val service=active?.get() ?: return false
            service.beginKeyCapture(callback)
            return true
        }
        internal fun stopKeyCapture() { active?.get()?.endKeyCapture() }
        internal fun openFromLauncher():Boolean=active?.get()?.openLauncherPanel() ?: false
        internal fun configurationChanged() { active?.get()?.reload() }
    }
}
/** Main-thread-only opening generation: an obsolete asynchronous result must never reopen UI. */
internal class PendingPanelOpen {
    private var generation=0L
    var pending=false
        private set
    var released=false
        private set
    private var prepared:PanelPlaybackMode?=null
    fun begin():Long? {
        if(pending) return null
        pending=true;released=false;prepared=null
        return ++generation
    }
    fun acceptsResult(request:Long):Boolean=pending && request==generation && prepared==null
    fun offer(request:Long,mode:PanelPlaybackMode):PanelPlaybackMode? {
        if(!acceptsResult(request)) return null
        prepared=mode
        return if(released) {complete(request);mode} else null
    }
    fun release():PanelPlaybackMode? {
        if(!pending || released) return null
        released=true
        val mode=prepared ?: return null
        complete(generation)
        return mode
    }
    fun complete(request:Long):Boolean {
        if(!pending || request!=generation) return false
        pending=false;released=false;prepared=null
        return true
    }
    fun cancel() {pending=false;released=false;prepared=null;generation++}
}
internal object SafeRemoteKeys {
    const val SHIELD_NETFLIX=199
    // The Shield remote's vendor Netflix key corresponds to KEYCODE_BUTTON_12. Only select this
    // default on a recognized NVIDIA Shield; the module and Android permission remain OFF.
    fun defaultForDevice(manufacturer:String,model:String)=
        if(manufacturer.equals("NVIDIA",true) && model.contains("SHIELD",true)) SHIELD_NETFLIX else 0
    fun title(key:Int):String=if(key==SHIELD_NETFLIX && defaultForDevice(android.os.Build.MANUFACTURER,android.os.Build.MODEL)==SHIELD_NETFLIX)
        "Netflix" else KeyEvent.keyCodeToString(key)
    fun allowed(key:Int):Boolean = key==KeyEvent.KEYCODE_MENU ||
        key in KeyEvent.KEYCODE_PROG_RED..KeyEvent.KEYCODE_PROG_BLUE ||
        key in KeyEvent.KEYCODE_F1..KeyEvent.KEYCODE_F12 ||
        key in KeyEvent.KEYCODE_BUTTON_1..KeyEvent.KEYCODE_BUTTON_16 ||
        key==KeyEvent.KEYCODE_TV_INPUT || key==KeyEvent.KEYCODE_GUIDE
    fun wake(key:Int,selected:Int)=key==selected || key in KeyEvent.KEYCODE_DPAD_UP..KeyEvent.KEYCODE_DPAD_CENTER
}
internal class HotkeySequence {
    enum class Result { PASS, CONSUME, TOGGLE, WAKE, WAKE_TV, CANCEL }
    private data class Key(val code:Int,val device:Int,val wake:Boolean,val control:Boolean,
        val startedAt:Long,val wakeTv:WakeTvShortcut?,val secondTap:Boolean)
    private data class Tap(val code:Int,val device:Int,val releasedAt:Long)
    private var pressed:Key?=null
    private var firstTap:Tap?=null
    fun reset() { pressed=null;firstTap=null }
    fun accept(code:Int,device:Int,action:Int,repeat:Int,enabled:Boolean,selected:Int,ownScreenOff:Boolean,
        wakeTv:WakeTvShortcut=WakeTvShortcut(),at:Long=0L,canceled:Boolean=false,
        shortMillis:Long=500L,doubleMillis:Long=300L):Result {
        val old=pressed
        if(old!=null && old.code==code && old.device==device) {
            if(action==KeyEvent.ACTION_UP) {
                pressed=null
                if(!enabled) {firstTap=null;return Result.CONSUME}
                if(canceled && old.wakeTv!=null) {firstTap=null;return Result.CANCEL}
                val shortcut=old.wakeTv
                if(shortcut!=null) {
                    if(shortcut!=wakeTv || !wakeTv.validFor(selected)) {firstTap=null;return Result.CANCEL}
                    val elapsed=(at-old.startedAt).coerceAtLeast(0L)
                    when(shortcut.gesture) {
                        WakeTvGesture.LONG -> if(elapsed>=shortcut.holdMillis) {firstTap=null;return Result.WAKE_TV}
                        WakeTvGesture.SHORT -> if(elapsed<shortMillis) {firstTap=null;return Result.WAKE_TV}
                        WakeTvGesture.DOUBLE -> {
                            if(elapsed<shortMillis) {
                                if(old.secondTap) {firstTap=null;return Result.WAKE_TV}
                                firstTap=Tap(code,device,at)
                            } else firstTap=null
                        }
                    }
                }
                return if(old.wake) Result.WAKE else if(old.control) Result.TOGGLE else Result.CONSUME
            }
            return Result.CONSUME
        }
        if(!enabled) {firstTap=null;return Result.PASS}
        if(old!=null || action!=KeyEvent.ACTION_DOWN || repeat!=0) return Result.PASS
        val control=SafeRemoteKeys.allowed(selected) && code==selected
        val wake=SafeRemoteKeys.allowed(selected) && ownScreenOff && SafeRemoteKeys.wake(code,selected)
        val shortcut=wakeTv.takeIf { it.key==code && it.validFor(selected) }
        val tap=firstTap
        val second=shortcut?.gesture==WakeTvGesture.DOUBLE && tap!=null && tap.code==code && tap.device==device &&
            at>=tap.releasedAt && at-tap.releasedAt<=doubleMillis
        firstTap=null
        if(!control && !wake && shortcut==null) return Result.PASS
        pressed=Key(code,device,wake,control,at,shortcut,second)
        return Result.CONSUME
    }
}
