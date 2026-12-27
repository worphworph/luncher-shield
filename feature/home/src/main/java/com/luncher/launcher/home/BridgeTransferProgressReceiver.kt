package com.luncher.launcher.home

import android.app.AppOpsManager
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.os.SystemClock
import android.provider.Settings
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import com.luncher.domain.appearance.adaptiveForeground
import com.luncher.launcher.ui.PopupAppearance
import java.lang.ref.WeakReference
import java.util.UUID

/** Strictly a display receipt. Never opens a file, launches an activity, or grants access. */
class BridgeTransferProgressReceiver : BroadcastReceiver() {
    override fun onReceive(context:Context,intent:Intent) {
        if(intent.action!=BridgeTransferProgress.ACTION) return
        val event=runCatching {
            BridgeTransferProgress.Event.parse(intent.getStringExtra("id"),intent.getStringExtra("name"),
                intent.getLongExtra("written",-1),intent.getLongExtra("total",-1),intent.getStringExtra("state"))
        }.getOrNull() ?: return
        BridgeTransferOverlay.accept(context.applicationContext,event)
    }
}

internal object BridgeTransferProgress {
    const val ACTION="org.tvbridge.browser.TERMUX_DOWNLOAD_PROGRESS"
    const val IDLE_MS=45_000L
    const val MAX_RECENT=16
    enum class State { PROGRESS, FINISHED, FAILED }
    data class Event(val id:String,val name:String,val written:Long,val total:Long,val state:State) {
        val percent:Int? get()=if(total==0L) null else if(written>=total) 100 else (written.toDouble()/total.toDouble()*100.0).toInt().coerceIn(0,99)
        companion object {
            fun parse(id:String?,name:String?,written:Long,total:Long,state:String?):Event? {
                if(id==null || id.length!=36 || name==null || !BridgeFileNotification.validFilename(name) ||
                    written<0 || total<0) return null
                val canonical=runCatching { UUID.fromString(id).toString() }.getOrNull() ?: return null
                if(!canonical.equals(id,ignoreCase=true)) return null
                val kind=when(state) {
                    "progress" -> State.PROGRESS
                    "finished" -> State.FINISHED
                    "failed" -> State.FAILED
                    else -> return null
                }
                if(kind==State.PROGRESS && total>0 && written>total) return null
                return Event(canonical,name,written,total,kind)
            }
        }
    }

    /** One visible transfer, monotonic progress, no resurrection after a terminal receipt. */
    class Tracker {
        var active:Event?=null
            private set
        private val recent=LinkedHashSet<String>()
        private var lastProgressAt=0L
        private var lastNewTransferAt:Long?=null
        fun accept(event:Event,now:Long):Boolean {
            if(event.id in recent) return false
            val previous=active
            if(previous!=null && previous.id!=event.id && now-lastProgressAt<IDLE_MS) return false
            if(previous?.id==event.id) {
                if(event.state==State.PROGRESS) {
                    if(previous.name!=event.name || (previous.total>0 && previous.total!=event.total) ||
                        event.written<previous.written || (event.written==previous.written && previous.total==event.total)) return false
                }
            }
            if(event.state!=State.PROGRESS) {
                recent.add(event.id)
                while(recent.size>MAX_RECENT) recent.remove(recent.first())
                if(previous?.id==event.id) active=null
                return previous?.id==event.id
            }
            if(previous?.id!=event.id) {
                val last=lastNewTransferAt
                if(last!=null && now-last<200L) return false
                lastNewTransferAt=now
            }
            active=event
            lastProgressAt=now
            return true
        }
        fun expired(now:Long)=active!=null && now-lastProgressAt>=IDLE_MS
    }
}

/** Content-free foreground evidence from already-granted Android Usage Access. No new grant,
 * no polling. Only the latest foreground transition and whether it belongs to TV Bridge survive. */
internal object TransferBrowserForeground {
    const val PACKAGE="org.tvbridge.browser.gecko.dev"
    data class Evidence(val browser:Boolean=false,val at:Long=0L)
    fun reduce(previous:Evidence,pkg:String?,type:Int,time:Long):Evidence {
        if(time<previous.at) return previous
        return when(type) {
            1 -> Evidence(pkg==PACKAGE,time) // ACTIVITY_RESUMED / MOVE_TO_FOREGROUND
            2,23 -> if(pkg==PACKAGE && previous.browser) Evidence(false,time) else previous // PAUSED / STOPPED
            else -> previous
        }
    }

