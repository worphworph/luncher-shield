package com.luncher.launcher.settings.smarthome

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import android.graphics.Color
import android.graphics.Typeface
import android.os.Handler
import android.os.Looper
import android.view.KeyEvent
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import java.util.concurrent.Executors
import com.luncher.launcher.settings.R
import com.luncher.launcher.settings.SettingsGraph
import com.luncher.launcher.ui.AdaptiveTheme
import com.luncher.domain.appearance.adaptiveForeground

/** Fixed tab strip and short nested pages in a focusable side window; no activity is started. */
internal class SmartHomePanel(
    context:Context,private val store:SmartHomeStore,private val close:()->Unit,
    private val screenState:(Boolean)->Unit
):LinearLayout(context) {
    private enum class Category(val title:String,val icon:Int) {
        SHORTCUTS("Shortcuts",R.drawable.smart_home_star), LIGHTING("Lighting",R.drawable.smart_home_lightbulb),
        TV("TV",R.drawable.smart_home_tv), SOUNDBAR("Soundbar",R.drawable.smart_home_speaker)
    }
    private val worker=Executors.newSingleThreadExecutor()
    private val main=Handler(Looper.getMainLooper())
    private val contents=LinearLayout(context).apply { orientation=VERTICAL }
    private val status=TextView(context).apply { textSize=14f;setTextColor(0xffc4c4c4.toInt()) }
    private val tabs=mutableListOf<Button>()
    private var active=Category.SHORTCUTS
    private var disposed=false
    private var busy=false
    private var pendingCategory:Category?=null
    private var first:View?=null
    private var backPage:(()->Unit)?=null
    private var request=0
    private var fade=0
    private var hueCache:HueInventory?=null
    private var tvCache:TvSnapshot?=null
    private var soundbarCache:SoundbarSnapshot?=null
    private val cfg get()=store.read()
    private val accent=runCatching {
        val graph=(context.applicationContext as SettingsGraph.Owner).settingsGraph
        AdaptiveTheme.roles(graph.appearanceSettings.read().theme).homeAccent
    }.getOrDefault(0xffff7043.toInt())
    private val panelColor=0xff101418.toInt()
    private val rowColor=0xff20262c.toInt()
    private val focusText=adaptiveForeground(accent)
    private fun rounded(color:Int,radius:Int=12,stroke:Int?=null)=GradientDrawable().apply {
        setColor(color);cornerRadius=dp(radius).toFloat();if(stroke!=null) setStroke(dp(2),stroke)
    }
    private fun decorate(button:Button,icon:Int,tab:Boolean) {
        val colors=ColorStateList(arrayOf(intArrayOf(android.R.attr.state_focused),intArrayOf()),
            intArrayOf(focusText,0xffeef1f5.toInt()))
        button.setTextColor(colors)
        button.backgroundTintList=null
        button.background=StateListDrawable().apply {
            addState(intArrayOf(android.R.attr.state_focused),rounded(accent,12,0xffedf1f5.toInt()))
            addState(intArrayOf(android.R.attr.state_activated),rounded(rowColor,12,accent))
            addState(intArrayOf(),rounded(rowColor))
        }
        button.stateListAnimator=null
        val graphic=context.getDrawable(icon)?.mutate()?.apply {
            setBounds(0,0,dp(if(tab)22 else 24),dp(if(tab)22 else 24));setTintList(colors)
        }
        if(tab) {
            button.setCompoundDrawables(null,graphic,null,null);button.compoundDrawablePadding=dp(3)
            button.gravity=Gravity.CENTER;button.textSize=12f
        } else {
            button.setCompoundDrawablesRelative(graphic,null,null,null);button.compoundDrawablePadding=dp(12)
            button.gravity=Gravity.START or Gravity.CENTER_VERTICAL;button.textSize=17f
            button.setPadding(dp(12),dp(8),dp(12),dp(8));button.minHeight=dp(48)
        }
    }
    init {
        orientation=VERTICAL;setPadding(dp(12),dp(12),dp(12),dp(12))
        background=rounded(panelColor,18)
        clipToOutline=true
        isFocusable=false
        addView(TextView(context).apply { text="Smart Home";textSize=24f;setTextColor(Color.WHITE) })
        val strip=LinearLayout(context).apply { orientation=HORIZONTAL }
        for(category in Category.entries) {
            val tab=Button(context).apply {
                text=category.title;isAllCaps=false;textSize=13f;minWidth=0;minimumWidth=0
                setPadding(dp(1),dp(5),dp(1),dp(4));id=View.generateViewId();isFocusable=true
                decorate(this,category.icon,true)
                setOnClickListener { if(!busy) select(category) }
                setOnFocusChangeListener { _,hasFocus ->
                    if(hasFocus && !disposed && category!=active) {
                        if(busy) pendingCategory=category else select(category)
                    } else if(hasFocus && category==active) pendingCategory=null
                }
            }
            tabs.add(tab);strip.addView(tab,LayoutParams(0,dp(62),1f).apply { marginEnd=dp(3) })
        }
        for(i in tabs.indices) {
            if(i>0) tabs[i].nextFocusLeftId=tabs[i-1].id
            if(i<tabs.lastIndex) tabs[i].nextFocusRightId=tabs[i+1].id
        }
        addView(strip)
        addView(status)
        addView(ScrollView(context).apply { isFillViewport=true;addView(contents) },LayoutParams(-1,0,1f))
        select(Category.SHORTCUTS)
    }
    private fun dp(n:Int)=(n*resources.displayMetrics.density+.5f).toInt()
    private fun label(text:String) { contents.addView(TextView(context).apply { this.text=text;textSize=16f;setTextColor(Color.WHITE);setPadding(0,dp(5),0,dp(5)) }) }
    private fun button(text:String, icon:Int=R.drawable.smart_home_tune, action:()->Unit):Button=Button(context).apply {
        this.text=text;isAllCaps=false;isFocusable=true;id=View.generateViewId();setOnClickListener { if(!busy) action() }
        decorate(this,icon,false)
        contents.addView(this,LayoutParams(-1,-2).apply { topMargin=dp(4) })
        if(first==null) {
            first=this;nextFocusUpId=tabs[active.ordinal].id;tabs.forEach { it.nextFocusDownId=id }
            // ScrollView's geometric search may keep focus inside content after a restored
            // selection. Its first row always returns to the corresponding tab on D-pad Up.
            setOnKeyListener { _,key,event ->
                if(key!=KeyEvent.KEYCODE_DPAD_UP) false
                else {
                    if(event.action==KeyEvent.ACTION_UP) tabs[active.ordinal].requestFocus()
                    true
                }
            }
        }
    }
    private fun page(title:String,back:(()->Unit)?) {
        contents.removeAllViews();first=null;backPage=back;status.text=title
        if(back!=null) button("Back",R.drawable.smart_home_arrow_back,back)
    }
    private fun select(category:Category) {
        pendingCategory=null
        active=category
        tabs.forEachIndexed { i,tab ->
            val selected=i==active.ordinal
            tab.isActivated=selected;tab.setTypeface(null,if(selected) Typeface.BOLD else Typeface.NORMAL)
            tab.contentDescription=Category.entries[i].title+(if(selected) " · selected" else "")
        }
        showSelected()
    }
    private fun showSelected() {
        when(active) { Category.SHORTCUTS->shortcuts();Category.LIGHTING->lighting();Category.TV->television();Category.SOUNDBAR->soundbar() }
    }
    fun requestFirstFocus() { post {
        if(!disposed) {
            if(backPage==null) tabs[active.ordinal].requestFocus() else first?.requestFocus()
        }
    } }
    private fun <T>task(work:()->T,done:(T)->Unit) {
        if(disposed || busy) return
        busy=true;val id=++request;status.text="Working…"
        worker.execute {
            val r=runCatching(work)
            main.post {
                if(disposed || id!=request) return@post
                busy=false
                r.onSuccess(done).onFailure { status.text="Local device unavailable; check its connection." }
                val next=pendingCategory
                pendingCategory=null
                if(next!=null && next!=active && tabs[next.ordinal].hasFocus()) select(next)
            }
        }
    }
    private fun focusOn(view:View?) {
        if(view==null) requestFirstFocus() else post { if(!disposed && view.isAttachedToWindow) view.requestFocus() }
    }
    private fun shortcuts() {
        page("Your shortcuts and profiles",null)
        val profiles=cfg.profiles
        if(profiles.isEmpty()) label("Create your own shortcuts or profiles in Luncher settings.")
        // Saved shortcuts/profiles are already an explicit user-selected action. Short OK runs them directly.
        for(profile in profiles) button(profile.name,profile.icon.drawable) { runNow(profile.actions) }
        button("Close",R.drawable.smart_home_close,close)
        requestFirstFocus()
    }
    private fun lighting(refresh:Boolean=false) {
        page("Rooms · zones · lights",null)
        val config=cfg
        if(config.hueEndpoint()==null) { label("Connect and pair a Hue bridge in Luncher settings.");button("Close",R.drawable.smart_home_close,close);requestFirstFocus();return }
        val cached=hueCache
        if(!refresh && cached!=null) { showLights(cached);return }
        task({ HueClient().inventory(config) }) { inventory -> hueCache=inventory;showLights(inventory) }
    }
    private fun showLights(inventory:HueInventory,focusId:String?=null) {
        page("Rooms · zones",null)
        var restore:View?=null
        fun groupRows(title:String,groups:List<HueTarget>) {
            if(groups.isEmpty()) return
            label(title)
            for(group in groups) {
                val entry=button(group.name,R.drawable.smart_home_lightbulb) {
                    target(group,inventory,{ showLights(inventory,group.id) })
                }
                if(group.id==focusId) restore=entry
            }
        }
        groupRows("Rooms",inventory.rooms)
        groupRows("Zones and groups",inventory.zonesAndGroups)
        if(inventory.otherLights.isNotEmpty()) {
            val entry=button("Other lights · "+inventory.otherLights.size,R.drawable.smart_home_lightbulb) { otherLights(inventory) }
            if(focusId=="other-lights") restore=entry
        }
        if(inventory.rooms.isEmpty() && inventory.zonesAndGroups.isEmpty() && inventory.otherLights.isEmpty())
            label("No controllable lights reported.")
        button("Refresh",R.drawable.smart_home_refresh) { lighting(true) }
        focusOn(restore)
    }
    private fun otherLights(inventory:HueInventory,focusId:String?=null) {
        page("Other lights",{ showLights(inventory,"other-lights") })
        var restore:View?=null
        for(light in inventory.otherLights) {
            val entry=button(light.name,R.drawable.smart_home_lightbulb) {
                target(light,inventory,{ otherLights(inventory,light.id) })
            }
            if(light.id==focusId) restore=entry
        }
        focusOn(restore)
    }
    private fun target(t:HueTarget,inventory:HueInventory,back:()->Unit,memberFocus:String?=null) {
        page(t.name,back)
        label(if(t.on) "On" else "Off")
        fun action(kind:ActionKind,value:Int=0,detail:String="",name:String=t.name) =
            HomeAction(kind,t.id,value,fade,detail,name)
        button("On",R.drawable.smart_home_power_settings_new) { run(listOf(action(ActionKind.HUE_ON))) }
        button("Off",R.drawable.smart_home_power_settings_new) { run(listOf(action(ActionKind.HUE_OFF))) }
        button("Toggle",R.drawable.smart_home_power_settings_new) { run(listOf(action(ActionKind.HUE_TOGGLE))) }
        if(t.brightness!=null) button("Brightness",R.drawable.smart_home_brightness_6) {
            page("Brightness · "+t.name,{ target(t,inventory,back) })
            slider("Brightness",1,254,t.brightness) { run(listOf(action(ActionKind.HUE_BRIGHTNESS,it))) };requestFirstFocus()
        }
        button("Fade · ${fade/10.0} s",R.drawable.smart_home_timer) {
            page("Fade · "+t.name,{ target(t,inventory,back) })
            slider("Fade (0.1 seconds)",0,100,fade) { fade=it; target(t,inventory,back) };requestFirstFocus()
        }
        if(t.scenes.isNotEmpty()) button("Scenes",R.drawable.smart_home_scene) {
            page("Scenes · "+t.name,{ target(t,inventory,back) })
            for(scene in t.scenes) button(scene.name,R.drawable.smart_home_scene) { run(listOf(action(ActionKind.HUE_SCENE,detail=scene.id,name=scene.name))) }
            requestFirstFocus()
        }
        var restore:View?=null
        val members=inventory.members(t)
        if(members.isNotEmpty()) {
            label("Lamps")
            for(light in members) {
                val entry=button(light.name,R.drawable.smart_home_lightbulb) {
                    target(light,inventory,{ target(t,inventory,back,light.id) })
                }
                if(light.id==memberFocus) restore=entry
            }
        }
        focusOn(restore)
    }
    private fun slider(title:String,min:Int,max:Int,current:Int,step:Int=1,apply:(Int)->Unit) {
        val value=TextView(context).apply { text="$title: $current";setTextColor(Color.WHITE) }
        contents.addView(value)
        val seek=SeekBar(context).apply {
            this.max=(max-min)/step;progress=((current-min)/step).coerceIn(0,this.max);keyProgressIncrement=if(this.max>100) 10 else 1
            isFocusable=true;contentDescription=title
            setOnSeekBarChangeListener(object:SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(bar:SeekBar,p:Int,fromUser:Boolean) { value.text="$title: ${p*step+min}" }
                override fun onStartTrackingTouch(bar:SeekBar)=Unit
                override fun onStopTrackingTouch(bar:SeekBar)=Unit
            })
        }
        contents.addView(seek,LayoutParams(-1,-2))
        button("Apply $title") { apply(seek.progress*step+min) }
    }
    private fun television(refresh:Boolean=false) {
        page("TV",null)
        val config=cfg
        if(config.tvEndpoint()==null) { label("Connect a Philips TV in Luncher settings.");button("Close",R.drawable.smart_home_close,close);requestFirstFocus();return }
        val cached=tvCache
        if(!refresh && cached!=null) { showTv(cached);return }
        task({ PhilipsClient().snapshot(config) }) { t -> tvCache=t;showTv(t) }
    }
    private fun showTv(t:TvSnapshot) {
        page("TV",null)
        if(t.screen!=null) button("Screen · "+t.screen,R.drawable.smart_home_tv) {
            // A direct TV row is the explicit one-press screen toggle. Profiles keep their
            // separate confirmation; only verified screen-off triggers the wake sequence.
            runNow(listOf(HomeAction(if(t.screen=="On") ActionKind.TV_SCREEN_OFF else ActionKind.TV_SCREEN_ON)))
        }
        if(t.volume!=null && t.min!=null && t.max!=null && t.max>=t.min) button("Volume · "+t.volume,R.drawable.smart_home_volume_up) {
            page("TV volume",{ showTv(t) })
            slider("Volume",t.min,t.max,t.volume) { run(listOf(HomeAction(ActionKind.TV_VOLUME,value=it))) }
            requestFirstFocus()
        }
        if(t.muted!=null) button(if(t.muted) "Unmute" else "Mute",R.drawable.smart_home_volume_off) { run(listOf(HomeAction(if(t.muted) ActionKind.TV_UNMUTE else ActionKind.TV_MUTE))) }
        if(t.ambilightPower!=null || t.styles.isNotEmpty() || t.menu.isNotEmpty() || t.huePower!=null) button("Ambilight",R.drawable.smart_home_palette) { tvAmbilight(t) }
        button("Refresh",R.drawable.smart_home_refresh) { television(true) }
        requestFirstFocus()
    }
    private fun tvAmbilight(t:TvSnapshot) {
        page("TV · Ambilight",{ showTv(t) })
        if(t.ambilightPower=="On" || t.ambilightPower=="Off") button(if(t.ambilightPower=="On") "Ambilight off" else "Ambilight on",R.drawable.smart_home_lightbulb) {
            run(listOf(HomeAction(if(t.ambilightPower=="On") ActionKind.TV_AMBILIGHT_OFF else ActionKind.TV_AMBILIGHT_ON)))
        }
        val styleGroups=t.menu.filter { it.type==TvMenuType.CHOICE }
        if(t.styles.isNotEmpty() || styleGroups.isNotEmpty()) button("Style",R.drawable.smart_home_palette) {
            page("Ambilight style",{ tvAmbilight(t) })
            if(styleGroups.isNotEmpty()) for(group in styleGroups) button(group.title+(if(group.active) " · Active" else ""),R.drawable.smart_home_palette) {
                page(group.title,{ tvAmbilight(t) })
                for(choice in group.choices) button(choice.title+(if(choice.id==group.selectedId) " · Selected" else ""),R.drawable.smart_home_palette) {
                    run(listOf(HomeAction(ActionKind.TV_AMBILIGHT_MENU,group.context,detail=choice.stableId,name=group.title+" · "+choice.title)))
                }
                requestFirstFocus()
            } else for(style in t.styles) if(style!="OFF") button(style.replace('_',' '),R.drawable.smart_home_palette) {
                run(listOf(HomeAction(ActionKind.TV_AMBILIGHT_STYLE,detail=style,name=style)))
            }
            requestFirstFocus()
        }
        for(control in t.menu.filter { it.type==TvMenuType.SLIDER }) button(control.title+" · "+control.value,
            if(control.context=="ambilight_brightness") R.drawable.smart_home_brightness_6 else R.drawable.smart_home_palette) {
            page("Ambilight · "+control.title,{ tvAmbilight(t) })
            slider(control.title,control.min,control.max,control.value,control.step) {
                run(listOf(HomeAction(ActionKind.TV_AMBILIGHT_MENU,control.context,value=it,name=control.title)))
            }
            requestFirstFocus()
        }
        if(t.huePower!=null) button("Advanced",R.drawable.smart_home_tune) {
            page("Ambilight · Advanced",{ tvAmbilight(t) })
            button(if(t.huePower=="On") "Ambilight + Hue off" else "Ambilight + Hue on",R.drawable.smart_home_lightbulb) {
                run(listOf(HomeAction(if(t.huePower=="On") ActionKind.TV_AMBILIGHT_HUE_OFF else ActionKind.TV_AMBILIGHT_HUE_ON)))
            }
            requestFirstFocus()
        }
        requestFirstFocus()
    }
    private fun soundbar(refresh:Boolean=false) {
        page("Soundbar",null)
        val config=cfg
        if(config.soundbarEndpoint()==null) { label("Connect the soundbar in Luncher settings. Local IP Control must be enabled.");button("Close",R.drawable.smart_home_close,close);requestFirstFocus();return }
        val cached=soundbarCache
        if(!refresh && cached!=null) { showSoundbar(cached);return }
        task({ SoundbarClient().snapshot(config) }) { t -> soundbarCache=t;showSoundbar(t) }
    }
    private fun showSoundbar(t:SoundbarSnapshot) {
        page("Soundbar",null)
        if(t.power!=null || t.volume!=null || t.muted!=null) button("Power & sound",R.drawable.smart_home_power_settings_new) { soundbarBasic(t) }
        if(t.input!=null) button("Input · "+t.input,R.drawable.smart_home_input) { soundbarValues("Input",SoundbarClient.inputs,ActionKind.SOUNDBAR_INPUT,t) }
        if(t.mode!=null) button("Sound mode · "+t.mode,R.drawable.smart_home_surround_sound) { soundbarValues("Sound mode",SoundbarClient.modes,ActionKind.SOUNDBAR_MODE,t) }
        if(t.codec!=null) button("Audio info",R.drawable.smart_home_info) {
            page("Soundbar · Audio info",{ showSoundbar(t) })
            label("Audio format: "+t.codec);label("Input: "+(t.input ?: "Unavailable"));requestFirstFocus()
        }
        button("Refresh",R.drawable.smart_home_refresh) { soundbar(true) };requestFirstFocus()
    }
    private fun soundbarBasic(t:SoundbarSnapshot) {
        page("Soundbar · Power & sound",{ showSoundbar(t) })
        if(t.power!=null) button(if(t.power) "Power off" else "Power on",R.drawable.smart_home_power_settings_new) { run(listOf(HomeAction(if(t.power) ActionKind.SOUNDBAR_POWER_OFF else ActionKind.SOUNDBAR_POWER_ON))) }
        if(t.volume!=null) button("Volume · "+t.volume,R.drawable.smart_home_volume_up) {
            page("Soundbar volume",{ soundbarBasic(t) })
            slider("Volume",0,100,t.volume) { run(listOf(HomeAction(ActionKind.SOUNDBAR_VOLUME,value=it))) };requestFirstFocus()
        }
        if(t.muted!=null) button(if(t.muted) "Unmute" else "Mute",R.drawable.smart_home_volume_off) { run(listOf(HomeAction(if(t.muted) ActionKind.SOUNDBAR_UNMUTE else ActionKind.SOUNDBAR_MUTE))) }
        requestFirstFocus()
    }
    private fun soundbarValues(title:String,values:List<String>,kind:ActionKind,t:SoundbarSnapshot) {
        page(title,{ showSoundbar(t) })
        for(value in values) button(value.replace('_',' '),if(kind==ActionKind.SOUNDBAR_INPUT) R.drawable.smart_home_input else R.drawable.smart_home_surround_sound) { run(listOf(HomeAction(kind,detail=value,name=value))) }
        label("The soundbar may reject some local values; changes are checked by readback.")
        requestFirstFocus()
    }
    private fun confirmScreenOff(actions:List<HomeAction>) {
        page("Turn the screen off?",::showSelected)
        label("Playback is not stopped by this command. Use the assigned key or D-pad/OK to request screen wake.")
        button("Turn screen off",R.drawable.smart_home_power_settings_new) { runNow(actions) }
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
            if(actions.any { it.kind.area==DeviceArea.LIGHTING }) hueCache=null
            if(actions.any { it.kind.area==DeviceArea.TV }) tvCache=null
            if(actions.any { it.kind.area==DeviceArea.SOUNDBAR }) soundbarCache=null
            page("Result",::showSelected)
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
