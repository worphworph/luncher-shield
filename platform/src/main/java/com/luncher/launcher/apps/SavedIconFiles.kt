package com.luncher.launcher.apps

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import com.luncher.domain.apps.IconPacks
import com.luncher.domain.apps.CALENDAR_SERIES_MARKER
import com.luncher.domain.apps.calendarSeriesPrefix
import java.util.Calendar
import java.io.File

/** Durable, private PNG snapshots. Resource names are validated; no cache or source pack is required. */
internal class SavedIconFiles(private val context: Context) {
    private val root = File(context.filesDir, "saved-icons")
    private fun file(pkg: String, name: String): File? {
        if (!PACKAGE.matches(pkg) || !RESOURCE.matches(name)) return null
        return File(File(root, pkg), "$name.png")
    }

    private fun seriesDir(pkg: String, name: String): File? {
        val prefix = calendarSeriesPrefix(name) ?: return null
        if (!PACKAGE.matches(pkg)) return null
        return File(File(root, pkg), "calendar-$prefix")
    }

    private fun resolvedFile(pkg: String, name: String): File? {
        val folder = seriesDir(pkg, name) ?: return file(pkg, name)
        return File(folder, "${Calendar.getInstance().get(Calendar.DAY_OF_MONTH)}.png")
    }

    fun save(pkg: String, name: String, source: () -> Drawable?): Boolean = synchronized(LOCK) {
        val target = file(pkg, name) ?: return@synchronized false
        write(target, source)
    }

    /** Capture only one chosen calendar style; no partially saved series is published. */
    fun saveSeries(pkg: String, marker: String, stopped: () -> Boolean, source: (String) -> Drawable?): Boolean = synchronized(LOCK) {
        runCatching {
            val prefix = calendarSeriesPrefix(marker) ?: return@runCatching false
            val target = seriesDir(pkg, marker) ?: return@runCatching false
            if ((1..31).all { File(target, "$it.png").let { f -> f.isFile && f.length() > 0 } }) return@runCatching true
            if (target.exists() || stopped()) return@runCatching false
            target.parentFile?.mkdirs()
            val temp = File.createTempFile("calendar-", ".tmp", target.parentFile)
            if (!temp.delete() || !temp.mkdir()) return@runCatching false
            try {
                for (day in 1..31) {
                    if (stopped() || !write(File(temp, "$day.png")) { source(prefix + day) }) return@runCatching false
                }
                !stopped() && temp.renameTo(target)
            } finally { temp.deleteRecursively() }
        }.getOrDefault(false)
    }

    private fun write(target: File, source: () -> Drawable?): Boolean =
        runCatching {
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

    fun list(): List<IconPacks.Saved> = synchronized(LOCK) {
        root.listFiles().orEmpty().filter { it.isDirectory && PACKAGE.matches(it.name) }.flatMap { folder ->
            folder.listFiles().orEmpty().filter { it.isFile && it.extension == "png" && RESOURCE.matches(it.nameWithoutExtension) }
                .map { IconPacks.Saved(folder.name, it.nameWithoutExtension, it.nameWithoutExtension.replace('_', ' '), it.length()) } +
                folder.listFiles().orEmpty().filter { it.isDirectory && it.name.startsWith("calendar-") &&
                    RESOURCE.matches(it.name.removePrefix("calendar-")) &&
                    (1..31).all { day -> File(it, "$day.png").let { f -> f.isFile && f.length() > 0 } } }
                    .map { dir ->
                        val prefix = dir.name.removePrefix("calendar-")
                        IconPacks.Saved(folder.name, CALENDAR_SERIES_MARKER + prefix, prefix.trimEnd('_').replace('_', ' ') + " · Dynamic Calendar",
                            (1..31).sumOf { File(dir, "$it.png").length() })
                    }
        }.sortedWith(compareBy({ it.name.lowercase(java.util.Locale.ROOT) }, { it.packageName }))
    }

    fun drawable(pkg: String, name: String): Drawable? =
        runCatching {
            val target = resolvedFile(pkg, name) ?: return null
            BitmapFactory.decodeFile(target.absolutePath, BitmapFactory.Options().apply { inScaled = false })
                ?.let { BitmapDrawable(context.resources, it) }
        }.getOrNull()

    fun thumbnail(pkg: String, name: String, size: Int): Bitmap? = runCatching {
        val target = resolvedFile(pkg, name) ?: return null
        val dimensions = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(target.absolutePath, dimensions)
        val pixels = size.coerceIn(1, 128)
        var sample = 1
        while (maxOf(dimensions.outWidth, dimensions.outHeight) / (sample * 2) >= pixels) sample *= 2
        BitmapFactory.decodeFile(target.absolutePath, BitmapFactory.Options().apply { inSampleSize = sample; inScaled = false })
    }.getOrNull()

    fun delete(pkg: String, name: String): Boolean = synchronized(LOCK) {
        val series = seriesDir(pkg, name)
        val target = series ?: file(pkg, name) ?: return@synchronized false
        val deleted = if (series != null) target.deleteRecursively() else target.delete()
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
