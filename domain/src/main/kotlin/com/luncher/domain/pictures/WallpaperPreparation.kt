package com.luncher.domain.pictures

/** Prepares a display-sized cache entry without retaining its decoded image. */
fun interface WallpaperPreparation {
    fun prepare(picture: PictureId, width: Int, height: Int, stopped: () -> Boolean): Boolean
}
