package com.luncher.domain.settings

enum class NotificationKind { SYSTEM, MEDIA, MESSAGES, DOWNLOADS, REMINDERS, OTHER }

/** Filters the launcher's envelope, never Android delivery or other apps' notifications. */
data class NotificationFilters(
    val kinds: Set<NotificationKind> = NotificationKind.entries.toSet(),
    val showOngoing: Boolean = true,
    val showServiceStatus: Boolean = false,
    val blockedPackages: Set<String> = emptySet(),
) {
    fun allows(packageName: String, kind: NotificationKind, ongoing: Boolean, foregroundService: Boolean): Boolean =
        packageName !in blockedPackages && kind in kinds && (showOngoing || !ongoing) &&
            (showServiceStatus || !ongoing || !foregroundService)
}

fun notificationKind(category: String?, system: Boolean): NotificationKind = when (category) {
    "transport" -> NotificationKind.MEDIA
    "msg", "email", "call", "social", "missed_call", "voicemail" -> NotificationKind.MESSAGES
    "progress" -> NotificationKind.DOWNLOADS
    "alarm", "reminder", "event" -> NotificationKind.REMINDERS
    "sys" -> NotificationKind.SYSTEM
    else -> if (system) NotificationKind.SYSTEM else NotificationKind.OTHER
}
