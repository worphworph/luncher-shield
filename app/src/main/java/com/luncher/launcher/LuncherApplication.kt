package com.luncher.launcher

import android.app.Application
import com.luncher.launcher.home.HomeGraph
import com.luncher.launcher.settings.SettingsGraph
import com.luncher.launcher.ui.Foreground

/** Holds the single [AppGraph] for the process, and gives each feature its part of it. */
class LuncherApplication : Application(), HomeGraph.Owner, SettingsGraph.Owner {

    private var current: AppGraph? = null

    override fun onCreate() {
        super.onCreate()
        // The accessibility overlay and its own editor share one lightweight process.
        // Do not start main-launcher lifecycle tracking or Shizuku callbacks there.
        if(android.os.Build.VERSION.SDK_INT>=28 && Application.getProcessName()=="$packageName:control_center") return
        Foreground.register(this)
        registerActivityLifecycleCallbacks(object:ActivityLifecycleCallbacks {
            override fun onActivityStarted(activity:android.app.Activity) {}
            override fun onActivityCreated(activity:android.app.Activity,state:android.os.Bundle?) {}
            override fun onActivityResumed(activity:android.app.Activity) {
                if(activity is com.luncher.launcher.home.HomeActivity) com.luncher.launcher.settings.LocalShizukuLifecycle.onLauncherForeground(this@LuncherApplication)
            }
            override fun onActivityPaused(activity:android.app.Activity) {}
            override fun onActivityStopped(activity:android.app.Activity) {}
            override fun onActivitySaveInstanceState(activity:android.app.Activity,state:android.os.Bundle) {}
            override fun onActivityDestroyed(activity:android.app.Activity) {}
        })
    }

    /**
     * Created on first use. Instrumented tests set a graph with fakes before starting an activity,
     * and set a fresh `AppGraph(app)` afterwards; nothing else assigns it.
     */
    var graph: AppGraph
        get() = current ?: AppGraph(this).also { current = it }
        set(value) {
            current = value
        }

    override val homeGraph: HomeGraph get() = graph

    override val settingsGraph: SettingsGraph get() = graph
}
