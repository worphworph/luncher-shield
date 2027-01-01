package com.luncher.launcher.apps

import android.content.Context
import com.luncher.domain.apps.AppCustomization
import com.luncher.domain.apps.AppCustomizations
import com.luncher.domain.apps.LaunchableApp
import com.luncher.domain.apps.TileBackdrop
import com.luncher.domain.apps.TileFocusShape
import com.luncher.domain.apps.TileImage
import com.luncher.domain.apps.TileLighting
import com.luncher.domain.apps.TileLook
import com.luncher.domain.apps.TilePlacement
import com.luncher.domain.pictures.Fit
import com.luncher.domain.pictures.Framing
import com.luncher.domain.pictures.PictureId
import com.luncher.domain.pictures.PicturePosition
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

/**
 * [AppCustomizations] in SharedPreferences, a file of its own: a key per app, `package/activity`,
 * whose value is what the user set for it as a JSON object, a field per value set:
 * `{"name":"Headlines","image":{"picture":"<id>","fit":"FILL","position":"LEFT","backdrop":"LIGHT_GLASS","focus":"TILE"}}`,
 * the image's look ([TileLook]) with its picture and framing, each value by its name. JSON keeps
 * any character a name may hold (a line break, a `/`), and has room for the values to come. An
 * app with nothing set has no key. A key or a value it can't read is skipped, and so is a field
 * it doesn't know (written by a newer version); an image without a picture is none, and a fit,
 * position, backdrop or focus it doesn't know, or that's missing (an image an older version
 * stored has no look), is the default.
 *
 * Read from storage once per process, then kept; a save writes in the background (`apply`) and
 * tells the listeners at once. Every screen gets this one instance from AppGraph, so a save made
 * on one screen reaches the others.
 */
class PreferencesAppCustomizations(context: Context) : AppCustomizations {

    private val preferences = context.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    private val listeners = mutableListOf<() -> Unit>()

    private var current: Map<LaunchableApp, AppCustomization>? = null

    override fun read(): Map<LaunchableApp, AppCustomization> =
        current ?: decode(preferences.all).also { current = it }

    override fun save(customizations: Map<LaunchableApp, AppCustomization>) {
        val kept = customizations.filter { (id, value) -> id.isFolder || value != AppCustomization.NONE }
        current = kept
        val editor = preferences.edit().clear()
        for ((app, customization) in kept) editor.putString("${app.packageName}/${app.activityName}", encode(customization))
        editor.apply()
        listeners.toList().forEach { it() }
    }

    override fun addListener(listener: () -> Unit) {
        listeners += listener
    }

    override fun removeListener(listener: () -> Unit) {
        listeners -= listener
    }

    private fun encode(customization: AppCustomization): String =
        JSONObject().apply {
            customization.name?.let { put(NAME, it) }
            if (customization.groupMembers.isNotEmpty()) {
                val members = JSONArray()
                for (member in customization.groupMembers) members.put("${member.packageName}/${member.activityName}")
                put(GROUP, members)
            }
            customization.placement?.let {
                put(PLACEMENT, JSONObject().put("row", it.row).put("width", it.widthDp)
                    .put("height", it.heightDp).put("rowHeight", it.rowHeightDp)
                    .put("before", it.beforeDp).put("after", it.afterDp).put("rowTop", it.rowTopDp).put("rowBottom", it.rowBottomDp).put("rowLeft", it.rowLeftDp).put("rowAppName", it.rowAppName?.name).put("centerSection", it.centerSection).put("sectionAlignment", it.sectionAlignment.name))
            }
            customization.focusWallpaper?.let { put("focusWallpaper", it.value); if (customization.focusWallpaperDim != 0) put("focusWallpaperDim", customization.focusWallpaperDim); customization.focusWallpaperQuality?.let { quality -> put("focusWallpaperQuality", quality.name) } }
            val image = customization.image
            val picture = image?.picture
            if (picture == null && image != null && (image.useAppIcon || image.dim != 0 || image.lighting != TileLighting())) put(IMAGE, JSONObject().put("appIcon", image.useAppIcon).apply { if (image.dim != 0) put("dim", image.dim); if (image.lighting != TileLighting()) put("lighting", lightingJson(image.lighting)); if (image.useAppIcon) { image.iconPackage?.let { put("iconPackage", it) }; image.iconDrawable?.let { put("iconDrawable", it) }; put("iconCorner", image.iconCorner); image.iconBackgroundColor?.let { put("iconBackgroundColor", it) }; put("iconScale", image.iconScale); put("bareIconScale", image.bareIconScale); put("iconBackgroundCorner", image.iconBackgroundCorner) } })
            if (picture != null) {
                put(
                    IMAGE,
                    JSONObject()
                        .put(PICTURE, picture.value)
                        .put(FIT, image.framing.fit.name)
                        .put(POSITION, image.framing.position.name)
                        .put(BACKDROP, image.look.backdrop.name)
                        .put(FOCUS, image.look.focus.name)
                        .apply { image.qualityOverride?.let { put("quality", it.name) }; if (image.dim != 0) put("dim", image.dim); if (image.lighting != TileLighting()) put("lighting", lightingJson(image.lighting)) },
                )
            }
        }.toString()

