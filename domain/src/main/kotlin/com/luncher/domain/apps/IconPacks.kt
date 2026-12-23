package com.luncher.domain.apps

/** Each installed pack is a separate, discoverable source; only resource names are indexed. */
interface IconPacks<Image> {
    data class Pack(val packageName: String, val name: String)
    data class Icon(val drawable: String, val name: String)
    fun discover(): List<Pack>
    fun icons(pack: Pack, stopped: () -> Boolean = { false }): List<Icon>
    fun thumbnail(pack: Pack, icon: Icon, size: Int): Image?
}
