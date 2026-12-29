package com.luncher.launcher.settings.smarthome

import android.content.Context
import android.graphics.Color
import android.os.Handler
import android.os.Looper
import android.view.KeyEvent
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import java.util.concurrent.Executors

/** Side window: no activity is started. All I/O is on demand and confined to the current panel. */
internal class SmartHomePanel(
    context:Context,private val store:SmartHomeStore,private val close:()->Unit,
    private val screenState:(Boolean)->Unit
):LinearLayout(context) {
    private val worker=Executors.newSingleThreadExecutor()
    private val main=Handler(Looper.getMainLooper())
    private val contents=LinearLayout(context).apply { orientation=VERTICAL }
    private val status=TextView(context).apply { textSize=14f;setTextColor(0xffc4c4c4.toInt()) }
    private var disposed=false
    private var busy=false
    private var first:View?=null
    private var backPage:(()->Unit)?=null
    private var request=0
    private var fade=0
    private val cfg get()=store.read()
    init {
        orientation=VERTICAL;setPadding(dp(16),dp(16),dp(16),dp(12))
        setBackgroundColor(0xff15191c.toInt())
        isFocusable=false
        addView(TextView(context).apply { text="Smart Home";textSize=24f;setTextColor(Color.WHITE) })
        addView(status)
        addView(ScrollView(context).apply { isFillViewport=true;addView(contents) },LayoutParams(-1,0,1f))
        home()
    }
    private fun dp(n:Int)=(n*resources.displayMetrics.density+.5f).toInt()
    private fun label(text:String) { contents.addView(TextView(context).apply { this.text=text;textSize=16f;setTextColor(Color.WHITE);setPadding(0,dp(5),0,dp(5)) }) }
    private fun button(text:String, action:()->Unit):Button=Button(context).apply {
        this.text=text;isAllCaps=false;isFocusable=true;setOnClickListener { if(!busy) action() }
        contents.addView(this,LayoutParams(-1,-2)); if(first==null) first=this
    }
    private fun page(title:String,back:(()->Unit)?) {
        contents.removeAllViews();first=null;backPage=back;status.text=title
        if(back!=null) button("‹ Back",back) else button("Close",close)
    }
    fun requestFirstFocus() { post { if(!disposed) first?.requestFocus() } }
    private fun home() {
        page("Local devices",null)
        button("Shortcuts") { shortcuts() }
        button("Lighting · Hue") { lighting() }
        button("TV") { television() }
        button("Soundbar") { soundbar() }
        requestFirstFocus()
    }
    private fun <T>task(work:()->T,done:(T)->Unit) {
        if(disposed || busy) return
        busy=true;val id=++request;status.text="Working…"
        worker.execute {
            val r=runCatching(work)
            main.post {
                if(disposed || id!=request) return@post
                busy=false
                r.onSuccess(done).onFailure { status.text="Local device unavailable; check its connection." }
            }
        }
    }
    private fun shortcuts() {
        page("Shortcuts",::home)
        val profiles=cfg.profiles
        if(profiles.isEmpty()) label("Create your own shortcuts or profiles in Luncher settings.")
        for(profile in profiles) button(profile.name) { run(profile.actions) }
        requestFirstFocus()
    }
    private fun lighting() {
        page("Lighting · Hue",::home)
        val config=cfg
        if(config.hueEndpoint()==null) { label("Connect and pair a Hue bridge in Luncher settings.");requestFirstFocus();return }
        task({ HueClient().inventory(config) }) { inventory ->
            page("Rooms · zones · lights",::home)
            if(inventory.targets.isEmpty()) label("No controllable lights reported.")
            for(t in inventory.targets) button("${t.name} · ${t.kind} · ${if(t.on) "On" else "Off"}") { target(t) }
            button("Refresh") { lighting() }
            requestFirstFocus()
        }
    }
    private fun target(t:HueTarget) {
        page(t.name,::lighting)
        fun action(kind:ActionKind,value:Int=0,detail:String="",name:String=t.name) =
            HomeAction(kind,t.id,value,fade,detail,name)
        button("On") { run(listOf(action(ActionKind.HUE_ON))) }
        button("Off") { run(listOf(action(ActionKind.HUE_OFF))) }
        button("Toggle") { run(listOf(action(ActionKind.HUE_TOGGLE))) }
        if(t.brightness!=null) slider("Brightness",1,254,t.brightness) { run(listOf(action(ActionKind.HUE_BRIGHTNESS,it))) }
        slider("Fade (0.1 seconds)",0,100,fade) { fade=it; status.text="Fade: ${it/10.0} s" }
        for(s in t.scenes) button("Scene · "+s.name) { run(listOf(action(ActionKind.HUE_SCENE,detail=s.id,name=s.name))) }
        requestFirstFocus()
    }
    private fun slider(title:String,min:Int,max:Int,current:Int,apply:(Int)->Unit) {
        val value=TextView(context).apply { text="$title: $current";setTextColor(Color.WHITE) }
        contents.addView(value)
        val seek=SeekBar(context).apply {
            this.max=max-min;progress=(current-min).coerceIn(0,max-min);keyProgressIncrement=if(max-min>100) 10 else 1
            isFocusable=true;contentDescription=title
            setOnSeekBarChangeListener(object:SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(bar:SeekBar,p:Int,fromUser:Boolean) { value.text="$title: ${p+min}" }
                override fun onStartTrackingTouch(bar:SeekBar)=Unit
                override fun onStopTrackingTouch(bar:SeekBar)=Unit
            })
        }
        contents.addView(seek,LayoutParams(-1,-2))
        button("Apply $title") { apply(seek.progress+min) }
    }
    private fun television() {
        page("TV",::home)
        val config=cfg
        if(config.tvEndpoint()==null) { label("Connect a Philips TV in Luncher settings.");requestFirstFocus();return }
        task({ PhilipsClient().snapshot(config) }) { t ->
            page("TV",::home)
            if(t.screen!=null) {
                label("Screen: "+t.screen)
                button(if(t.screen=="On") "Screen off" else "Screen on") {
                    if(t.screen=="On") confirmScreenOff(listOf(HomeAction(ActionKind.TV_SCREEN_OFF))) else run(listOf(HomeAction(ActionKind.TV_SCREEN_ON)))
                }
            }
            if(t.volume!=null && t.min!=null && t.max!=null && t.max>=t.min)
                slider("Volume",t.min,t.max,t.volume) { run(listOf(HomeAction(ActionKind.TV_VOLUME,value=it))) }
            if(t.muted!=null) button(if(t.muted) "Unmute" else "Mute") { run(listOf(HomeAction(if(t.muted) ActionKind.TV_UNMUTE else ActionKind.TV_MUTE))) }
            if(t.ambilightPower=="On" || t.ambilightPower=="Off") button(if(t.ambilightPower=="On") "Ambilight off" else "Ambilight on") {
                run(listOf(HomeAction(if(t.ambilightPower=="On") ActionKind.TV_AMBILIGHT_OFF else ActionKind.TV_AMBILIGHT_ON)))
            }
            for(style in t.styles) if(style!="OFF") button("Ambilight · "+style.replace('_',' ')) {
                run(listOf(HomeAction(ActionKind.TV_AMBILIGHT_STYLE,detail=style,name=style)))
            }
            label("Control availability is based on this TV's response; not all TV settings are accessible.")
            button("Refresh") { television() };requestFirstFocus()
        }
    }
    private fun soundbar() {
        page("Soundbar",::home)
        val config=cfg
        if(config.soundbarEndpoint()==null) { label("Connect the soundbar in Luncher settings. Local IP Control must be enabled.");requestFirstFocus();return }
        task({ SoundbarClient().snapshot(config) }) { t ->
            page("Soundbar",::home)
            if(t.power!=null) button(if(t.power) "Power off" else "Power on") { run(listOf(HomeAction(if(t.power) ActionKind.SOUNDBAR_POWER_OFF else ActionKind.SOUNDBAR_POWER_ON))) }
            if(t.volume!=null) slider("Volume",0,100,t.volume) { run(listOf(HomeAction(ActionKind.SOUNDBAR_VOLUME,value=it))) }
            if(t.muted!=null) button(if(t.muted) "Unmute" else "Mute") { run(listOf(HomeAction(if(t.muted) ActionKind.SOUNDBAR_UNMUTE else ActionKind.SOUNDBAR_MUTE))) }
            if(t.input!=null) button("Input: "+t.input) { soundbarValues("Input",SoundbarClient.inputs,ActionKind.SOUNDBAR_INPUT) }
            if(t.mode!=null) button("Sound mode: "+t.mode) { soundbarValues("Sound mode",SoundbarClient.modes,ActionKind.SOUNDBAR_MODE) }
            t.codec?.let { label("Audio format: "+it) }
            label("Local controls only. Your soundbar may reject some listed inputs or modes; each change is checked against device readback.")
            button("Refresh") { soundbar() };requestFirstFocus()
        }
    }
    private fun soundbarValues(title:String,values:List<String>,kind:ActionKind) {
        page(title,::soundbar)
        for(value in values) button(value.replace('_',' ')) { run(listOf(HomeAction(kind,detail=value,name=value))) }
        requestFirstFocus()
    }
    private fun confirmScreenOff(actions:List<HomeAction>) {
        page("Turn the screen off?",::television)
        label("Playback is not stopped. Use the assigned key or D-pad/OK to request screen wake.")
        button("Turn screen off") { runNow(actions) }
        requestFirstFocus()
    }
    private fun run(actions:List<HomeAction>) {
        if(actions.any { it.kind==ActionKind.TV_SCREEN_OFF }) confirmScreenOff(actions) else runNow(actions)
    }
    private fun runNow(actions:List<HomeAction>) {
        val config=cfg
        task({
            ProfileRunner().run(config,actions).also { results ->
                val off=results.any { it.action.kind==ActionKind.TV_SCREEN_OFF && it.message=="Verified" }
                val on=results.any { it.action.kind==ActionKind.TV_SCREEN_ON && it.message=="Verified" }
                if(off || on) main.post { screenState(off) }
            }
        }) { results ->
            page("Result",::home)
            for(r in results) label(r.action.pretty()+" · "+r.message)
            requestFirstFocus()
        }
    }
    override fun dispatchKeyEvent(event:KeyEvent):Boolean {
        if(event.keyCode==KeyEvent.KEYCODE_BACK) {
            if(event.action==KeyEvent.ACTION_UP) { if(busy) close() else backPage?.invoke() ?: close() }
            return true
        }
        return super.dispatchKeyEvent(event)
    }
    fun dispose() { disposed=true;request++;worker.shutdown() }
}
