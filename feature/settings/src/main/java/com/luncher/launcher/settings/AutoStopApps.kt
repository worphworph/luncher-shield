package com.luncher.launcher.settings

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import com.luncher.launcher.ui.color
import android.content.pm.ApplicationInfo
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.widget.Toast
import android.view.Gravity
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.Drawable
import com.luncher.domain.appearance.adaptiveForeground
import android.widget.TextView
import com.luncher.launcher.ui.AdaptiveTheme
import com.luncher.launcher.ui.ListEntry
import com.luncher.launcher.ui.PopupAppearance
import com.luncher.launcher.ui.stateColors
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.ArrayAdapter
import android.view.View
import android.view.KeyEvent
import android.content.DialogInterface
import android.view.ViewGroup
import android.widget.CheckedTextView
import android.widget.CheckBox
import android.widget.Checkable
import android.widget.AbsListView
import com.luncher.launcher.ui.LuncherAlertDialogBuilder
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference

/** No worker service, alarm or polling. All automation runs off actual Home lifecycle events. */
object AutoStopApps {
    private const val PREF="auto_stop_apps"
    private const val SELECTED="selected"
    private const val BOOT="on_boot"
    private const val EXIT="on_return"
    private const val LAST_BOOT="last_boot"
    private val generation=AtomicLong()
    private val launched=AtomicReference<String?>(null)
    @Volatile private var homeActive=false
    private fun prefs(context:Context)=context.applicationContext.getSharedPreferences(PREF,Context.MODE_PRIVATE)
    internal fun selected(context:Context):Set<String> = prefs(context).getStringSet(SELECTED,emptySet()).orEmpty().toSet()
    internal fun onBoot(context:Context)=prefs(context).getBoolean(BOOT,false)
    internal fun onReturn(context:Context)=prefs(context).getBoolean(EXIT,false)
    internal fun configure(context:Context,names:Set<String>,boot:Boolean,exit:Boolean) {
        val editor=prefs(context).edit().putStringSet(SELECTED,names.filter { eligible(context,it) }.toSet())
            .putBoolean(BOOT,boot).putBoolean(EXIT,exit)
        if(boot && !onBoot(context)) bootCount(context)?.let { editor.putInt(LAST_BOOT,it) }
        editor.apply()
    }
    private fun bootCount(context:Context):Int?=runCatching {
        Settings.Global.getInt(context.contentResolver,Settings.Global.BOOT_COUNT)
    }.getOrNull()

    internal fun blockedReason(context:Context,name:String):AutoStopPolicy.BlockReason? {
        return try {
            val pm=context.packageManager
            val info=pm.getApplicationInfo(name,0)
            val home=pm.resolveActivity(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME),0)
                ?.activityInfo?.packageName
            AutoStopPolicy.blockedReason(name,context.packageName,home,info.enabled,info.uid,
                (info.flags and ApplicationInfo.FLAG_PERSISTENT)!=0)
        } catch (_:Exception) { AutoStopPolicy.BlockReason.UNAVAILABLE }
    }
    internal fun eligible(context:Context,name:String)=blockedReason(context,name)==null

    internal fun isSelectedAndEligible(context:Context,name:String)=name in selected(context) && eligible(context,name)

    fun onAppLaunched(context:Context,name:String) {
        homeActive=false
        generation.incrementAndGet()
        launched.set(name.takeIf { onReturn(context) && isSelectedAndEligible(context,it) })
    }
    fun onHomePaused() {
        homeActive=false
        generation.incrementAndGet()
    }
    fun onHomeResumed(context:Context) {
        val app=context.applicationContext
        homeActive=true
        val token=generation.incrementAndGet()
        val returned=launched.getAndSet(null).takeIf { onReturn(app) }
        if(!LocalShizukuLifecycle.autoStopAuthorized(app)) return
        val boot=bootCount(app)
        val bootDue=onBoot(app) && boot!=null && prefs(app).getInt(LAST_BOOT,-1)!=boot
        val names=AutoStopPolicy.targets(selected(app),bootDue,returned).filter { eligible(app,it) }.toSet()
        if(names.isEmpty()) return
        Thread {
            val active={ homeActive && generation.get()==token }
            val done=LocalShizukuLifecycle.autoStop(app,names,false,active)
            if(done && active() && bootDue) prefs(app).edit().putInt(LAST_BOOT,boot).apply()
            if(!done && active() && returned!=null) Handler(Looper.getMainLooper()).post {
                if(active()) Toast.makeText(app,"Auto-stop unavailable; check ADB authorization.",Toast.LENGTH_SHORT).show()
            }
        }.apply { isDaemon=true; start() }
    }
}