    fun read(context:Context,previous:Evidence,initial:Boolean):Evidence {
        return runCatching {
            val ops=context.getSystemService(AppOpsManager::class.java) ?: return Evidence()
            if(ops.checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS,Process.myUid(),context.packageName)!=AppOpsManager.MODE_ALLOWED)
                return Evidence()
            val usage=context.getSystemService(UsageStatsManager::class.java) ?: return Evidence()
            val now=System.currentTimeMillis()
            val base=if(previous.at>now) Evidence() else previous
            val window=if(initial || previous.at>now) 30*60_000L else 10_000L
            val events=usage.queryEvents((now-window).coerceAtLeast(0L),now) ?: return Evidence()
            val event=UsageEvents.Event()
            var result=base
            var count=0
            while(events.hasNextEvent()) {
                if(++count>1024) return Evidence() // uncertain, never hide on partial evidence
                if(!events.getNextEvent(event)) break
                result=reduce(result,event.packageName,event.eventType,event.timeStamp)
            }
            result
        }.getOrDefault(Evidence())
    }
}

internal object BridgeTransferOverlay {
    private val main=Handler(Looper.getMainLooper())
    private val tracker=BridgeTransferProgress.Tracker()
    private var homeIcon:WeakReference<View>?=null
    private var lastIconTop:Int?=null
    private var manager:WindowManager?=null
    private var panel:LinearLayout?=null
    private var title:TextView?=null
    private var detail:TextView?=null
    private var progress:ProgressBar?=null
    private var params:WindowManager.LayoutParams?=null
    private var lastRender=0L
    private var renderedTransferId:String?=null
    private var foreground=TransferBrowserForeground.Evidence()
    private var foregroundInitial=true
    private var foregroundPending=false
    private var foregroundGeneration=0
    private var lastForegroundRead=0L

    /** A notification is deferred only while its matching transfer overlay is visible. */
    fun displayedTransfer():BridgeTransferProgress.Event? = tracker.active?.takeIf {
        panel!=null && !tracker.expired(SystemClock.elapsedRealtime())
    }
    private val expire=Runnable { if(tracker.expired(SystemClock.elapsedRealtime())) hide() }
    private fun dp(context:Context,value:Int)=(context.resources.displayMetrics.density*value+.5f).toInt()

    fun home(icon:View?) {
        // Keep the last measured icon edge when moving from Home into another app.
        homeIcon?.get()?.let { measureIconTop(it)?.let { y -> lastIconTop=y } }
        homeIcon=icon?.let { WeakReference(it) }
        icon?.let { measureIconTop(it)?.let { y -> lastIconTop=y } }
        if(icon!=null) {
            // Actual Home resume is stronger than any delayed UsageEvents entry.
            foreground=TransferBrowserForeground.Evidence(false,System.currentTimeMillis())
            foregroundGeneration++
            tracker.active?.takeIf { !tracker.expired(SystemClock.elapsedRealtime()) }?.let {
                renderActive(icon.context.applicationContext,it,true)
            }
        }
        updatePosition()
    }

    private fun measureIconTop(icon:View):Int? {
        if(!icon.isAttachedToWindow || !icon.isShown || icon.height<=0) return null
        val xy=IntArray(2)
        icon.getLocationOnScreen(xy)
        return iconEdgeY(xy[1],icon.height,icon.paddingBottom,dp(icon.context,3),dp(icon.context,16))
    }

    internal fun iconEdgeY(top:Int,height:Int,bottomPadding:Int,gap:Int,minimum:Int):Int =
        (top+height-bottomPadding.coerceIn(0,height)+gap).coerceAtLeast(minimum)

    private fun top(context:Context):Int {
        homeIcon?.get()?.let { measureIconTop(it)?.let { y -> lastIconTop=y } }
        return lastIconTop ?: iconEdgeY(
            context.resources.getDimensionPixelSize(R.dimen.home_padding_vertical),
            context.resources.getDimensionPixelSize(R.dimen.home_settings_size),
            context.resources.getDimensionPixelSize(R.dimen.home_settings_padding),
            dp(context,3),dp(context,16))
    }

    private fun updatePosition() {
        val view=panel ?: return
        val layout=params ?: return
        val y=top(view.context)
        if(layout.y==y) return
        layout.y=y
        runCatching { manager?.updateViewLayout(view,layout) }
    }

