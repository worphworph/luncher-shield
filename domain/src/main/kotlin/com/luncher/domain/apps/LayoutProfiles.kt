package com.luncher.domain.apps

import com.luncher.domain.appearance.AppName
import com.luncher.domain.appearance.HorizontalAlignment
import java.io.InputStream

/** Portable arrangement and tile geometry; image files themselves remain in the picture library. */
data class LayoutTile(val name: String?, val placement: TilePlacement?, val groupMembers: List<LaunchableApp>, val focusWallpaper: com.luncher.domain.pictures.PictureId? = null, val focusWallpaperDim: Int = 0, val focusWallpaperQuality: com.luncher.domain.appearance.WallpaperQuality? = null)

data class LayoutProfile(
    val arrangement: AppArrangement,
    val tiles: Map<LaunchableApp, LayoutTile>,
    val gapDp: Int,
    val alignment: HorizontalAlignment,
    val appName: AppName,
) {
    /** Keep existing custom images when applying another layout. */
    fun applyTo(current: Map<LaunchableApp, AppCustomization>): Map<LaunchableApp, AppCustomization> =
        (current.keys + tiles.keys).filter { !it.isFolder || it in tiles }.associateWith { app ->
            val tile = tiles[app]
            (current[app] ?: AppCustomization.NONE).copy(name = tile?.name, placement = tile?.placement, groupMembers = tile?.groupMembers.orEmpty(), focusWallpaper = tile?.focusWallpaper, focusWallpaperDim = tile?.focusWallpaperDim ?: 0, focusWallpaperQuality = tile?.focusWallpaperQuality)
        }.filter { (id, value) -> id.isFolder || value != AppCustomization.NONE }
}

interface LayoutProfiles {
    fun names(): List<String>
    fun save(name: String, profile: LayoutProfile)
    fun read(name: String): LayoutProfile?
    fun encode(profile: LayoutProfile): ByteArray
    fun decode(bytes: ByteArray): LayoutProfile
    fun importSideload(source: InputStream, viewportWidthDp: Int, installed: List<InstalledApp>): LayoutProfile
}

object NoLayoutProfiles : LayoutProfiles {
    override fun names(): List<String> = emptyList()
    override fun save(name: String, profile: LayoutProfile) = Unit
    override fun read(name: String): LayoutProfile? = null
    override fun encode(profile: LayoutProfile): ByteArray = error("Not available")
    override fun decode(bytes: ByteArray): LayoutProfile = error("Not available")
    override fun importSideload(source: InputStream, viewportWidthDp: Int, installed: List<InstalledApp>): LayoutProfile = error("Not available")
}
