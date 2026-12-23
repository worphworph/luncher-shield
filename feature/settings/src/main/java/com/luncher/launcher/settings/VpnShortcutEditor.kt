package com.luncher.launcher.settings

import android.app.Activity
import com.luncher.launcher.ui.LuncherAlertDialogBuilder

/** Selects the existing home VPN shortcut provider; does not open or connect to any VPN. */
internal object VpnShortcutEditor {
    fun show(activity: Activity) = with(activity) {
        val apps = graph.installedApps.tvApps().filter { it.launchable.packageName != packageName }.sortedBy { it.label.lowercase() }
        val selected = graph.vpnShortcut.read()
        val labels = arrayOf(getString(R.string.settings_vpn_none)) + apps.map { it.label }.toTypedArray()
        LuncherAlertDialogBuilder(this).setTitle(R.string.settings_vpn)
            .setSingleChoiceItems(labels, apps.indexOfFirst { it.launchable == selected } + 1) { dialog, choice ->
                graph.vpnShortcut.save(if (choice == 0) null else apps[choice - 1].launchable)
                dialog.dismiss()
            }.setNegativeButton(android.R.string.cancel, null).show()
    }
}