/** A TV-remote-friendly menu with independent boot and exit checkboxes. */
internal object AutoStopAppsEditor {
    fun show(activity:Activity,focusRow:Int=0) {
        val entries=listOf(
            "Choose apps to stop ("+AutoStopApps.selected(activity).size+")",
            "Stop selected apps after restart",
            "Stop selected app when returning Home",
            "Local ADB: "+if(LocalShizukuLifecycle.autoStopAuthorized(activity)) "Authorized" else "Authorize"
        )
        val list=ListView(activity).apply { isFocusable=true }
        val adapter=object:ArrayAdapter<String>(activity,android.R.layout.simple_list_item_1,entries) {
            override fun getViewTypeCount()=2
            override fun getItemViewType(position:Int)=if(position==1 || position==2) 1 else 0
            override fun getView(position:Int,convertView:View?,parent:ViewGroup):View {
                val checkbox=getItemViewType(position)==1
                val row=convertView ?: activity.layoutInflater.inflate(
                    if(checkbox) android.R.layout.simple_list_item_multiple_choice else android.R.layout.simple_list_item_1,
                    parent,false)
                (row as android.widget.TextView).text=entries[position]
                if(row is CheckedTextView) row.isChecked=if(position==1) AutoStopApps.onBoot(activity) else AutoStopApps.onReturn(activity)
                return row
            }
        }
        list.adapter=adapter
        val dialog=LuncherAlertDialogBuilder(activity).setTitle("Auto-stop apps").setView(list)
            .setNegativeButton("Close",null).show()
        list.setOnItemClickListener { _,_,position,_ ->
            when(position) {
                0 -> { dialog.dismiss(); choose(activity) }
                1 -> {
                    AutoStopApps.configure(activity,AutoStopApps.selected(activity),!AutoStopApps.onBoot(activity),AutoStopApps.onReturn(activity))
                    adapter.notifyDataSetChanged()
                    list.setSelection(position)
                }
                2 -> {
                    AutoStopApps.configure(activity,AutoStopApps.selected(activity),AutoStopApps.onBoot(activity),!AutoStopApps.onReturn(activity))
                    adapter.notifyDataSetChanged()
                    list.setSelection(position)
                }
                3 -> { dialog.dismiss(); authorize(activity) }
            }
        }
        list.requestFocus()
        list.setSelection(focusRow.coerceIn(0,entries.lastIndex))
    }

    private data class Choice(val name:String,val label:String,val system:Boolean,val reason:AutoStopPolicy.BlockReason?) {
        val allowed get()=reason==null
    }
    /** A fixed trailing checkbox column avoids first-layout/recycled checkmark placement shifts. */
    internal class ChoiceRow(context:Context) : LinearLayout(context), Checkable {
        val title=TextView(context)
        val ram=TextView(context)
        val box=CheckBox(context)
        var packageName:String=""
        init {
            val density=resources.displayMetrics.density
            fun dp(value:Int)=(value*density).toInt()
            orientation=HORIZONTAL
            // On the first adapter pass ListView can supply AT_MOST width. Keep the
            // final column at the trailing edge even if the row is later laid out wider.
            gravity=Gravity.END or Gravity.CENTER_VERTICAL
            layoutParams=AbsListView.LayoutParams(-1,-2)
            setPaddingRelative(dp(ROW_SIDE_DP),dp(2),dp(ROW_SIDE_DP),dp(2))
            title.gravity=Gravity.CENTER_VERTICAL
            title.textSize=18f
            title.isDuplicateParentStateEnabled=true
            addView(title,LayoutParams(0,-2,1f))
            ram.gravity=Gravity.END or Gravity.CENTER_VERTICAL
            ram.textSize=14f
            ram.isDuplicateParentStateEnabled=true
            addView(ram,LayoutParams(dp(90),-2).apply { marginStart=dp(8) })
            box.isFocusable=false
            box.isClickable=false
            box.isLongClickable=false
            box.isDuplicateParentStateEnabled=true
            addView(box,LayoutParams(dp(CHECKBOX_WIDTH_DP),-2).apply { marginStart=dp(CHECKBOX_GAP_DP) })
        }
        override fun onMeasure(widthMeasureSpec:Int,heightMeasureSpec:Int) {
            val mode=MeasureSpec.getMode(widthMeasureSpec)
            val available=MeasureSpec.getSize(widthMeasureSpec)
            // Claim the whole available row width before distributing label weight. The
            // unbounded intrinsic sizing pass (if any) remains valid, and actual layout
            // uses END gravity so the trailing checkbox never follows a short label.
            val fullWidth=if(mode==MeasureSpec.AT_MOST && available>0)
                MeasureSpec.makeMeasureSpec(available,MeasureSpec.EXACTLY) else widthMeasureSpec
            super.onMeasure(fullWidth,heightMeasureSpec)
        }
        override fun isChecked()=box.isChecked
        override fun setChecked(checked:Boolean) { box.isChecked=checked }
        override fun toggle() { box.toggle() }
    }
    private const val ROW_SIDE_DP=10
    private const val CHECKBOX_WIDTH_DP=40
    private const val CHECKBOX_GAP_DP=12

