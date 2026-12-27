package com.luncher.launcher.settings

import android.app.Activity
import com.luncher.launcher.ui.LuncherAlertDialogBuilder

/** A separate, read-on-demand list; no background monitor or saved history. */
object ExitHistoryEditor {
    fun show(activity:Activity) {
        val waiting=LuncherAlertDialogBuilder(activity).setTitle("Exit history")
            .setMessage("Reading Android's recent process exits… Allow local ADB if requested.")
            .setNegativeButton(android.R.string.cancel,null).create()
        waiting.show()
        Thread {
            val entries=LocalShizukuLifecycle.exitHistory(activity.applicationContext)
            activity.runOnUiThread {
                if(activity.isFinishing || activity.isDestroyed || !waiting.isShowing) return@runOnUiThread
                waiting.dismiss()
                if(entries==null) {
                    LuncherAlertDialogBuilder(activity).setTitle("Exit history")
                        .setMessage("Android exit history could not be read. Check local ADB authorization and try again.")
                        .setPositiveButton(android.R.string.ok,null).show()
                } else render(activity,entries,false)
            }
        }.apply { isDaemon=true; start() }
    }

    private fun render(activity:Activity,entries:List<ExitHistoryPolicy.Entry>,lowOnly:Boolean) {
        val shown=if(lowOnly) entries.filter { it.lowMemory } else entries
        val builder=LuncherAlertDialogBuilder(activity).setTitle(if(lowOnly) "Exit history · Low memory" else "Exit history · Recent exits")
            .setNegativeButton(android.R.string.cancel,null)
            .setNeutralButton(if(lowOnly) "All exits" else "Low memory") { _,_ -> render(activity,entries,!lowOnly) }
        if(shown.isEmpty()) builder.setMessage(if(lowOnly) "No explicitly reported low-memory exits in the latest records." else "Android returned no recent exit records.")
        else builder.setItems(shown.map { it.process+"\n"+it.timestamp+" · "+it.reason }.toTypedArray()) { _,index ->
            val entry=shown[index]
            LuncherAlertDialogBuilder(activity).setTitle(entry.process)
                .setMessage(entry.timestamp+"\n\nAndroid reason "+entry.reasonCode+": "+entry.reason)
                .setPositiveButton("Back") { _,_ -> render(activity,entries,lowOnly) }.show()
        }
        builder.show()
    }
}
