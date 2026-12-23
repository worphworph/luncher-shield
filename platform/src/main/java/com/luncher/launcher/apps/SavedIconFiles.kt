package com.luncher.launcher.apps

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import com.luncher.domain.apps.IconPacks
import java.io.File

/** Durable, private PNG snapshots. Resource names are validated; no cache or source pack is required. */
internal class SavedIconFiles(private val context: Context) {
    private val root = File(context.filesDir, "saved-icons")
    private fun file(pkg: String, name: String): File? {
        if (!PACKAGE.matches(pkg) || !RESOURCE.matches(name)) return null
        return File(File(root, pkg), "$name.png")
    }

    fun save(pkg: String, name: String, source: () -> Drawable?): Boolean = synchronized(LOCK) {
        runCatching {
            val target = file(pkg, name) ?: return@runCatching false
            if (target.isFile && target.length() > 0) return@runCatching true
            val drawable = source() ?: return@runCatching false
            val iw = drawable.intrinsicWidth.takeIf { it > 0 } ?: MAX_PIXELS
            val ih = drawable.intrinsicHeight.takeIf { it > 0 } ?: MAX_PIXELS
            val scale = minOf(1.0, MAX_PIXELS.toDouble() / maxOf(iw, ih))
            val w = (iw * scale).toInt().coerceAtLeast(1)
            val h = (ih * scale).toInt().coerceAtLeast(1)
            val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            try {
                drawable.setBounds(0, 0, w, h)
                drawable.draw(Canvas(bitmap))
                target.parentFile?.mkdirs()
                val temp = File.createTempFile("icon-", ".tmp", target.parentFile)
                try {
                    val written = temp.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
                    written && temp.renameTo(target)
                } finally { temp.delete() }
            } finally { bitmap.recycle() }
        }.getOrDefault(false)
    }

    fun list(): List<IconPacks.Saved> = synchronized(LOCK) {
        root.listFiles().orEmpty().filter { it.isDirectory && PACKAGE.matches(it.name) }.flatMap { folder ->
            folder.listFiles().orEmpty().filter { it.isFile && it.extension == "png" && RESOURCE.matches(it.nameWithoutExtension) }
                .map { IconPacks.Saved(folder.name, it.nameWithoutExtension, it.nameWithoutExtension.replace('_', ' '), it.length()) }
        }.sortedWith(compareBy({ it.name.lowercase(java.util.Locale.ROOT) }, { it.packageName }))
    }

    fun drawable(pkg: String, name: String): Drawable? =
        runCatching {
            val target = file(pkg, name) ?: return null
            BitmapFactory.decodeFile(target.absolutePath, BitmapFactory.Options().apply { inScaled = false })
                ?.let { BitmapDrawable(context.resources, it) }
        }.getOrNull()

    fun thumbnail(pkg: String, name: String, size: Int): Bitmap? = runCatching {
        val target = file(pkg, name) ?: return null
        val dimensions = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(target.absolutePath, dimensions)
        val pixels = size.coerceIn(1, 128)
        var sample = 1
        while (maxOf(dimensions.outWidth, dimensions.outHeight) / (sample * 2) >= pixels) sample *= 2
        BitmapFactory.decodeFile(target.absolutePath, BitmapFactory.Options().apply { inSampleSize = sample; inScaled = false })
    }.getOrNull()

    fun delete(pkg: String, name: String): Boolean = synchronized(LOCK) {
        val target = file(pkg, name) ?: return@synchronized false
        val deleted = target.delete()
        if (deleted) target.parentFile?.delete()
        deleted
    }

    private companion object {
        val LOCK = Any()
        val PACKAGE = Regex("[a-zA-Z0-9_]+(?:\\.[a-zA-Z0-9_]+)+")
        val RESOURCE = Regex("[a-zA-Z0-9_]+")
        const val MAX_PIXELS = 512
    }
}
