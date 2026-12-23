package com.luncher.launcher.apps

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Resources
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.Drawable
import android.util.Xml
import com.luncher.domain.apps.IconPacks
import com.luncher.domain.apps.calendarSeriesPrefix
import com.luncher.domain.apps.calendarSeriesResource
import java.util.Calendar
import org.xmlpull.v1.XmlPullParser
import java.util.Locale

/** Index installed icon packs on demand; persist only explicitly chosen artwork. */
class AndroidIconPacks(private val context: Context) : IconPacks<Bitmap> {
    private val pm = context.packageManager
    private val saved = SavedIconFiles(context)
    override fun saveIcon(packageName: String, drawable: String): Boolean =
        if (calendarSeriesPrefix(drawable) != null) saveCalendar(packageName, drawable)
        else saved.save(packageName, drawable) { packDrawable(pm, packageName, drawable) }

    override fun saveCalendar(packageName: String, drawable: String, stopped: () -> Boolean): Boolean =
        saved.saveSeries(packageName, drawable, stopped) { name -> packDrawable(pm, packageName, name) }

    override fun calendars(stopped: () -> Boolean): List<IconPacks.CalendarSeries> {
        val result = mutableListOf<IconPacks.CalendarSeries>()
        for (pack in discover()) {
            if (stopped()) return emptyList()
            val res = runCatching { pm.getResourcesForApplication(pack.packageName) }.getOrNull() ?: continue
            val prefixes = linkedSetOf<String>()
            fun read(parser: XmlPullParser) {
                while (parser.eventType != XmlPullParser.END_DOCUMENT && !stopped()) {
                    if (parser.eventType == XmlPullParser.START_TAG && parser.name == "calendar") {
                        val prefix = parser.getAttributeValue(null, "prefix").orEmpty()
                        if (prefix.matches(RESOURCE_NAME) && prefixes.size < 1000) prefixes.add(prefix)
                    }
                    parser.next()
                }
            }
            // Some packs keep different definitions in the compiled XML and the asset.
            runCatching {
                val id = res.getIdentifier("appfilter", "xml", pack.packageName)
                if (id != 0) res.getXml(id).use { read(it) }
            }
            runCatching {
                res.assets.open("appfilter.xml").use { input ->
                    val parser = Xml.newPullParser()
                    parser.setInput(input, null)
                    read(parser)
                }
            }
            for (prefix in prefixes) {
                if (stopped()) return emptyList()
                if ((1..31).all { day ->
                        val name = prefix + day
                        res.getIdentifier(name, "drawable", pack.packageName) != 0 ||
                            res.getIdentifier(name, "mipmap", pack.packageName) != 0
                    }) result.add(IconPacks.CalendarSeries(pack, prefix))
            }
        }
        return result.sortedWith(compareBy({ it.pack.name.lowercase(Locale.ROOT) }, { it.prefix }))
    }
    override fun savedIcons() = saved.list()
    override fun savedThumbnail(icon: IconPacks.Saved, size: Int): Bitmap? =
        saved.thumbnail(icon.packageName, icon.drawable, size)
    override fun deleteSaved(icon: IconPacks.Saved): Boolean = saved.delete(icon.packageName, icon.drawable)


    override fun discover(): List<IconPacks.Pack> {
        val providers = linkedSetOf<String>()
        for (action in actions) {
            for (intent in listOf(Intent(action), Intent(Intent.ACTION_MAIN).addCategory(action))) {
                runCatching { pm.queryIntentActivities(intent, 0) }.getOrDefault(emptyList())
                    .mapNotNullTo(providers) { it.activityInfo?.packageName }
            }
        }
        return providers.mapNotNull { pkg ->
            runCatching {
                val info = pm.getApplicationInfo(pkg, 0)
                IconPacks.Pack(pkg, info.loadLabel(pm).toString())
            }.getOrNull()
        }.sortedWith(compareBy({ it.name.lowercase(Locale.ROOT) }, { it.packageName }))
    }

    override fun icons(pack: IconPacks.Pack, stopped: () -> Boolean): List<IconPacks.Icon> {
        val res = runCatching { pm.getResourcesForApplication(pack.packageName) }.getOrNull() ?: return emptyList()
        val names = linkedMapOf<String, String>()
        // CandyBar and other common pack formats provide drawable.xml; appfilter.xml also covers
        // packs that list only component mappings. Neither path decodes any image.
        for (file in listOf("drawable", "appfilter")) {
            if (stopped()) return emptyList()
            parse(res, pack.packageName, file, stopped, names)
        }
        return names.map { IconPacks.Icon(it.key, it.value) }
    }

    private fun parse(res: Resources, pkg: String, file: String, stopped: () -> Boolean, names: MutableMap<String, String>) {
        fun read(parser: XmlPullParser) {
            while (parser.eventType != XmlPullParser.END_DOCUMENT && !stopped() && names.size < 100_000) {
                if (parser.eventType == XmlPullParser.START_TAG && parser.name == "item") {
                    val raw = parser.getAttributeValue(null, "drawable").orEmpty().removePrefix("@drawable/").removePrefix("@mipmap/")
                    if (raw.matches(RESOURCE_NAME) && raw !in names &&
                        (res.getIdentifier(raw, "drawable", pkg) != 0 || res.getIdentifier(raw, "mipmap", pkg) != 0)) {
                        val title = parser.getAttributeValue(null, "name")?.takeIf { it.isNotBlank() }
                        names[raw] = title ?: raw.replace('_', ' ')
                    }
                }
                parser.next()
            }
        }
        runCatching {
            val id = res.getIdentifier(file, "xml", pkg)
            if (id != 0) res.getXml(id).use { read(it) }
            else res.assets.open("$file.xml").use { input ->
                val parser = Xml.newPullParser()
                parser.setInput(input, null)
                read(parser)
            }
        }
    }

    override fun thumbnail(pack: IconPacks.Pack, icon: IconPacks.Icon, size: Int): Bitmap? =
        runCatching {
            val name = calendarSeriesResource(icon.drawable, Calendar.getInstance().get(Calendar.DAY_OF_MONTH))
            val drawable = if (calendarSeriesPrefix(icon.drawable) != null)
                saved.drawable(pack.packageName, icon.drawable) ?: packDrawable(pm, pack.packageName, name)
                else packDrawable(pm, pack.packageName, name)
            if (drawable == null) return null
            val pixels = size.coerceIn(1, 128)
            val bitmap = Bitmap.createBitmap(pixels, pixels, Bitmap.Config.ARGB_8888)
            drawable.bounds = iconOnlyBounds(pixels, pixels, drawable.intrinsicWidth, drawable.intrinsicHeight)
            drawable.draw(Canvas(bitmap))
            bitmap
        }.getOrNull()

    private companion object {
        val RESOURCE_NAME = Regex("[a-zA-Z0-9_]+")
        val actions = listOf("org.adw.launcher.THEMES", "com.novalauncher.THEME", "com.teslacoilsw.launcher.THEME",
            "com.anddoes.launcher.THEME", "com.gau.go.launcherex.theme", "com.dlto.atom.launcher.THEME",
            "com.smartlauncher.THEMES")
    }
}

/** Resource name survives changes to generated numeric resource IDs after a pack update. */
internal fun packDrawable(pm: PackageManager, pkg: String, name: String): Drawable? {
    val res = pm.getResourcesForApplication(pkg)
    val id = res.getIdentifier(name, "drawable", pkg).takeIf { it != 0 }
        ?: res.getIdentifier(name, "mipmap", pkg)
    return if (id == 0) null else res.getDrawable(id, null)
}
