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
import org.xmlpull.v1.XmlPullParser
import java.util.Locale

/** Index installed icon packs on demand; persist only explicitly chosen artwork. */
class AndroidIconPacks(private val context: Context) : IconPacks<Bitmap> {
    private val pm = context.packageManager
    private val saved = SavedIconFiles(context)
    override fun saveIcon(packageName: String, drawable: String): Boolean =
        saved.save(packageName, drawable) { packDrawable(pm, packageName, drawable) }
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
            val drawable = packDrawable(pm, pack.packageName, icon.drawable) ?: return null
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