    /** The custom ListView retains Android's native selector, not roles.inverseSurface.
     * Inspect a fresh copy of that exact drawable over the actual menu color, once, so the
     * text/checkbox use contrast with the painted focused row without changing its background. */
    internal fun focusedChoiceText(selector:Drawable?,context:Context,surface:Int):Int {
        val copy=runCatching { selector?.constantState?.newDrawable(context.resources,context.theme)?.mutate() }.getOrNull()
            ?: return adaptiveForeground(surface)
        val bitmap=Bitmap.createBitmap(32,32,Bitmap.Config.ARGB_8888)
        return try {
            bitmap.eraseColor(surface)
            copy.setBounds(0,0,32,32)
            copy.state=intArrayOf(android.R.attr.state_enabled,android.R.attr.state_window_focused,
                android.R.attr.state_focused,android.R.attr.state_selected)
            copy.setHotspot(16f,16f)
            copy.jumpToCurrentState()
            copy.draw(Canvas(bitmap))
            adaptiveForeground(bitmap.getPixel(16,16))
        } catch(_:RuntimeException) {
            adaptiveForeground(surface)
        } finally { bitmap.recycle() }
    }

    /** Preserve the original native orange checked mark, independently of row text contrast. */
    internal fun choiceCheckboxColors(context:Context,rest:Int,focused:Int):ColorStateList =
        ColorStateList(arrayOf(
            intArrayOf(android.R.attr.state_checked),
            intArrayOf(android.R.attr.state_focused,android.R.attr.state_window_focused),
            intArrayOf(android.R.attr.state_selected),
            intArrayOf()
        ),intArrayOf(context.color(com.luncher.launcher.ui.R.color.accent),focused,focused,rest))

