package com.luncher.launcher.ui

import android.content.Context
import android.content.SharedPreferences
import com.luncher.domain.settings.NotificationFilters
import com.luncher.domain.settings.NotificationKind

/** Shared between the settings editor and Android's notification listener in the same app. */
object NotificationFilterPreferences {
    fun preferences(context: Context): SharedPreferences = context.getSharedPreferences("notification_filters", Context.MODE_PRIVATE)
    fun read(context: Context): NotificationFilters {
        val p = preferences(context)
        val kinds = p.getStringSet("kinds", null)?.let { names -> NotificationKind.entries.filter { it.name in names }.toSet() }
            ?: NotificationKind.entries.toSet()
        return NotificationFilters(kinds, p.getBoolean("ongoing", true), p.getBoolean("services", false),
            p.getStringSet("blocked", emptySet()).orEmpty().toSet())
    }
    fun save(context: Context, filters: NotificationFilters) {
        preferences(context).edit().putStringSet("kinds", filters.kinds.map { it.name }.toSet())
            .putBoolean("ongoing", filters.showOngoing).putBoolean("services", filters.showServiceStatus)
            .putStringSet("blocked", filters.blockedPackages.toSet()).apply()
    }
}
