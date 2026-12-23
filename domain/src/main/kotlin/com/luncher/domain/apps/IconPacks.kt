package com.luncher.domain.apps

/** Reserved non-package identifier for the launcher's own live calendar icon. */
const val DYNAMIC_CALENDAR_ICON = "luncher:dynamic-calendar"
const val CALENDAR_SERIES_MARKER = "calendar-series:"
fun calendarSeriesPrefix(drawable: String?): String? = drawable?.takeIf { it.startsWith(CALENDAR_SERIES_MARKER) }
    ?.removePrefix(CALENDAR_SERIES_MARKER)?.takeIf { it.matches(Regex("[a-zA-Z0-9_]+")) }
fun calendarSeriesResource(drawable: String, day: Int): String = calendarSeriesPrefix(drawable)?.let { it + day.coerceIn(1, 31) } ?: drawable

/** Each installed pack is a separate, discoverable source; only resource names are indexed. */
interface IconPacks<Image> {
    data class Pack(val packageName: String, val name: String)
    data class Icon(val drawable: String, val name: String)
    data class CalendarSeries(val pack: Pack, val prefix: String) {
        val drawable: String get() = CALENDAR_SERIES_MARKER + prefix
        val name: String get() = prefix.trimEnd('_').replace('_', ' ')
    }
    fun calendars(stopped: () -> Boolean = { false }): List<CalendarSeries> = emptyList()
    fun saveCalendar(packageName: String, drawable: String, stopped: () -> Boolean = { false }): Boolean =
        !stopped() && saveIcon(packageName, drawable)
    data class Saved(val packageName: String, val drawable: String, val name: String, val bytes: Long)
    /** Persist only a chosen resource, independently of the installed source. */
    fun saveIcon(packageName: String, drawable: String): Boolean = true
    fun savedIcons(): List<Saved> = emptyList()
    fun savedThumbnail(icon: Saved, size: Int): Image? = null
    fun deleteSaved(icon: Saved): Boolean = false
    fun discover(): List<Pack>
    fun icons(pack: Pack, stopped: () -> Boolean = { false }): List<Icon>
    fun thumbnail(pack: Pack, icon: Icon, size: Int): Image?
}
