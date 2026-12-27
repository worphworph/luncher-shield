package com.luncher.launcher.settings

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.widget.Toast
import android.widget.Button
import android.widget.Switch
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.ArrayAdapter
import android.view.View
import android.view.KeyEvent
import android.content.DialogInterface
import android.view.ViewGroup
import android.widget.CheckedTextView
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

    internal fun eligible(context:Context,name:String):Boolean=runCatching {
        val pm=context.packageManager
        val info=pm.getApplicationInfo(name,0)
        val ordinary=(info.flags and (ApplicationInfo.FLAG_SYSTEM or ApplicationInfo.FLAG_UPDATED_SYSTEM_APP))==0
        if(!info.enabled || info.uid<10000 || (info.flags and ApplicationInfo.FLAG_PERSISTENT)!=0) return@runCatching false
        val launchable=pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LEANBACK_LAUNCHER).setPackage(name),0).isNotEmpty() ||
            pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).setPackage(name),0).isNotEmpty()
        if(!AutoStopPolicy.isAllowed(name,context.packageName,ordinary,!ordinary && launchable)) return@runCatching false
        val keyboard=Settings.Secure.getString(context.contentResolver,Settings.Secure.DEFAULT_INPUT_METHOD)
            ?.substringBefore('/') ?: return@runCatching false
        if(name==keyboard) return@runCatching false
        val home=pm.resolveActivity(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME),0)
            ?.activityInfo?.packageName
        if(name==home) return@runCatching false
        @Suppress("DEPRECATION")
        val services=pm.getPackageInfo(name,PackageManager.GET_SERVICES).services.orEmpty()
        if(services.any { it.permission=="android.permission.BIND_VPN_SERVICE" ||
                it.permission=="android.permission.BIND_INPUT_METHOD" }) return@runCatching false
        launchable || AutoStopPolicy.optionalSystemService(name)
    }.getOrDefault(false)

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

/** A TV-remote-friendly list with independent boot and exit switches. */
internal object AutoStopAppsEditor {
    fun show(activity:Activity) {
        val panel=LinearLayout(activity).apply { orientation=LinearLayout.VERTICAL }
        val chooseButton=Button(activity).apply {
            text="Choose apps to stop ("+AutoStopApps.selected(activity).size+")"
            isAllCaps=false
        }
        val bootSwitch=Switch(activity).apply {
            text="Stop selected apps after restart"
            textOn="Stop"; textOff="Leave running"; showText=true
            isChecked=AutoStopApps.onBoot(activity)
            isFocusable=true
        }
        val homeSwitch=Switch(activity).apply {
            text="Stop selected app when returning Home"
            textOn="Stop"; textOff="Leave running"; showText=true
            isChecked=AutoStopApps.onReturn(activity)
            isFocusable=true
        }
        val adbButton=Button(activity).apply {
            text=if(LocalShizukuLifecycle.autoStopAuthorized(activity)) "Local ADB: Authorized" else "Local ADB: Authorize"
            isAllCaps=false
        }
        val minHeight=(48*activity.resources.displayMetrics.density).toInt()
        listOf(chooseButton,bootSwitch,homeSwitch,adbButton).forEach {
            it.minimumHeight=minHeight
            panel.addView(it,LinearLayout.LayoutParams(-1,-2))
        }
        val dialog=LuncherAlertDialogBuilder(activity).setTitle("Auto-stop apps").setView(panel)
            .setNegativeButton(android.R.string.cancel,null).create()
        chooseButton.setOnClickListener { dialog.dismiss(); choose(activity) }
        adbButton.setOnClickListener { dialog.dismiss(); authorize(activity) }
        bootSwitch.setOnCheckedChangeListener { _,checked ->
            AutoStopApps.configure(activity,AutoStopApps.selected(activity),checked,AutoStopApps.onReturn(activity))
        }
        homeSwitch.setOnCheckedChangeListener { _,checked ->
            AutoStopApps.configure(activity,AutoStopApps.selected(activity),AutoStopApps.onBoot(activity),checked)
        }
        dialog.show()
    }

    private data class Choice(val name:String,val label:String,val system:Boolean,val allowed:Boolean)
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
            Choice(name,runCatching { pm.getApplicationLabel(info).toString() }.getOrDefault(name),system,AutoStopApps.eligible(activity,name))
        }.sortedWith(compareBy<Choice> { it.label.lowercase() }.thenBy { it.name })
        val selected=AutoStopApps.selected(activity).toMutableSet()
        val panel=LinearLayout(activity).apply { orientation=LinearLayout.VERTICAL }
        val tabs=LinearLayout(activity).apply { orientation=LinearLayout.HORIZONTAL }
        val user=Button(activity).apply { text="User apps"; isAllCaps=false }
        val system=Button(activity).apply { text="System apps"; isAllCaps=false }
        tabs.addView(user,LinearLayout.LayoutParams(0,-2,1f))
        tabs.addView(system,LinearLayout.LayoutParams(0,-2,1f))
        panel.addView(tabs)
        val list=ListView(activity).apply {
            choiceMode=ListView.CHOICE_MODE_MULTIPLE
            isFocusable=true
        }
        val density=activity.resources.displayMetrics.density
        panel.addView(list,LinearLayout.LayoutParams(-1,(320*density).toInt()))
        fun display(systemApps:Boolean) {
            user.text=if(systemApps) "User apps" else "✓ User apps"
            system.text=if(systemApps) "✓ System apps" else "System apps"
            val rows=apps.filter { it.system==systemApps }
            val labels=rows.map { it.label+" ("+it.name+")"+if(it.allowed) "" else " · Protected" }
            list.clearChoices()
            list.adapter=object:ArrayAdapter<String>(activity,android.R.layout.simple_list_item_multiple_choice,labels) {
                override fun areAllItemsEnabled()=false
                override fun isEnabled(position:Int)=rows[position].allowed
                override fun getView(position:Int,convertView:View?,parent:ViewGroup):View {
                    val row=super.getView(position,convertView,parent)
                    row.isEnabled=rows[position].allowed
                    row.alpha=if(rows[position].allowed) 1f else .5f
                    (row as? CheckedTextView)?.isChecked=rows[position].name in selected && rows[position].allowed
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
        val save=dialog.getButton(DialogInterface.BUTTON_POSITIVE)
        var returnRow=-1
        list.setOnKeyListener { _,key,event ->
            if(key==KeyEvent.KEYCODE_DPAD_RIGHT && event.action==KeyEvent.ACTION_DOWN) {
                returnRow=list.selectedItemPosition
                save.requestFocus()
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
