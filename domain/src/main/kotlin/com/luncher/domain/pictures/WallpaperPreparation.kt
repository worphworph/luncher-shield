package com.luncher.domain.pictures

/** The actual encoded dimensions and file size, read from the cached image header. */
data class WallpaperCopy(val width: Int, val height: Int, val bytes: Long)

/** Prepares a display-sized cache entry without retaining its decoded image. */
fun interface WallpaperPreparation {
    fun prepare(picture: PictureId, width: Int, height: Int, stopped: () -> Boolean): Boolean
    fun copyInfo(picture: PictureId, width: Int, height: Int): WallpaperCopy? = null
    fun clearCopies(picture: PictureId? = null) {}
}
