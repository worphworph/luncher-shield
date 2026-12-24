package com.luncher.launcher.settings

import android.app.Activity
import com.luncher.domain.settings.NotificationFilters
import com.luncher.domain.settings.NotificationKind
import com.luncher.launcher.ui.LuncherAlertDialogBuilder
import com.luncher.launcher.ui.NotificationFilterPreferences
import java.util.Locale

/** Local display filters only. Nothing changes Android's notification permissions or delivery. */
internal object NotificationFilterEditor {
    fun show(activity: Activity) {
        val labels = intArrayOf(R.string.settings_notify_categories, R.string.settings_notify_apps, R.string.settings_notify_reset)
        LuncherAlertDialogBuilder(activity).setTitle(R.string.settings_notification_filters)
            .setItems(labels.map { activity.getString(it) }.toTypedArray()) { _, choice ->
                when (choice) {
                    0 -> categories(activity)
                    1 -> apps(activity)
                    2 -> reset(activity)
                }
            }.setNegativeButton(android.R.string.cancel, null).show()
    }

    private fun categories(activity: Activity) {
        val current = NotificationFilterPreferences.read(activity)
        val kinds = NotificationKind.entries
        val names = intArrayOf(R.string.settings_notify_system, R.string.settings_notify_media,
            R.string.settings_notify_messages, R.string.settings_notify_downloads,
            R.string.settings_notify_reminders, R.string.settings_notify_other,
            R.string.settings_notify_received_files, R.string.settings_notify_ongoing, R.string.settings_notify_services)
        val checked = BooleanArray(names.size) { index ->
            when (index) { kinds.size -> current.showOngoing; kinds.size + 1 -> current.showServiceStatus; else -> kinds[index] in current.kinds }
        }
        LuncherAlertDialogBuilder(activity).setTitle(R.string.settings_notify_categories)
            .setMultiChoiceItems(names.map { activity.getString(it) }.toTypedArray(), checked) { _, index, value -> checked[index] = value }
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(android.R.string.ok) { _, _ ->
                NotificationFilterPreferences.save(activity, current.copy(kinds = kinds.filterIndexed { index, _ -> checked[index] }.toSet(),
                    showOngoing = checked[kinds.size], showServiceStatus = checked[kinds.size + 1]))
                show(activity)
            }.show()
    }

    @Suppress("DEPRECATION")
    private fun apps(activity: Activity) {
        val current = NotificationFilterPreferences.read(activity)
        val pm = activity.packageManager
        val installed = pm.getInstalledApplications(0).map { it.packageName to it.loadLabel(pm).toString() }.toMutableList()
        current.blockedPackages.filterNot { blocked -> installed.any { it.first == blocked } }.forEach { installed.add(it to it) }
        val entries = installed.distinctBy { it.first }.sortedWith(compareBy({ it.second.lowercase(Locale.ROOT) }, { it.first }))
        val duplicates = entries.groupingBy { it.second }.eachCount()
        val labels = entries.map { if ((duplicates[it.second] ?: 0) > 1) "${it.second} · ${it.first}" else it.second }.toTypedArray()
        val checked = BooleanArray(entries.size) { entries[it].first !in current.blockedPackages }
        LuncherAlertDialogBuilder(activity).setTitle(R.string.settings_notify_apps)
            .setMultiChoiceItems(labels, checked) { _, index, value -> checked[index] = value }
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(android.R.string.ok) { _, _ ->
                NotificationFilterPreferences.save(activity, current.copy(blockedPackages = entries.filterIndexed { index, _ -> !checked[index] }.map { it.first }.toSet()))
                show(activity)
            }.show()
    }

    private fun reset(activity: Activity) {
        LuncherAlertDialogBuilder(activity).setTitle(R.string.settings_notify_reset)
            .setMessage(R.string.settings_notify_reset_confirm).setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(android.R.string.ok) { _, _ ->
                NotificationFilterPreferences.save(activity, NotificationFilters())
                show(activity)
            }.show()
    }
}