    fun accept(context:Context,event:BridgeTransferProgress.Event) {
        if(Build.VERSION.SDK_INT<26 || !Settings.canDrawOverlays(context)) { hide(); return }
        val now=SystemClock.elapsedRealtime()
        val previous=tracker.active?.id
        if(!tracker.accept(event,now)) return
        main.removeCallbacks(expire)
        val current=tracker.active
        if(current==null) { hide(); return }
        // No timer while inactive; this one callback only removes a stale active receipt.
        main.postDelayed(expire,BridgeTransferProgress.IDLE_MS)
        if(previous!=current.id) {
            foregroundGeneration++
            foregroundInitial=true
            lastForegroundRead=0L
        }
        if(homeIcon?.get()?.isShown==true) {
            foreground=TransferBrowserForeground.Evidence(false,System.currentTimeMillis())
            renderActive(context,current)
            return
        }
        // One bounded asynchronous query per actual transfer progress (at most once/second).
        // No independent polling; when another app comes forward, the next progress event
        // restores the latest receipt. Home restore is immediate via home().
        if(!foregroundPending && (foregroundInitial || now-lastForegroundRead>=1000L)) {
            foregroundPending=true
            lastForegroundRead=now
            val generation=foregroundGeneration
            val evidence=foreground
            val initial=foregroundInitial
            Thread {
                val result=TransferBrowserForeground.read(context,evidence,initial)
                main.post {
                    foregroundPending=false
                    if(generation!=foregroundGeneration) return@post
                    foreground=result
                    foregroundInitial=false
                    tracker.active?.takeIf { it.id==current.id && !tracker.expired(SystemClock.elapsedRealtime()) }?.let {
                        renderActive(context,it,true)
                    }
                }
            }.apply { isDaemon=true; start() }
        }
        if(!foregroundInitial) renderActive(context,current)
    }

    private fun renderActive(context:Context,current:BridgeTransferProgress.Event,force:Boolean=false) {
        if(Build.VERSION.SDK_INT<26 || !Settings.canDrawOverlays(context)) { hide(); return }
        if(foreground.browser) {
            removeWindow() // retain tracker and existing expiry while browser's own indicator is visible
            return
        }
        val priorDisplayed=renderedTransferId
        val now=SystemClock.elapsedRealtime()
        if(!force && panel!=null && now-lastRender<200L && (current.total==0L || current.written!=current.total)) return
        lastRender=now
        if(panel==null && !show(context)) return
        renderedTransferId=current.id
        if(priorDisplayed!=current.id) HomeNotifications.transferChanged()
        updatePosition()
        title?.text=current.name
        val percent=current.percent
        detail?.text=when {
            percent==null -> context.getString(R.string.home_transfer_unknown_progress,android.text.format.Formatter.formatFileSize(context,current.written))
            percent==100 -> context.getString(R.string.home_transfer_awaiting_confirmation)
            else -> context.getString(R.string.home_transfer_progress,percent)
        }
        progress?.isIndeterminate=percent==null
        if(percent!=null) progress?.progress=percent
    }

    private fun show(context:Context):Boolean {
        if(Build.VERSION.SDK_INT<26) return false
        val menu=PopupAppearance.read(context)
        val bg=Color.rgb(Color.red(menu.color),Color.green(menu.color),Color.blue(menu.color))
        val fg=adaptiveForeground(bg)
        val container=LinearLayout(context).apply {
            orientation=LinearLayout.VERTICAL
            isFocusable=false; isClickable=false
            importantForAccessibility=View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
            setPadding(dp(context,12),dp(context,8),dp(context,12),dp(context,8))
            background=GradientDrawable().apply { setColor(bg); cornerRadius=menu.corner(context) }
        }
        val name=TextView(context).apply {
            textSize=15f; setTextColor(fg); maxLines=1; ellipsize=TextUtils.TruncateAt.END
        }
        val info=TextView(context).apply { textSize=12f; setTextColor(fg); maxLines=1 }
        val bar=ProgressBar(context,null,android.R.attr.progressBarStyleHorizontal).apply {
            max=100; isIndeterminate=false; isFocusable=false
            progressTintList=android.content.res.ColorStateList.valueOf(fg)
        }
        container.addView(name)
        container.addView(info)
        container.addView(bar,LinearLayout.LayoutParams(-1,dp(context,5)).apply { topMargin=dp(context,5) })
        val layout=WindowManager.LayoutParams(dp(context,270),-2,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT).apply {
                gravity=Gravity.TOP or Gravity.END
                x=dp(context,16); y=top(context)
                // Android 12+ rejects touches through obscuring overlays above its 0.8 threshold.
                alpha=.78f
            }
        val window=context.getSystemService(Context.WINDOW_SERVICE) as? WindowManager ?: return false
        return runCatching {
            window.addView(container,layout)
            manager=window; panel=container; title=name; detail=info; progress=bar; params=layout
            true
        }.getOrDefault(false)
    }

    private fun hide() {
        main.removeCallbacks(expire)
        foregroundGeneration++
        foreground=TransferBrowserForeground.Evidence()
        foregroundInitial=true
        lastForegroundRead=0L
        removeWindow()
    }

    private fun removeWindow() {
        val wasVisible=panel!=null
        panel?.let { view -> runCatching { manager?.removeViewImmediate(view) } }
        manager=null; panel=null; title=null; detail=null; progress=null; params=null; renderedTransferId=null
        if(wasVisible) HomeNotifications.transferChanged()
    }
}