    private fun choose(activity:Activity) {
        val pm=activity.packageManager
        val visible=pm.getInstalledApplications(0)
        val named=activity.graph.installedApps.tvApps().map { it.launchable.packageName } +
            listOf("com.android.vending","com.google.android.apps.mediashell","com.google.android.tvrecommendations")
        val infos=(visible+named.mapNotNull { name -> runCatching { pm.getApplicationInfo(name,0) }.getOrNull() })
            .distinctBy { it.packageName }
        val apps=infos.map { info ->
            val name=info.packageName
            val system=(info.flags and (ApplicationInfo.FLAG_SYSTEM or ApplicationInfo.FLAG_UPDATED_SYSTEM_APP))!=0
            Choice(name,runCatching { pm.getApplicationLabel(info).toString() }.getOrDefault(name),system,AutoStopApps.blockedReason(activity,name))
        }.sortedWith(compareByDescending<Choice> { it.allowed }.thenBy { it.label.lowercase() }.thenBy { it.name })
        val selected=AutoStopApps.selected(activity).toMutableSet()
        val panel=LinearLayout(activity).apply { orientation=LinearLayout.VERTICAL }
        val tabs=LinearLayout(activity).apply { orientation=LinearLayout.HORIZONTAL }
        val appearance=PopupAppearance.read(activity)
        val roles=appearance.roles(AdaptiveTheme.roles(activity.graph.appearanceSettings.read().theme))
        val density=activity.resources.displayMetrics.density
        fun dp(value:Int)=(value*density).toInt()
        fun tab(label:String)=ListEntry(activity).apply {
            id=View.generateViewId()
            isFocusable=true
            isFocusableInTouchMode=true
            orientation=LinearLayout.VERTICAL
            gravity=Gravity.CENTER
            minimumHeight=dp(36)
            setPadding(dp(10),dp(5),dp(10),dp(5))
            addView(TextView(activity).apply {
                text=label
                textSize=14f
                gravity=Gravity.CENTER
                isDuplicateParentStateEnabled=true
                setTextColor(stateColors(roles.onSurface,roles.inverseOnSurface))
            })
            style(roles)
            contentDescription=label
        }
        val user=tab("User apps")
        val system=tab("System apps")
        user.nextFocusRightId=system.id
        system.nextFocusLeftId=user.id
        tabs.addView(user,LinearLayout.LayoutParams(0,-2,1f))
        tabs.addView(system,LinearLayout.LayoutParams(0,-2,1f).apply { marginStart=dp(4) })
        panel.addView(tabs)
        val list=ListView(activity).apply {
            id=View.generateViewId()
            choiceMode=ListView.CHOICE_MODE_MULTIPLE
            isFocusable=true
        }
        val focusedText=focusedChoiceText(list.selector,activity,appearance.color)
        val choiceColors=stateColors(roles.onSurface,focusedText)
        val checkboxColors=choiceCheckboxColors(activity,roles.onSurface,focusedText)
        user.nextFocusDownId=list.id
        system.nextFocusDownId=list.id
        panel.addView(TextView(activity).apply {
            text="RAM (PSS) · — not reported"
            textSize=12f
            gravity=Gravity.END
            setPaddingRelative(0,0,dp(ROW_SIDE_DP+CHECKBOX_WIDTH_DP+CHECKBOX_GAP_DP),0)
        })
        panel.addView(list,LinearLayout.LayoutParams(-1,(320*density).toInt()))
        val device=activity as? DeviceStatusActivity
        var memory:Map<String,Long>?=device?.autoStopRamSnapshot()
        fun ramLabel(name:String):String=memory?.get(name)?.let { String.format(java.util.Locale.ROOT,"%.0f MiB",it/1048576.0) } ?: "—"
        var currentSystem:Boolean?=null
        var returnRow=-1
        fun display(systemApps:Boolean) {
            if(currentSystem==systemApps) return
            currentSystem=systemApps
            returnRow=-1
            user.isActivated=!systemApps
            system.isActivated=systemApps
            list.nextFocusUpId=if(systemApps) system.id else user.id
            val rows=apps.filter { it.system==systemApps }.sortedWith(
                compareByDescending<Choice> { it.allowed && it.name in selected }
                    .thenByDescending { it.allowed }
                    .thenBy { it.label.lowercase() }.thenBy { it.name }
            )
            val labels=rows.map { it.label+" ("+it.name+")"+(it.reason?.let { reason -> " · "+reason.label } ?: "") }
            list.clearChoices()
            list.adapter=object:ArrayAdapter<String>(activity,android.R.layout.simple_list_item_multiple_choice,labels) {
                override fun areAllItemsEnabled()=false
                override fun isEnabled(position:Int)=rows[position].allowed
                override fun getView(position:Int,convertView:View?,parent:ViewGroup):View {
                    val row=convertView as? ChoiceRow ?: ChoiceRow(activity)
                    val choice=rows[position]
                    row.packageName=choice.name
                    row.title.text=labels[position]
                    row.ram.text=ramLabel(choice.name)
                    PopupAppearance.applyFonts(row,appearance, nativeMenuRow=true)
                    PopupAppearance.applyRowSpacing(row,appearance,nativeListRow=true)
                    row.title.setTextColor(choiceColors)
                    row.ram.setTextColor(choiceColors)
                    row.box.buttonTintList=checkboxColors
                    row.isEnabled=choice.allowed
                    row.box.isEnabled=choice.allowed
                    row.alpha=if(choice.allowed) 1f else .5f
                    row.setChecked(choice.allowed && choice.name in selected)
                    return row
                }
            }
            rows.forEachIndexed { index,choice -> list.setItemChecked(index,choice.allowed && choice.name in selected) }
            list.setOnItemClickListener { _,_,position,_ ->
                val choice=rows[position]
                if(choice.allowed) {
                    if(list.isItemChecked(position)) selected.add(choice.name) else selected.remove(choice.name)
                }
            }
            list.setSelection(0)
        }
        user.setOnFocusChangeListener { _,focused -> if(focused) display(false) }
        system.setOnFocusChangeListener { _,focused -> if(focused) display(true) }
        user.setOnClickListener { display(false) }
        system.setOnClickListener { display(true) }
        display(false)
        val dialog=LuncherAlertDialogBuilder(activity).setTitle("Choose apps to stop")
            .setView(panel)
            .setPositiveButton("Save") { _,_ ->
                AutoStopApps.configure(activity,selected,AutoStopApps.onBoot(activity),AutoStopApps.onReturn(activity))
                show(activity)
            }
            .setNegativeButton(android.R.string.cancel) { _,_ -> show(activity) }.show()
        val refreshHandler=Handler(Looper.getMainLooper())
        var refreshWork:java.util.concurrent.Future<*>?=null
        val refreshRam=object:Runnable {
            override fun run() {
                if(!dialog.isShowing || list.windowVisibility!=View.VISIBLE || activity.isFinishing || activity.isDestroyed || device==null) return
                refreshWork=device.readAutoStopRam { current ->
                    if(dialog.isShowing && list.windowVisibility==View.VISIBLE) {
                        memory=current
                        for(index in 0 until list.childCount) (list.getChildAt(index) as? ChoiceRow)?.let { it.ram.text=ramLabel(it.packageName) }
                        refreshHandler.postDelayed(this,10_000)
                    }
                }
            }
        }
        dialog.setOnDismissListener {
            refreshHandler.removeCallbacks(refreshRam)
            refreshWork?.cancel(true)
        }
        refreshHandler.post(refreshRam)
        val save=dialog.getButton(DialogInterface.BUTTON_POSITIVE)
        list.setOnKeyListener { _,key,event ->
            if(event.action==KeyEvent.ACTION_DOWN && key==KeyEvent.KEYCODE_DPAD_RIGHT) {
                returnRow=list.selectedItemPosition
                save.requestFocus()
                true
            } else if(event.action==KeyEvent.ACTION_DOWN && key==KeyEvent.KEYCODE_DPAD_UP && list.selectedItemPosition<=0) {
                (if(currentSystem==true) system else user).requestFocus()
                true
            } else if(event.action==KeyEvent.ACTION_DOWN && key==KeyEvent.KEYCODE_DPAD_LEFT) {
                list.setSelection(0)
                true
            } else false
        }
        save.setOnKeyListener { _,key,event ->
            if(key==KeyEvent.KEYCODE_DPAD_LEFT && event.action==KeyEvent.ACTION_DOWN) {
                list.requestFocus()
                if(returnRow>=0) list.setSelection(returnRow)
                true
            } else false
        }
    }

    private fun authorize(activity:Activity) {
        LuncherAlertDialogBuilder(activity).setTitle("Authorize local ADB?")
            .setMessage("Luncher will only stop your selected apps after restart or when you return Home. This can interrupt downloads, playback and background work in those apps. No data is deleted. Android may ask you to authorize the local ADB key.")
            .setNegativeButton(android.R.string.cancel) { _,_ -> show(activity) }
            .setPositiveButton("Authorize") { _,_ ->
                Thread {
                    val ok=LocalShizukuLifecycle.autoStop(activity.applicationContext,emptySet(),true) { false }
                    activity.runOnUiThread {
                        if(!activity.isFinishing && !activity.isDestroyed) {
                            Toast.makeText(activity,if(ok) "Local ADB authorized" else "Local ADB unavailable or not authorized",Toast.LENGTH_LONG).show()
                            show(activity)
                        }
                    }
                }.apply { isDaemon=true; start() }
            }.show()
    }
}