    private fun decode(stored: Map<String, *>): Map<LaunchableApp, AppCustomization> {
        val customizations = HashMap<LaunchableApp, AppCustomization>()
        for ((key, value) in stored) {
            val app = app(key) ?: continue
            val customization = (value as? String)?.let(::customization) ?: continue
            if (app.isFolder || customization != AppCustomization.NONE) customizations[app] = customization
        }
        return customizations
    }

    // Package and class names can't contain '/'.
    private fun app(key: String): LaunchableApp? {
        val slash = key.indexOf('/')
        return if (slash <= 0 || slash == key.lastIndex) null else LaunchableApp(key.substring(0, slash), key.substring(slash + 1))
    }

    private fun customization(value: String): AppCustomization? =
        try {
            val json = JSONObject(value)
            AppCustomization(
                name = json.opt(NAME) as? String,
                image = (json.opt(IMAGE) as? JSONObject)?.let(::image),
                focusWallpaper = (json.opt("focusWallpaper") as? String)?.let(::PictureId),
                focusWallpaperDim = json.optInt("focusWallpaperDim").coerceIn(0, 100),
                focusWallpaperQuality = com.luncher.domain.appearance.WallpaperQuality.entries.firstOrNull { it.name == json.optString("focusWallpaperQuality") },
                placement = (json.opt(PLACEMENT) as? JSONObject)?.let { p ->
                    runCatching { TilePlacement(p.getInt("row"), p.getInt("width"), p.getInt("height"), p.getInt("rowHeight"), p.optInt("before"), p.optInt("after"), p.optInt("rowTop"), p.optInt("rowBottom"), p.optInt("rowLeft"), com.luncher.domain.appearance.AppName.entries.firstOrNull { it.name == p.optString("rowAppName") }, p.optBoolean("centerSection", false), com.luncher.domain.appearance.VerticalAlignment.entries.firstOrNull { it.name == p.optString("sectionAlignment") } ?: com.luncher.domain.appearance.VerticalAlignment.CENTER) }.getOrNull()
                },
                groupMembers = (json.opt(GROUP) as? JSONArray)?.let { members ->
                    (0 until members.length()).mapNotNull { (members.opt(it) as? String)?.let(::app) }.distinct()
                }.orEmpty(),
            )
        } catch (e: JSONException) {
            null
        }

    private fun image(json: JSONObject): TileImage? {
        val dim = json.optInt("dim").coerceIn(0, 100)
        val lighting = json.optJSONObject("lighting")?.let(::readLighting) ?: TileLighting()
        val picture = json.opt(PICTURE) as? String ?: return if (json.optBoolean("appIcon", false) || dim != 0 || lighting != TileLighting()) TileImage(null, useAppIcon = json.optBoolean("appIcon", false), dim = dim, iconPackage = json.optString("iconPackage").takeIf { it.isNotBlank() }, iconCorner = json.optInt("iconCorner", 16).coerceIn(0, 50), iconBackgroundColor = if (json.has("iconBackgroundColor")) json.optInt("iconBackgroundColor") else null, iconScale = json.optInt("iconScale", 80).coerceIn(25, 200), iconBackgroundCorner = json.optInt("iconBackgroundCorner", 16).coerceIn(0, 50), iconDrawable = json.optString("iconDrawable").takeIf { it.isNotBlank() }, bareIconScale = json.optInt("bareIconScale", 100).coerceIn(25, 200), lighting = lighting) else null
        val fit = Fit.entries.firstOrNull { it.name == json.opt(FIT) } ?: Framing().fit
        val position = PicturePosition.entries.firstOrNull { it.name == json.opt(POSITION) } ?: Framing().position
        val backdrop = TileBackdrop.entries.firstOrNull { it.name == json.opt(BACKDROP) } ?: TileLook().backdrop
        val focus = TileFocusShape.entries.firstOrNull { it.name == json.opt(FOCUS) } ?: TileLook().focus
        return TileImage(PictureId(picture), Framing(fit, position), TileLook(backdrop, focus), dim = dim, lighting = lighting, qualityOverride = com.luncher.domain.appearance.BannerQuality.entries.firstOrNull { it.name == json.optString("quality") })
    }

    private fun lightingJson(value: TileLighting): JSONObject =
        JSONObject().put("enabled", value.enabled).put("direction", value.direction)
            .put("highlight", value.highlight).put("shadow", value.shadow)
            .put("softness", value.softness).put("depth", value.depth)

    private fun readLighting(json: JSONObject): TileLighting {
        val default = TileLighting()
        return TileLighting.restored(json.optBoolean("enabled"), json.optInt("direction", default.direction),
            json.optInt("highlight", default.highlight), json.optInt("shadow", default.shadow),
            json.optInt("softness", default.softness), json.optInt("depth", default.depth))
    }

    private companion object {
        const val FILE = "app_customizations"
        const val NAME = "name"
        const val GROUP = "group"
        const val PLACEMENT = "placement"
        const val IMAGE = "image"
        const val PICTURE = "picture"
        const val FIT = "fit"
        const val POSITION = "position"
        const val BACKDROP = "backdrop"
        const val FOCUS = "focus"
    }
}
