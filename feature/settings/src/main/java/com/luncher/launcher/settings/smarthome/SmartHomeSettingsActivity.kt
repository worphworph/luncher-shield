package com.luncher.launcher.settings.smarthome

import android.app.Activity
import android.app.AlertDialog
import android.accessibilityservice.AccessibilityServiceInfo
import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.accessibility.AccessibilityManager
import android.widget.Button
import android.widget.ArrayAdapter
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ListView
import android.text.TextWatcher
import android.text.Editable
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import java.util.concurrent.Executors

/** Explicit configuration; no device I/O merely because the module is enabled. */
class SmartHomeSettingsActivity:Activity() {
    private lateinit var store:SmartHomeStore
    private lateinit var discovery:LanDiscovery
    private lateinit var column:LinearLayout
    private lateinit var status:TextView
    private val executor=Executors.newSingleThreadExecutor()
    private var working=false
    private var capture=false
    private var wakeTvDialog:AlertDialog?=null
    private var editing=false
    private var draftIndex:Int?=null
    private var draftName=""
    private var draftIcon=ProfileIcon.STAR
    private var draftMaterialIcon=""
    private var draftIconColor:Int?=null
    private var draftIconOpacity:Int=100
    private var configuringCenter=false
    private var configuringColors=false
    private var draftFirstActionSelected=false
    private val draftActions=mutableListOf<HomeAction>()
    override fun onCreate(state:Bundle?) {
        super.onCreate(state)
        store=SmartHomeStore(this); discovery=LanDiscovery(this)
        showMain()
        if(android.os.Build.VERSION.SDK_INT>=33) onBackInvokedDispatcher.registerOnBackInvokedCallback(
            android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT) {
            if(configuringColors) centerAppearance("Colors") else if(editing || configuringCenter) showMain() else finish()
        }
    }
    override fun onResume() { super.onResume(); if(::store.isInitialized && !editing && !working && !configuringCenter) showMain() }
    override fun onPause() { wakeTvDialog?.dismiss();stopCapture();super.onPause() }
    override fun onDestroy() { wakeTvDialog?.dismiss();stopCapture();discovery.cancel();executor.shutdownNow();super.onDestroy() }
    private fun dp(n:Int)=(n*resources.displayMetrics.density+.5f).toInt()
    private fun screen(title:String) {
        column=LinearLayout(this).apply { orientation=LinearLayout.VERTICAL;setPadding(dp(24),dp(16),dp(24),dp(16)) }
        setContentView(ScrollView(this).apply { isFillViewport=true;addView(column) })
        column.addView(TextView(this).apply { text=title;textSize=25f })
        status=TextView(this);column.addView(status)
    }
    private fun label(text:String) { column.addView(TextView(this).apply { this.text=text;textSize=16f;setPadding(0,dp(5),0,dp(5)) }) }
    private fun button(text:String,action:()->Unit):Button=Button(this).apply {
        this.text=text;isAllCaps=false;isFocusable=true;setOnClickListener { if(!working) action() };column.addView(this)
    }
    private fun save(transform:(SmartHomeConfig)->SmartHomeConfig) {
        store.edit(transform);SmartHomeHotkeyService.configurationChanged()
    }
    private fun accessibilityEnabled():Boolean {
        val m=getSystemService(ACCESSIBILITY_SERVICE) as AccessibilityManager
        return m.getEnabledAccessibilityServiceList(AccessibilityServiceInfo.FEEDBACK_ALL_MASK).any {
            it.resolveInfo.serviceInfo.packageName==packageName &&
                it.resolveInfo.serviceInfo.name==SmartHomeHotkeyService::class.java.name
        }
    }
    private fun showMain() {
        editing=false;configuringCenter=false;configuringColors=false; screen("Smart Home")
        val cfg=store.read()
        button(if(cfg.enabled) "Smart Home: On" else "Smart Home: Off") {
            save { it.copy(enabled=!it.enabled) };showMain()
        }.requestFocus()
        button("Control Center appearance") { centerAppearance() }
        button("Control Center quick actions") { quickActions() }
        label("Custom shortcuts and profiles")
        for((index,p) in cfg.profiles.withIndex()) showIcon(button("${p.name} · ${p.actions.size} actions") { editProfile(index,p) },p.icon,p.materialIcon,p.iconColor,p.iconOpacity)
        button("New shortcut / profile") { editProfile(null,HomeProfile("",emptyList())) }
        label("Optional local control. No background polling. The global hotkey needs Android Accessibility permission; it observes only the assigned non-text remote key and does not read screen content. Other hotkey accessibility services may take precedence.")
        button("Accessibility permission: "+if(accessibilityEnabled()) "Granted" else "Not granted") {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        }
        button("Remote key: "+if(cfg.key==0) "Not assigned" else SafeRemoteKeys.title(cfg.key)) {
            capture=SmartHomeHotkeyService.startKeyCapture { key ->
                stopCapture()
                if(key==null) status.text="Key assignment cancelled."
                else {
                    val wake=store.read().wakeTv
                    if(wake.key==key && wake.gesture!=WakeTvGesture.LONG)
                        toast("The Control Center key can only share Wake TV as Long press.")
                    else save { it.copy(key=key) }
                    showMain()
                }
            }
            status.text=if(capture) "Press the desired remote key (Netflix on Shield, Menu, colour, function or spare button). Back cancels."
                else "Enable Smart Home Accessibility permission before assigning a remote key."
        }
        if(cfg.key!=0) button("Clear remote key") { save { it.copy(key=0) };showMain() }
        button("Wake TV") { configureWakeTv() }
        label("Lighting · Hue: "+if(cfg.hueEndpoint()!=null) "Paired" else "Not connected")
        button("Discover Hue bridge") { discover("_hue._tcp.",::chooseHue) }
        button("Hue bridge IP") { address("Hue bridge IP",cfg.hueIp,::chooseHue) }
        if(cfg.hueEndpoint()!=null) button("Forget Hue connection") {
            AlertDialog.Builder(this).setMessage("Remove the locally stored Hue connection? This does not change Hue lights or other Hue apps.")
                .setPositiveButton("Forget") { _,_->save { it.copy(hueIp="",huePin="",hueToken="") };showMain() }
                .setNegativeButton("Cancel",null).show()
        }
        label("TV: "+if(cfg.tvEndpoint()!=null) cfg.tvIp else "Not connected")
        button("Discover Philips TV") { discover("_philipstv_rpc._tcp.",::chooseTv) }
        button("Philips TV IP") { address("Philips TV IP",cfg.tvIp,::chooseTv) }
        if(cfg.tvEndpoint()!=null) button("Forget TV connection") { save { it.copy(tvIp="") };showMain() }
        label("Soundbar · local IP Control: "+if(cfg.soundbarEndpoint()!=null) "Connected" else "Not connected")
        button("Discover soundbar") { discover("_airplay._tcp.",::chooseSoundbar) }
        button("Soundbar IP") { address("Soundbar IP",cfg.soundbarIp,::chooseSoundbar) }
        if(cfg.soundbarEndpoint()!=null) button("Forget soundbar connection") {
            SoundbarClient.forget(cfg.soundbarEndpoint())
            save { it.copy(soundbarIp="",soundbarPin="") };showMain()
        }
        label("Local IP Control must be enabled on the soundbar. No cloud account or credentials are used.")
    }
    private fun stopCapture() { capture=false;SmartHomeHotkeyService.stopKeyCapture() }
    override fun dispatchKeyEvent(event:KeyEvent):Boolean {
        if(capture && SmartHomeHotkeyService.captureFromFocusedWindow(event)) return true
        if(capture && event.keyCode==KeyEvent.KEYCODE_BACK) {
            if(event.action==KeyEvent.ACTION_UP) { stopCapture();status.text="Key assignment cancelled." }
            return true
        }
        return super.dispatchKeyEvent(event)
    }
    /** One draft dialog; capture, gesture, hold length, Screen On, clear and save stay together. */
    private fun configureWakeTv() {
        var draft=store.read().wakeTv
        var assigning=false
        val box=LinearLayout(this).apply { orientation=LinearLayout.VERTICAL;setPadding(dp(20),dp(8),dp(20),dp(8)) }
        fun row(text:String,action:()->Unit)=Button(this).apply {
            this.text=text;isAllCaps=false;isFocusable=true;setOnClickListener { action() };box.addView(this)
        }
        val notice=TextView(this).apply { textSize=14f }
        lateinit var assign:Button
        lateinit var gesture:Button
        val holdLabel=TextView(this).apply { textSize=16f }
        val hold=SeekBar(this).apply {
            max=15;keyProgressIncrement=1;isFocusable=true
            setOnKeyListener { _,key,_->horizontalSliderBoundary(this,key) }
        }
        fun render() {
            assign.text="Assign key: "+if(draft.key==0) "Not assigned" else SafeRemoteKeys.title(draft.key)
            gesture.text="Gesture: "+draft.gesture.title
            holdLabel.text="Hold duration: "+draft.holdMillis+" ms"
            val visible=if(draft.gesture==WakeTvGesture.LONG) View.VISIBLE else View.GONE
            holdLabel.visibility=visible;hold.visibility=visible
        }
        fun endAssignment() {
            assigning=false;SmartHomeHotkeyService.stopKeyCapture()
        }
        assign=row("Assign key") {
            assigning=SmartHomeHotkeyService.startKeyCapture { key ->
                endAssignment()
                if(key==null) notice.text="Key assignment cancelled."
                else {
                    val candidate=draft.copy(key=key)
                    if(!candidate.validFor(store.read().key)) notice.text="A shared Control Center key requires Long press."
                    else { draft=candidate;notice.text="";render() }
                }
            }
            notice.text=if(assigning) "Press the desired remote key. Back cancels assignment."
                else "Enable Smart Home Accessibility permission before assigning a remote key."
        }
        gesture=row("Gesture") {
            val values=WakeTvGesture.entries
            val candidate=draft.copy(gesture=values[(values.indexOf(draft.gesture)+1)%values.size])
            if(candidate.key!=0 && !candidate.validFor(store.read().key)) {
                notice.text="A shared Control Center key requires Long press. Assign a different key to select Short or Double."
            } else { draft=candidate;notice.text="";render() }
        }
        val screenOn=android.widget.Switch(this).apply {
            text="Also turn screen on";isChecked=draft.screenOn;isFocusable=true
            setOnCheckedChangeListener { _,checked -> draft=draft.copy(screenOn=checked) }
        }
        box.addView(screenOn)
        box.addView(notice)
        box.addView(holdLabel);box.addView(hold)
        hold.progress=((draft.holdMillis-500)/100).coerceIn(0,15)
        hold.setOnSeekBarChangeListener(object:SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(bar:SeekBar,progress:Int,fromUser:Boolean) {
                draft=draft.copy(holdMillis=500+progress*100);holdLabel.text="Hold duration: "+draft.holdMillis+" ms"
            }
            override fun onStartTrackingTouch(bar:SeekBar)=Unit
            override fun onStopTrackingTouch(bar:SeekBar)=Unit
        })
        val dialog=AlertDialog.Builder(this).setTitle("Wake TV").setView(box)
            .setPositiveButton("Save",null).setNeutralButton("Clear key",null).setNegativeButton("Cancel",null).create()
        dialog.setOnKeyListener { _,key,event ->
            if(!assigning) false
            else if(SmartHomeHotkeyService.captureFromFocusedWindow(event)) true
            else {
                if(key==KeyEvent.KEYCODE_BACK && event.action==KeyEvent.ACTION_UP) {
                    endAssignment();notice.text="Key assignment cancelled."
                }
                true
            }
        }
        dialog.setOnDismissListener { endAssignment();wakeTvDialog=null }
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener { endAssignment();draft=draft.copy(key=0);notice.text="";render() }
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                endAssignment()
                if(draft.key!=0 && !draft.validFor(store.read().key)) notice.text="A shared Control Center key requires Long press."
                else { save { it.copy(wakeTv=draft) };dialog.dismiss() }
            }
            assign.requestFocus()
        }
        wakeTvDialog=dialog;render();dialog.show()
    }

    private fun address(title:String,initial:String,chosen:(String)->Unit) {
        val edit=EditText(this).apply { setSingleLine(true);setText(initial);hint="192.168.x.x" }
        val dialog=AlertDialog.Builder(this).setTitle(title).setView(edit).setPositiveButton("Continue",null).setNegativeButton("Cancel",null).create()
        dialog.setOnShowListener { dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            val ip=edit.text.toString().trim()
            if(!LocalEndpoint.isPrivateAddress(ip)) edit.error="Enter a private LAN IPv4 address."
            else { dialog.dismiss();chosen(ip) }
        } };dialog.show()
    }
    private fun discover(type:String,chosen:(String)->Unit) {
        working=true;status.text="Discovering local devices…"
        discovery.discover(type) { list ->
            if(isFinishing || isDestroyed) return@discover
            working=false;status.text=""
            if(list.isEmpty()) { toast("No device found. Enter its LAN IP manually.");return@discover }
            AlertDialog.Builder(this).setTitle("Choose your device").setItems(list.map { "${it.name} · ${it.ip}" }.toTypedArray()) { _,i->chosen(list[i].ip) }
                .setNegativeButton("Cancel",null).show()
        }
    }
    private fun <T>task(work:()->T,done:(T)->Unit,error:String="Local device unavailable; check its address and connection.") {
        if(working) return
        working=true;status.text="Working…"
        executor.execute {
            val r=runCatching(work)
            runOnUiThread {
                if(isFinishing || isDestroyed) return@runOnUiThread
                working=false;status.text=""
                r.onSuccess(done).onFailure { toast(error) }
            }
        }
    }
    private fun chooseHue(ip:String) {
        task({
            val pin=DirectLanTransport.certificate(ip)
            val info=HueClient().identify(ip,pin)
            Triple(pin,info.optString("name","Hue bridge"),info.optString("bridgeid"))
        },{ (pin,name,id)->
            AlertDialog.Builder(this).setTitle("Verify Hue bridge identity")
                .setMessage("$name\nIP: $ip\nBridge ID: $id\nTLS SHA-256:\n$pin\nConfirm this is your selected local bridge. The identity will be pinned before sending any Hue credential.")
                .setPositiveButton("Trust this bridge") { _,_->pushlink(ip,pin) }
                .setNegativeButton("Cancel",null).show()
        },"Cannot verify Hue bridge over HTTPS.")
    }
    private fun pushlink(ip:String,pin:String) {
        AlertDialog.Builder(this).setTitle("Pair Hue bridge")
            .setMessage("Press the physical link button on your Hue bridge, then select Pair. This creates a new credential for Luncher only.")
            .setPositiveButton("Pair") { _,_->
                task({ HueClient().pair(ip,pin) },{ token ->
                    save { it.copy(hueIp=ip,huePin=pin,hueToken=token) };showMain();toast("Hue bridge paired.")
                },"Pairing failed. Press the bridge link button and reconnect to try again.")
            }.setNegativeButton("Cancel",null).show()
    }
    private fun chooseTv(ip:String) {
        val candidate=store.read().copy(tvIp=ip)
        task({ PhilipsClient().snapshot(candidate).also { require(it.screen!=null || it.volume!=null || it.ambilightPower!=null) } },{ t ->
            AlertDialog.Builder(this).setTitle("Connect Philips TV")
                .setMessage("Device at $ip responded to the local API. Screen: ${t.screen ?: "unavailable"}; Volume: ${t.volume ?: "unavailable"}; Ambilight: ${t.ambilightPower ?: "unavailable"}.")
                .setPositiveButton("Connect") { _,_->save { it.copy(tvIp=ip) };showMain() }
                .setNegativeButton("Cancel",null).show()
        })
    }
    private fun chooseSoundbar(ip:String) {
        task({ DirectLanTransport.certificate(ip,1516) },{ pin ->
            AlertDialog.Builder(this).setTitle("Verify soundbar identity")
                .setMessage("Local IP Control at $ip\nTLS SHA-256:\n$pin\nConfirm this is your soundbar before Luncher opens a local access session.")
                .setPositiveButton("Trust and connect") { _,_->
                    val candidate=store.read().copy(soundbarIp=ip,soundbarPin=pin)
                    task({ SoundbarClient().identify(candidate) },{ identity->
                        val previous=store.read().soundbarEndpoint()
                        if(previous!=candidate.soundbarEndpoint()) SoundbarClient.forget(previous)
                        save { it.copy(soundbarIp=ip,soundbarPin=pin) };showMain();toast("Connected: "+identity)
                    },"Soundbar rejected the local IP Control session.")
                }.setNegativeButton("Cancel",null).show()
        },"Local IP Control unavailable. Check the selected soundbar and its IP Control setting.")
    }
    private fun toast(text:String)=Toast.makeText(this,text,Toast.LENGTH_LONG).show()
    private fun editProfile(index:Int?,profile:HomeProfile) {
        draftIndex=index;draftName=profile.name;draftIcon=profile.icon;draftMaterialIcon=profile.materialIcon;draftIconColor=profile.iconColor;draftIconOpacity=profile.iconOpacity;draftFirstActionSelected=profile.actions.isNotEmpty();draftActions.clear();draftActions.addAll(profile.actions);editing=true;profileScreen()
    }
    private fun profileScreen(focusIcon:Boolean=false) {
        screen("Custom shortcut / profile")
        button("Name: "+draftName.ifBlank { "Unnamed" }) {
            val edit=EditText(this).apply { setSingleLine(true);setText(draftName) }
            AlertDialog.Builder(this).setTitle("Profile name").setView(edit).setPositiveButton("OK") { _,_-> draftName=edit.text.toString().trim().take(80);profileScreen() }
                .setNegativeButton("Cancel",null).show()
        }
        val iconButton=button("Icon: "+draftMaterialIcon.ifBlank { draftIcon.title }.replace('_',' ')) { chooseProfileIcon() }
        showIcon(iconButton,draftIcon,draftMaterialIcon,draftIconColor,draftIconOpacity)
        button("Icon color") { chooseCenterColor("Icon color",draftIconColor,draftIconOpacity,true,profileColor(draftIcon),SampleColorRole.ICON) { color,alpha -> draftIconColor=color;draftIconOpacity=alpha;profileScreen(true) } }
        if(focusIcon) iconButton.post { iconButton.requestFocus() }
        for((i,a) in draftActions.withIndex()) button("${i+1}. ${a.pretty()}") {
            choices("Action",listOf("Remove","Move up","Move down")) { choice ->
                when(choice) {
                    0->draftActions.removeAt(i)
                    1->if(i>0) draftActions.add(i-1,draftActions.removeAt(i))
                    2->if(i<draftActions.lastIndex) draftActions.add(i+1,draftActions.removeAt(i))
                };profileScreen()
            }
        }
        if(draftActions.size<20) button("Add action") {
            choices("Device",listOf("Lighting · Hue","TV","Soundbar")) { when(it) { 0->pickHueAction();1->pickTvAction();else->pickSoundbarAction() } }
        }
        label("Screen Off is always executed last and skipped if an earlier command fails. A single-action profile is a shortcut.")
        button("Save profile") {
            if(draftName.isBlank() || draftActions.isEmpty()) { toast("Enter a name and at least one action.");return@button }
            val p=HomeProfile(draftName,draftActions.toList(),draftIcon,draftMaterialIcon,draftIconColor,draftIconOpacity)
            save { c -> val all=c.profiles.toMutableList();val i=draftIndex;if(i!=null && i in all.indices) all[i]=p else if(all.size<100) all.add(p);c.copy(profiles=all) }
            showMain()
        }
        if(draftIndex!=null) button("Delete profile") {
            AlertDialog.Builder(this).setMessage("Delete this profile?").setPositiveButton("Delete") { _,_->
                save { c->c.copy(profiles=c.profiles.filterIndexed { i,_->i!=draftIndex }) };showMain()
            }.setNegativeButton("Cancel",null).show()
        }
        button("Cancel") { showMain() }
    }
    private fun showIcon(view:TextView,icon:ProfileIcon,material:String="",color:Int?=null,opacity:Int=100) {
        val custom=MaterialIconCatalog.drawable(this,material,color ?: profileColor(icon))
        val graphic=(custom ?: getDrawable(icon.drawable)?.mutate())?.apply {
            setBounds(0,0,dp(24),dp(24))
            alpha=opacity.coerceIn(0,100)*255/100
            if(custom==null) { setTint(color ?: profileColor(icon)) }
        }
        view.setCompoundDrawablesRelative(graphic,null,null,null);view.compoundDrawablePadding=dp(12)
    }
    private fun chooseProfileIcon() {
        val panel=LinearLayout(this).apply { orientation=LinearLayout.VERTICAL;setPadding(dp(12),dp(8),dp(12),dp(8)) }
        val input=EditText(this).apply { hint="Search Material icons";setSingleLine(true);id=View.generateViewId();showSoftInputOnFocus=false }
        val list=ListView(this).apply { id=View.generateViewId();isFocusable=true;isFocusableInTouchMode=true;dividerHeight=0 }
        input.nextFocusDownId=list.id;list.nextFocusUpId=input.id
        val keyboard=getSystemService(INPUT_METHOD_SERVICE) as android.view.inputmethod.InputMethodManager
        fun openSearchKeyboard() {
            input.requestFocus()
            input.post {
                input.showSoftInputOnFocus=true
                keyboard.showSoftInput(input,android.view.inputmethod.InputMethodManager.SHOW_IMPLICIT)
                input.showSoftInputOnFocus=false
            }
        }
        input.setOnClickListener { openSearchKeyboard() }
        data class Item(val title:String,val icon:ProfileIcon,val material:String)
        var rows=emptyList<Item>()
        val adapter=object:ArrayAdapter<Item>(this,android.R.layout.simple_list_item_1,mutableListOf<Item>()) {
            override fun getView(position:Int,convertView:View?,parent:ViewGroup):View {
                val row=super.getView(position,convertView,parent) as TextView
                val item=getItem(position)!!
                row.text=item.title;showIcon(row,item.icon,item.material,draftIconColor,draftIconOpacity)
                return row
            }
        }
        list.adapter=adapter
        // AbsListView consumes Up at the top item instead of following nextFocusUpId.
        // On TV the search box therefore needs an explicit handoff at the list boundary.
        list.setOnKeyListener { _,key,event ->
            if(key==KeyEvent.KEYCODE_DPAD_UP && list.selectedItemPosition<=0) {
                if(event.action==KeyEvent.ACTION_DOWN) input.requestFocus()
                true
            } else false
        }
        input.setOnKeyListener { _,key,event ->
            when {
                key==KeyEvent.KEYCODE_DPAD_CENTER || key==KeyEvent.KEYCODE_NUMPAD_ENTER -> {
                    if(event.action==KeyEvent.ACTION_UP) openSearchKeyboard()
                    true
                }
                key==KeyEvent.KEYCODE_DPAD_DOWN && rows.isNotEmpty() -> {
                    if(event.action==KeyEvent.ACTION_DOWN) {
                        keyboard.hideSoftInputFromWindow(input.windowToken,0)
                        list.requestFocus();list.setSelection(0)
                    }
                    true
                }
                else->false
            }
        }
        fun filter(q:String) {
            val term=q.trim().lowercase(java.util.Locale.ROOT)
            val old=ProfileIcon.entries.filter { term.isBlank() || it.title.lowercase(java.util.Locale.ROOT).contains(term) }
                .map { Item(it.title,it,"") }
            rows=old+MaterialIconCatalog.search(this,q).map { Item(it.title,ProfileIcon.STAR,it.name) }
            adapter.clear();adapter.addAll(rows);adapter.notifyDataSetChanged()
        }
        panel.addView(input,LinearLayout.LayoutParams(-1,-2));panel.addView(list,LinearLayout.LayoutParams(-1,dp(320)))
        filter("")
        input.addTextChangedListener(object:TextWatcher {
            override fun beforeTextChanged(s:CharSequence?,start:Int,count:Int,after:Int)=Unit
            override fun onTextChanged(s:CharSequence?,start:Int,before:Int,count:Int) { filter(s?.toString().orEmpty()) }
            override fun afterTextChanged(s:Editable?)=Unit
        })
        val dialog=AlertDialog.Builder(this).setTitle("Profile icon").setView(panel).setNegativeButton("Cancel",null).create()
        list.setOnItemClickListener { _,_,index,_ ->
            rows.getOrNull(index)?.let { item -> draftIcon=item.icon;draftMaterialIcon=item.material;dialog.dismiss();profileScreen(true) }
        }
        dialog.setOnShowListener {
            dialog.window?.setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN)
            val i=rows.indexOfFirst { it.icon==draftIcon && it.material==draftMaterialIcon }
            list.setSelection(i.coerceAtLeast(0));input.requestFocus()
        }
        dialog.show()
    }
    /** Control Center only: local color/opacity draft, cancel never writes settings. */
    private fun chooseCenterColor(title:String,current:Int?,opacity:Int,allowDefault:Boolean=false,fallback:Int=0xffd3dce5.toInt(),
                                  role:SampleColorRole,chosen:(Int?,Int)->Unit) =
        chooseCenterColorDraft(title,current,opacity,allowDefault,fallback,null,role) { color,alpha,_ -> chosen(color,alpha) }

    private fun chooseCenterColorDraft(title:String,current:Int?,opacity:Int,allowDefault:Boolean,fallback:Int,
                                       rightEdge:Int?,role:SampleColorRole,chosen:(Int?,Int,Int?)->Unit) {
        val draft=HueRgbDraft(current,fallback)
        val base=store.read().appearance
        val profile=if(role==SampleColorRole.ICON) HomeProfile("Shortcut",emptyList(),draftIcon,draftMaterialIcon,draftIconColor,draftIconOpacity)
            else HomeProfile("Shortcut",emptyList())
        val panel=LinearLayout(this).apply {orientation=LinearLayout.VERTICAL;setPadding(dp(6),dp(2),dp(6),dp(2))}
        val preview=ControlCenterSamplePreview(this)
        val rgb=TextView(this).apply {gravity=android.view.Gravity.CENTER}
        val controls=mutableListOf<CompactAppearanceSlider>()
        val sliders=mutableListOf<SeekBar>()
        val names=listOf("Hue","Red","Green","Blue","Opacity")+(if(rightEdge!=null) listOf("Right edge (% of border)") else emptyList())
        val progressValues=intArrayOf(draft.hue,Color.red(draft.rgb),Color.green(draft.rgb),Color.blue(draft.rgb),opacity,rightEdge ?: 0)
        var syncing=false
        fun syncColorSliders() {
            syncing=true
            try {
                progressValues[0]=draft.hue;progressValues[1]=Color.red(draft.rgb)
                progressValues[2]=Color.green(draft.rgb);progressValues[3]=Color.blue(draft.rgb)
                for(i in 0..3) sliders[i].progress=progressValues[i]
            } finally {syncing=false}
        }
        fun valueLabel(index:Int):String=when(index) {
            0->"${draft.hue}°"
            1->Color.red(draft.rgb).toString()
            2->Color.green(draft.rgb).toString()
            3->Color.blue(draft.rgb).toString()
            4->if(draft.selectedColor==null && rightEdge!=null) "Legacy" else "${progressValues[4]}%"
            else->"${progressValues[5]}%"
        }
        fun update() {
            val selected=draft.selectedColor
            rgb.text=if(selected==null && rightEdge!=null) "Default (legacy border & separators)" else if(selected==null) "Default" else String.format("#%06X",draft.rgb and 0xffffff)
            controls.forEach {it.refreshLabel()}
            preview.show(role.sample(base,selected,progressValues[4],if(rightEdge!=null) progressValues[5] else null,profile))
        }
        for(i in names.indices) {
            val max=if(i==0) 359 else if(i<4) 255 else 100
            val increment=if(i==0 || i>=4) 5 else 1
            val control=compactAppearanceSlider(this,names[i],{valueLabel(i)},max,progressValues[i],increment) {p,fromUser ->
                progressValues[i]=p
                if(fromUser && !syncing) {
                    when(i) {
                        0->{draft.setHue(p);syncColorSliders()}
                        in 1..3->{draft.setChannel(i-1,p);syncColorSliders()}
                        4->if(rightEdge!=null && draft.selectedColor==null) {draft.setPreset(fallback);syncColorSliders()}
                    }
                    update()
                }
            }
            controls.add(control);sliders.add(control.seekBar);panel.addView(control.row)
        }
        update()
        val body=LinearLayout(this).apply {
            orientation=LinearLayout.VERTICAL;setPadding(dp(12),dp(4),dp(12),0)
            addView(preview,LinearLayout.LayoutParams(-1,dp(88)))
            addView(rgb,LinearLayout.LayoutParams(-1,-2))
            val limit=(resources.displayMetrics.heightPixels-dp(210)).coerceAtLeast(dp(80))
            addView(ScrollView(this@SmartHomeSettingsActivity).apply {addView(panel)},LinearLayout.LayoutParams(-1,minOf(dp(names.size*38+8),limit)))
        }
        val dialog=AlertDialog.Builder(this).setTitle(title).setView(body)
            .setPositiveButton("OK") { _,_->chosen(draft.selectedColor,progressValues[4],if(rightEdge!=null) progressValues[5] else null) }
            .setNegativeButton("Cancel",null).setNeutralButton("Presets",null).create()
        dialog.setOnShowListener {
            val ok=dialog.getButton(AlertDialog.BUTTON_POSITIVE)
            val cancel=dialog.getButton(AlertDialog.BUTTON_NEGATIVE)
            val presets=dialog.getButton(AlertDialog.BUTTON_NEUTRAL)
            presets.setOnClickListener {
                val colors=listOf<Pair<String,Int?>>("Graphite" to 0xff18212b.toInt(),"Slate" to 0xff242b36.toInt(),"Ice" to 0xffb1e6e4.toInt(),
                    "Silver" to 0xffd3dce5.toInt(),"Amber" to 0xffffd47b.toInt(),"Lilac" to 0xffc8bdec.toInt(),
                    "Blue" to 0xffa9b9f0.toInt(),"Mint" to 0xffa9d7ce.toInt(),"Coral" to 0xffd1aba8.toInt(),"White" to 0xffffffff.toInt())+
                    (if(allowDefault) listOf("Default" to null) else emptyList())
                val adapter=object:ArrayAdapter<String>(this,android.R.layout.simple_list_item_1,colors.map { it.first }) {
                    override fun getView(position:Int,convertView:View?,parent:ViewGroup):View {
                        val row=super.getView(position,convertView,parent) as TextView
                        val chip=colors[position].second?.let { color -> GradientDrawable().apply {setColor(color);cornerRadius=dp(6).toFloat();setBounds(0,0,dp(24),dp(24))} }
                        row.setCompoundDrawablesRelative(chip,null,null,null);row.compoundDrawablePadding=dp(12)
                        return row
                    }
                }
                val picker=AlertDialog.Builder(this).setTitle("Color presets").setAdapter(adapter) { _,i ->
                    draft.setPreset(colors[i].second);syncColorSliders()
                    if(rightEdge!=null && draft.selectedColor==null) {
                        progressValues[4]=27;progressValues[5]=0;sliders[4].progress=27;sliders[5].progress=0
                    }
                    update();presets.requestFocus()
                }.setNegativeButton("Back",null).create()
                picker.setOnShowListener {picker.listView.isFocusable=true;picker.listView.setSelection(colors.indexOfFirst {it.second==draft.selectedColor}.coerceAtLeast(0));picker.listView.requestFocus()}
                picker.show()
            }
            for(b in listOf(ok,cancel,presets)) if(b.id==View.NO_ID) b.id=View.generateViewId()
            for(i in sliders.indices) {
                val up=if(i==0) sliders[0] else sliders[i-1]
                val down:View=if(i==sliders.lastIndex) ok else sliders[i+1]
                sliders[i].nextFocusUpId=up.id;sliders[i].nextFocusDownId=down.id
                // Android TV's AlertDialog may otherwise pick its leftmost neutral button.
                // Explicit vertical movement keeps the slider-to-OK path deterministic.
                sliders[i].setOnKeyListener { _,key,event ->
                    if(horizontalSliderBoundary(sliders[i],key)) true
                    else if(key!=KeyEvent.KEYCODE_DPAD_UP && key!=KeyEvent.KEYCODE_DPAD_DOWN) false
                    else { if(event.action==KeyEvent.ACTION_DOWN) (if(key==KeyEvent.KEYCODE_DPAD_UP) up else down).requestFocus();true }
                }
            }
            ok.nextFocusUpId=sliders.last().id;cancel.nextFocusUpId=sliders.last().id;presets.nextFocusUpId=sliders.last().id
            ok.nextFocusLeftId=cancel.id;cancel.nextFocusRightId=ok.id;cancel.nextFocusLeftId=presets.id;presets.nextFocusRightId=cancel.id
            sliders.first().requestFocus()
        }
        dialog.show()
    }
    private fun chooseAppearanceGroup(group:CenterAppearanceGroup,appearance:ControlCenterAppearance) {
        val draft=CenterAppearanceDraft(group,appearance)
        val preview=ControlCenterSamplePreview(this)
        val panel=LinearLayout(this).apply {orientation=LinearLayout.VERTICAL;setPadding(dp(6),dp(2),dp(6),dp(2))}
        val sliders=mutableListOf<SeekBar>()
        fun updatePreview(index:Int=0) {
            preview.show(AppearanceSample(draft.applyTo(appearance),
                brightness=if(group==CenterAppearanceGroup.BRIGHTNESS) draft[index] else 100))
        }
        for((index,item) in group.sliders.withIndex()) {
            val control=compactAppearanceSlider(this,item.label,{item.display(draft[index])},item.steps,draft.progress(index),1) {p,fromUser ->
                if(fromUser) {draft.setProgress(index,p);updatePreview(index)}
            }
            if(group==CenterAppearanceGroup.BRIGHTNESS) control.seekBar.setOnFocusChangeListener { _,focused->if(focused) updatePreview(index) }
            sliders.add(control.seekBar);panel.addView(control.row)
        }
        updatePreview()
        val body=LinearLayout(this).apply {
            orientation=LinearLayout.VERTICAL;setPadding(dp(12),dp(4),dp(12),0)
            addView(preview,LinearLayout.LayoutParams(-1,dp(88)))
            addView(panel,LinearLayout.LayoutParams(-1,-2))
        }
        val dialog=AlertDialog.Builder(this).setTitle(group.title).setView(body)
            .setPositiveButton("OK") { _,_->save { it.copy(appearance=draft.applyTo(it.appearance)) };centerAppearance(group.title) }
            .setNegativeButton("Cancel",null).create()
        dialog.setOnShowListener {
            val ok=dialog.getButton(AlertDialog.BUTTON_POSITIVE);val cancel=dialog.getButton(AlertDialog.BUTTON_NEGATIVE)
            for(b in listOf(ok,cancel)) if(b.id==View.NO_ID) b.id=View.generateViewId()
            for(i in sliders.indices) {
                val up=if(i==0) sliders[0] else sliders[i-1]
                val down:View=if(i==sliders.lastIndex) ok else sliders[i+1]
                sliders[i].nextFocusUpId=up.id;sliders[i].nextFocusDownId=down.id
                sliders[i].setOnKeyListener { _,key,event ->
                    if(horizontalSliderBoundary(sliders[i],key)) true
                    else if(key!=KeyEvent.KEYCODE_DPAD_UP && key!=KeyEvent.KEYCODE_DPAD_DOWN) false
                    else {if(event.action==KeyEvent.ACTION_DOWN) (if(key==KeyEvent.KEYCODE_DPAD_UP) up else down).requestFocus();true}
                }
            }
            ok.nextFocusUpId=sliders.last().id;cancel.nextFocusUpId=sliders.last().id
            ok.nextFocusLeftId=cancel.id;cancel.nextFocusRightId=ok.id
            sliders.first().requestFocus()
        }
        dialog.show()
    }
    private fun centerAppearance(focus:String?=null) {
        configuringCenter=true;configuringColors=false;screen("Control Center appearance")
        val a=store.read().appearance
        for(group in CenterAppearanceGroup.entries) {
            button(group.title) { chooseAppearanceGroup(group,a) }.apply {
                if(focus==group.title || (focus==null && group==CenterAppearanceGroup.PANEL_SIZE)) requestFocus()
            }
        }
        button("Colors") { centerColors() }.apply {if(focus=="Colors") requestFocus()}
        if(android.os.Build.VERSION.SDK_INT<23 || checkSelfPermission("android.permission.READ_LOGS")!=android.content.pm.PackageManager.PERMISSION_GRANTED)
            label("Automatic playback brightness needs one-time ADB permission. Unknown playback mode keeps 100%.")
        button("Reset appearance") { save { it.copy(appearance=ControlCenterAppearance()) };centerAppearance("Reset appearance") }.apply {
            if(focus=="Reset appearance") requestFocus()
        }
        button("Back") { showMain() }
    }
    private fun centerColors(focus:String?=null) {
        configuringCenter=true;configuringColors=true;screen("Colors")
        val a=store.read().appearance
        fun colorEntry(title:String,action:()->Unit)=button(title,action).apply {
            if(focus==title || (focus==null && title=="Panel color")) requestFocus()
        }
        colorEntry("Panel color") { chooseCenterColor("Panel color",a.panel,a.opacity,role=SampleColorRole.PANEL) { v,opacity -> save { it.copy(appearance=it.appearance.copy(panel=v ?: a.panel,opacity=opacity)) };centerColors("Panel color") } }
        colorEntry("Panel border & separators") {
            chooseCenterColorDraft("Panel border & separators",a.panelBorderColor,a.panelBorderOpacity,true,
                0xff6a7b8d.toInt(),a.rightEdgeOpacity,SampleColorRole.BORDER) { color,opacity,right ->
                save { c -> c.copy(appearance=c.appearance.copy(panelBorderColor=color,panelBorderOpacity=opacity,rightEdgeOpacity=right ?: a.rightEdgeOpacity)) }
                centerColors("Panel border & separators")
            }
        }
        colorEntry("Tile / row color") { chooseCenterColor("Tile / row color",a.surface,a.surfaceOpacity,role=SampleColorRole.SURFACE) { v,opacity -> save { it.copy(appearance=it.appearance.copy(surface=v ?: a.surface,surfaceOpacity=opacity)) };centerColors("Tile / row color") } }
        colorEntry("Focus color") { chooseCenterColor("Focus color",a.accent,a.focusOpacity,role=SampleColorRole.FOCUS) { v,opacity -> save { it.copy(appearance=it.appearance.copy(accent=v ?: a.accent,focusOpacity=opacity)) };centerColors("Focus color") } }
        colorEntry("Frame focus color") { chooseCenterColor("Frame focus color",a.frameFocusColor,a.frameFocusOpacity,role=SampleColorRole.FRAME) { v,opacity -> save { c -> val old=c.appearance;val color=v ?: old.frameFocusColor;c.copy(appearance=old.copy(frameFocusColor=color,frameFocusOpacity=opacity,moveFocusColor=if(color!=a.frameFocusColor) color else old.moveFocusColor)) };centerColors("Frame focus color") } }
        colorEntry("Moving item color") { chooseCenterColor("Moving item color",a.movingItemColor,a.movingItemOpacity,role=SampleColorRole.MOVING) { v,opacity -> save { it.copy(appearance=it.appearance.copy(movingItemColor=v ?: a.movingItemColor,movingItemOpacity=opacity)) };centerColors("Moving item color") } }
        colorEntry("Text color") { chooseCenterColor("Text color",a.textColor,a.textOpacity,true,com.luncher.domain.appearance.adaptiveForeground(a.surface),SampleColorRole.TEXT) { v,opacity -> save { it.copy(appearance=it.appearance.copy(textColor=v,textOpacity=opacity)) };centerColors("Text color") } }
        button("Back") { centerAppearance("Colors") }
    }
    private fun quickActions() {
        configuringCenter=true;configuringColors=false;screen("Control Center quick actions")
        val actions=store.read().quickActions
        val manufacturer=android.os.Build.MANUFACTURER
        fun available():List<QuickAction> {
            val latest=store.read().quickActions
            return QuickAction.entries.filter { it !in latest && it.availableOn(manufacturer) }
        }
        fun edit(transform:(List<QuickAction>)->List<QuickAction>) {
            save { c -> c.copy(quickActions=transform(c.quickActions)) }
            quickActions()
        }
        for(a in actions) button(a.title) {
            val latest=store.read().quickActions
            val i=latest.indexOf(a)
            if(i<0) { quickActions();return@button }
            val options=mutableListOf<String>()
            if(i>0) options.add("Move up")
            if(i<latest.lastIndex) options.add("Move down")
            if(available().isNotEmpty()) options.add("Replace")
            options.add("Hide")
            choices(a.title,options) { n -> when(options[n]) {
                "Move up"->edit { QuickActionEdit.move(it,a,-1) }
                "Move down"->edit { QuickActionEdit.move(it,a,1) }
                "Hide"->edit { QuickActionEdit.hide(it,a) }
                "Replace"->{ val candidates=available();choices("Replace with",candidates.map { it.title }) { j ->
                    val replacement=candidates[j];edit { QuickActionEdit.replace(it,a,replacement,manufacturer) }
                } }
                else->Unit
            } }
        }
        if(available().isNotEmpty()) button("Add quick action") {
            val candidates=available()
            choices("Add quick action",candidates.map { it.title }) { i ->
                val addition=candidates[i];edit { QuickActionEdit.add(it,addition,manufacturer) }
            }
        }
        button("Reset quick actions") { save { c -> c.copy(quickActions=QuickAction.defaults,menuOrders=c.menuOrders-MenuOrder.ROOT_REQUIRED_SETUP) };quickActions() }
        button("Reset submenu ordering") { save { c -> c.copy(menuOrders=emptyMap()) };quickActions() }
        button("Back") { showMain() }
    }
    private fun choices(title:String,labels:List<String>,choose:(Int)->Unit) {
        if(labels.isEmpty()) { toast("No supported options reported.");return }
        AlertDialog.Builder(this).setTitle(title).setItems(labels.toTypedArray()) { _,i->choose(i) }.setNegativeButton("Cancel",null).show()
    }
    /** Do not let an extra horizontal key at either end leave a Control Center slider. */
    private fun horizontalSliderBoundary(bar:SeekBar,key:Int):Boolean {
        val rtl=bar.layoutDirection==View.LAYOUT_DIRECTION_RTL
        return when(key) {
            KeyEvent.KEYCODE_DPAD_LEFT -> if(rtl) bar.progress>=bar.max else bar.progress<=0
            KeyEvent.KEYCODE_DPAD_RIGHT -> if(rtl) bar.progress<=0 else bar.progress>=bar.max
            else -> false
        }
    }
    private fun number(title:String,min:Int,max:Int,current:Int,step:Int=1,stayOnHorizontalBounds:Boolean=false,result:(Int)->Unit) {
        val panel=LinearLayout(this).apply { orientation=LinearLayout.VERTICAL;setPadding(dp(16),dp(8),dp(16),dp(8)) }
        val label=TextView(this).apply { text=current.toString() }
        val slider=SeekBar(this).apply {
            this.max=(max-min)/step;progress=((current-min)/step).coerceIn(0,this.max);keyProgressIncrement=if(this.max>100) 10 else 1;isFocusable=true
            if(stayOnHorizontalBounds) setOnKeyListener { _,key,_->horizontalSliderBoundary(this,key) }
            setOnSeekBarChangeListener(object:SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(bar:SeekBar,p:Int,fromUser:Boolean) { label.text=(p*step+min).toString() }
                override fun onStartTrackingTouch(bar:SeekBar)=Unit
                override fun onStopTrackingTouch(bar:SeekBar)=Unit
            })
        }
        panel.addView(label);panel.addView(slider)
        AlertDialog.Builder(this).setTitle(title).setView(panel).setPositiveButton("OK") { _,_->result(slider.progress*step+min) }.setNegativeButton("Cancel",null).show()
    }
    private fun add(a:HomeAction) {
        draftName=defaultNameOnFirstAction(draftName,draftIndex==null,!draftFirstActionSelected,a)
        draftFirstActionSelected=true
        draftActions.add(a);profileScreen()
    }
    private fun pickHueAction() {
        val c=store.read();if(c.hueEndpoint()==null) { toast("Pair Hue first.");return }
        task({ HueClient().inventory(c) },{ inv ->
            choices("Hue room, zone or light",inv.targets.map { "${it.name} · ${it.kind}" }) { i ->
                val t=inv.targets[i]
                val kinds=mutableListOf(ActionKind.HUE_ON,ActionKind.HUE_OFF,ActionKind.HUE_TOGGLE)
                if(t.brightness!=null) kinds.add(ActionKind.HUE_BRIGHTNESS)
                if(t.scenes.isNotEmpty()) kinds.add(ActionKind.HUE_SCENE)
                choices(t.name,kinds.map { it.title }) { n ->
                    val k=kinds[n]
                    fun fade(v:Int=0) { number("Fade (0.1 seconds)",0,100,0) { f -> add(HomeAction(k,t.id,v,f,name=t.name)) } }
                    when(k) {
                        ActionKind.HUE_SCENE -> choices("Scene",t.scenes.map { it.name }) { scene ->
                            val item=t.scenes[scene];add(HomeAction(k,t.id,detail=item.id,name=item.name))
                        }
                        ActionKind.HUE_BRIGHTNESS -> number("Brightness",1,254,t.brightness ?: 127,result=::fade)
                        else -> fade()
                    }
                }
            }
        })
    }
    private fun pickTvAction() {
        val c=store.read();if(c.tvEndpoint()==null) {toast("Connect the TV first.");return}
        task({ PhilipsClient().snapshot(c) },{ t ->
            val kinds=mutableListOf<ActionKind>()
            if(t.screen!=null) kinds.addAll(listOf(ActionKind.TV_SCREEN_ON,ActionKind.TV_SCREEN_OFF))
            if(t.min!=null && t.max!=null && t.volume!=null && t.max>=t.min) kinds.add(ActionKind.TV_VOLUME)
            if(t.muted!=null) kinds.addAll(listOf(ActionKind.TV_MUTE,ActionKind.TV_UNMUTE))
            if(t.ambilightPower=="On" || t.ambilightPower=="Off") kinds.addAll(listOf(ActionKind.TV_AMBILIGHT_ON,ActionKind.TV_AMBILIGHT_OFF))
            if(t.styles.isNotEmpty() && t.menu.none { it.type==TvMenuType.CHOICE }) kinds.add(ActionKind.TV_AMBILIGHT_STYLE)
            if(t.menu.isNotEmpty()) kinds.add(ActionKind.TV_AMBILIGHT_MENU)
            if(t.huePower!=null) kinds.addAll(listOf(ActionKind.TV_AMBILIGHT_HUE_ON,ActionKind.TV_AMBILIGHT_HUE_OFF))
            choices("TV action",kinds.map { it.title }) { i->
                val k=kinds[i]
                when(k) {
                    ActionKind.TV_VOLUME -> number("Volume",t.min!!,t.max!!,t.volume!!) { add(HomeAction(k,value=it)) }
                    ActionKind.TV_AMBILIGHT_STYLE -> choices("Ambilight style",t.styles) { add(HomeAction(k,detail=t.styles[it],name=t.styles[it])) }
                    ActionKind.TV_AMBILIGHT_MENU -> choices("Ambilight setting",t.menu.map { it.title }) { mi ->
                        val control=t.menu[mi]
                        when(control.type) {
                            TvMenuType.SLIDER -> number(control.title,control.min,control.max,control.value,control.step) {
                                add(HomeAction(k,control.context,value=it,name=control.title))
                            }
                            TvMenuType.CHOICE -> choices(control.title,control.choices.map { it.title }) { choice ->
                                val item=control.choices[choice];add(HomeAction(k,control.context,detail=item.stableId,name=control.title+" · "+item.title))
                            }
                        }
                    }
                    else -> add(HomeAction(k))
                }
            }
        })
    }
    private fun pickSoundbarAction() {
        val c=store.read();if(c.soundbarEndpoint()==null) {toast("Connect the soundbar first.");return}
        task({ SoundbarClient().snapshot(c) },{ t ->
            val kinds=mutableListOf<ActionKind>()
            if(t.power!=null) kinds.addAll(listOf(ActionKind.SOUNDBAR_POWER_ON,ActionKind.SOUNDBAR_POWER_OFF))
            if(t.volume!=null) kinds.add(ActionKind.SOUNDBAR_VOLUME)
            if(t.muted!=null) kinds.addAll(listOf(ActionKind.SOUNDBAR_MUTE,ActionKind.SOUNDBAR_UNMUTE))
            if(t.input!=null) kinds.add(ActionKind.SOUNDBAR_INPUT)
            if(t.mode!=null) kinds.add(ActionKind.SOUNDBAR_MODE)
            if(t.mode?.let { it in SoundbarClient.modes }==true) kinds.add(ActionKind.SOUNDBAR_NEXT_MODE)
            choices("Soundbar local action",kinds.map { it.title }) { i ->
                val k=kinds[i]
                when(k) {
                    ActionKind.SOUNDBAR_VOLUME -> number("Volume",0,100,t.volume!!) { add(HomeAction(k,value=it)) }
                    ActionKind.SOUNDBAR_INPUT -> choices("Documented local inputs",SoundbarClient.inputs) { add(HomeAction(k,detail=SoundbarClient.inputs[it],name=SoundbarClient.inputs[it])) }
                    ActionKind.SOUNDBAR_MODE -> choices("Documented local modes",SoundbarClient.modes) { add(HomeAction(k,detail=SoundbarClient.modes[it],name=SoundbarClient.modes[it])) }
                    else -> add(HomeAction(k))
                }
            }
        })
    }
    @Suppress("DEPRECATION", "OVERRIDE_DEPRECATION")
    override fun onBackPressed() { if(configuringColors) centerAppearance("Colors") else if(editing || configuringCenter) showMain() else super.onBackPressed() }
}
