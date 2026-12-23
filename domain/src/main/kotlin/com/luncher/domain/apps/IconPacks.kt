package com.luncher.domain.apps

/** Reserved non-package identifier for the launcher's own live calendar icon. */
const val DYNAMIC_CALENDAR_ICON = "luncher:dynamic-calendar"

/** Each installed pack is a separate, discoverable source; only resource names are indexed. */
interface IconPacks<Image> {
    data class Pack(val packageName: String, val name: String)
    data class Icon(val drawable: String, val name: String)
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
