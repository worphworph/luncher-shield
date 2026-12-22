package com.luncher.launcher.pictures

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import com.luncher.domain.pictures.PictureId
import com.luncher.domain.pictures.PictureImages
import com.luncher.domain.pictures.PictureStyle
import com.luncher.domain.pictures.WallpaperPreparation
import java.io.File
import java.io.IOException

/** A disk-only cache of display-size, lossless wallpapers. Decode one final bitmap, rather
 * than rereading and scaling a working copy for each focus event. Original pictures remain in
 * the library; the bounded cache may be removed without losing any assignment. */
class OptimizedWallpaperImages(context: Context, externalSources: ExternalOriginalSources? = null) : PictureImages<Bitmap>, WallpaperPreparation {
    private val originals = FilePictureImages(context, externalSources = externalSources)
    private val directory = File(context.cacheDir, "optimized-wallpapers-v1")

    override fun cached(picture: PictureId, width: Int, height: Int, style: PictureStyle): Bitmap? = null

    private fun cacheFile(picture: PictureId, width: Int, height: Int): File? =
        if (picture.value.matches(Regex("[a-zA-Z0-9_-]+"))) File(directory, "${picture.value}-${width}x${height}.png") else null

    override fun copyInfo(picture: PictureId, width: Int, height: Int): com.luncher.domain.pictures.WallpaperCopy? {
        val file = cacheFile(picture, width, height) ?: return null
        if (!file.isFile) return null
        val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.path, options)
        if (options.outWidth != width || options.outHeight != height) return null
        return com.luncher.domain.pictures.WallpaperCopy(options.outWidth, options.outHeight, file.length())
    }

    override fun clearCopies(picture: PictureId?) {
        if (picture != null && !picture.value.matches(Regex("[a-zA-Z0-9_-]+"))) return
        directory.listFiles().orEmpty().filter { file ->
            file.name.endsWith(".png") && (picture == null || file.name.matches(Regex(Regex.escape(picture.value) + "-[0-9]+x[0-9]+\\.png")))
        }.forEach { it.delete() }
    }

    override fun prepare(picture: PictureId, width: Int, height: Int, stopped: () -> Boolean): Boolean {
        if (stopped()) return false
        if (copyInfo(picture, width, height) != null) return true
        val bitmap = render(picture, width, height, PictureStyle(), stopped) ?: return false
        bitmap.recycle()
        return !stopped() && File(directory, "${picture.value}-${width}x${height}.png").isFile
    }

    override fun render(picture: PictureId, width: Int, height: Int, style: PictureStyle, stopped: () -> Boolean): Bitmap? {
        if (style.dim > 0 && style.copy(dim = 0) == PictureStyle()) {
            val plain = render(picture, width, height, PictureStyle(), stopped) ?: return null
            if (stopped()) { plain.recycle(); return null }
            val image = if (plain.isMutable) plain else {
                val copy = plain.copy(Bitmap.Config.ARGB_8888, true)
                plain.recycle()
                copy ?: return null
            }
            PictureFiles.dim(image, style.dim)
            return image
        }
        if (style != PictureStyle() || !picture.value.matches(Regex("[a-zA-Z0-9_-]+"))) {
            return originals.render(picture, width, height, style, stopped)
        }
        if (stopped()) return null
        val file = File(directory, "${picture.value}-${width}x${height}.png")
        if (file.isFile) {
            val image = BitmapFactory.decodeFile(file.path, BitmapFactory.Options().apply { inMutable = true })
            if (image != null && image.width == width && image.height == height) {
                if (stopped()) { image.recycle(); return null }
                file.setLastModified(System.currentTimeMillis())
                return image
            }
            image?.recycle()
            file.delete()
        }
        val image = originals.render(picture,width,height,style,stopped) ?: return null
        if (stopped()) { image.recycle(); return null }
        directory.mkdirs()
        val temp = File(directory, file.name + ".new")
        try {
            val saved = temp.outputStream().use { image.compress(Bitmap.CompressFormat.PNG, 0, it) }
            if (saved && !stopped()) temp.renameTo(file)
        } catch (_: IOException) {
            // A full disk does not prevent displaying the image.
        } finally { temp.delete() }
        if (stopped()) { image.recycle(); return null }
        trim()
        return image
    }

    private fun trim() {
        val files = directory.listFiles().orEmpty().filter { it.name.endsWith(".png") }.sortedByDescending { it.lastModified() }
        var total = 0L
        for (file in files) {
            total += file.length()
            if (total > 96L * 1024 * 1024) file.delete()
        }
    }
}
