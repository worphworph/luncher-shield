package com.luncher.launcher.apps

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import com.luncher.domain.appearance.AppName
import com.luncher.domain.appearance.HorizontalAlignment
import com.luncher.domain.apps.AppArrangement
import com.luncher.domain.apps.InstalledApp
import com.luncher.domain.apps.LaunchableApp
import com.luncher.domain.apps.LayoutProfile
import com.luncher.domain.apps.LayoutProfiles
import com.luncher.domain.apps.LayoutTile
import com.luncher.domain.apps.TilePlacement
import com.luncher.domain.pictures.PictureId
import java.io.File
import java.io.InputStream
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.roundToInt

class PreferencesLayoutProfiles(private val context: Context) : LayoutProfiles {
    private val preferences = context.getSharedPreferences("layout_profiles", Context.MODE_PRIVATE)
    override fun names() = preferences.all.keys.sorted()
    override fun save(name: String, profile: LayoutProfile) {
        require(name.isNotBlank() && name.length <= 100)
        preferences.edit().putString(name, encode(profile).toString(Charsets.UTF_8)).apply()
    }
    override fun read(name: String): LayoutProfile? = preferences.getString(name, null)?.let { decode(it.toByteArray()) }

    private fun id(app: LaunchableApp) = "${app.packageName}/${app.activityName}"
    private fun app(value: String): LaunchableApp {
        val slash = value.indexOf('/')
        require(slash > 0 && slash < value.lastIndex)
        return LaunchableApp(value.substring(0, slash), value.substring(slash + 1))
    }
    private fun ids(list: List<LaunchableApp>) = JSONArray().apply { list.forEach { put(id(it)) } }
    private fun JSONArray.apps() = (0 until length()).map { app(getString(it)) }.distinct()
    override fun encode(profile: LayoutProfile): ByteArray {
        val tiles = JSONObject()
        profile.tiles.forEach { (app, tile) ->
            tiles.put(id(app), JSONObject().apply {
                tile.name?.let { put("name", it) }
                put("group", ids(tile.groupMembers))
                tile.focusWallpaper?.let { put("focusWallpaper", it.value); if (tile.focusWallpaperDim != 0) put("focusWallpaperDim", tile.focusWallpaperDim); tile.focusWallpaperQuality?.let { quality -> put("focusWallpaperQuality", quality.name) } }
                tile.placement?.let { p -> put("placement", JSONObject().put("row", p.row).put("width", p.widthDp)
                    .put("height", p.heightDp).put("rowHeight", p.rowHeightDp).put("before", p.beforeDp)
                    .put("after", p.afterDp).put("rowTop", p.rowTopDp).put("rowBottom", p.rowBottomDp).put("rowLeft", p.rowLeftDp).put("rowAppName", p.rowAppName?.name).put("centerSection", p.centerSection).put("sectionAlignment", p.sectionAlignment.name)) }
            })
        }
        return JSONObject().put("format", 1).apply {
            profile.arrangement.order?.let { put("order", ids(it)) }
            put("hidden", ids(profile.arrangement.hidden))
            put("tiles", tiles).put("gap", profile.gapDp).put("alignment", profile.alignment.name).put("appName", profile.appName.name)
        }.toString().toByteArray(Charsets.UTF_8)
    }
    override fun decode(bytes: ByteArray): LayoutProfile {
        require(bytes.size <= 1_048_576)
        val json = JSONObject(bytes.toString(Charsets.UTF_8)); require(json.getInt("format") == 1)
        val tiles = json.getJSONObject("tiles")
        val result = tiles.keys().asSequence().associate { key ->
            val data = tiles.getJSONObject(key)
            val p = data.optJSONObject("placement")?.let { TilePlacement(it.getInt("row"), it.getInt("width"), it.getInt("height"), it.getInt("rowHeight"), it.optInt("before"), it.optInt("after"), it.optInt("rowTop"), it.optInt("rowBottom"), it.optInt("rowLeft"), AppName.entries.firstOrNull { value -> value.name == it.optString("rowAppName") }, it.optBoolean("centerSection", false), com.luncher.domain.appearance.VerticalAlignment.entries.firstOrNull { value -> value.name == it.optString("sectionAlignment") } ?: com.luncher.domain.appearance.VerticalAlignment.CENTER) }
            app(key) to LayoutTile(data.opt("name") as? String, p, data.getJSONArray("group").apps(), (data.opt("focusWallpaper") as? String)?.let(::PictureId), data.optInt("focusWallpaperDim").coerceIn(0, 100), com.luncher.domain.appearance.WallpaperQuality.entries.firstOrNull { it.name == data.optString("focusWallpaperQuality") })
        }
        return LayoutProfile(AppArrangement(json.optJSONArray("order")?.apps(), json.getJSONArray("hidden").apps()), result,
            json.getInt("gap").coerceIn(0, 96), HorizontalAlignment.valueOf(json.getString("alignment")), AppName.valueOf(json.getString("appName")))
    }

    /** Read the selected export only; never load its assets, actions, or executable SQL. */
    override fun importSideload(source: InputStream, viewportWidthDp: Int, installed: List<InstalledApp>): LayoutProfile {
        val temp = File.createTempFile("scl-layout-", ".sqlite", context.cacheDir)
        try {
            temp.outputStream().use { output ->
                val buffer = ByteArray(8192); var total = 0
                while (true) {
                    val read = source.read(buffer); if (read < 0) break
                    total += read; require(total <= 32 * 1024 * 1024) { "Layout is too large" }
                    output.write(buffer, 0, read)
                }
            }
            return SQLiteDatabase.openDatabase(temp.path, null, SQLiteDatabase.OPEN_READONLY or SQLiteDatabase.NO_LOCALIZED_COLLATORS).use { db ->
                parseSideload(db, viewportWidthDp, installed)
            }
        } finally { temp.delete() }
    }

    private fun parseSideload(db: SQLiteDatabase, viewportWidthDp: Int, installed: List<InstalledApp>): LayoutProfile {
        val scale = viewportWidthDp.coerceIn(480, 3840) / 3840f
        fun dp(value: Int) = (value * scale).roundToInt().coerceAtLeast(0)
        fun padding(value: String?): Pair<Int, Int> {
            val parts = value.orEmpty().split(','); return (parts.firstOrNull()?.toIntOrNull() ?: 0) to (parts.getOrNull(1)?.toIntOrNull() ?: 0)
        }
        val apps = installed.groupBy { it.launchable.packageName }
        val order = mutableListOf<LaunchableApp>(); val tiles = linkedMapOf<LaunchableApp, LayoutTile>()
        val all = db.rawQuery("SELECT r._id,r.RowHeight,r.PaddingTopBottom,t._id,t.Name,t.dimensions,t.PaddingLeftRight FROM tblrow r JOIN tbltile t ON t.tblrow=r._id ORDER BY r.RowOrder,t.TileOrder", null)
        var row = 0; var previous = -1
        all.use { cursor ->
            while (cursor.moveToNext()) {
                val rowId = cursor.getInt(0)
                val members = db.rawQuery("SELECT value FROM tbltile_item WHERE tbltile=? AND param='app' ORDER BY _id", arrayOf(cursor.getString(3))).use { m ->
                    buildList<LaunchableApp> { while (m.moveToNext()) {
                        val pkg = m.getString(0); if (pkg == "com.android.tv.settings") continue
                        apps[pkg]?.firstOrNull()?.launchable?.let(::add)
                    } }.distinct()
                }
                if (members.isEmpty()) continue
                val leader = members.first()
                if (leader in tiles) continue
                if (rowId != previous) { row++; previous = rowId }
                if (row > 99) break
                val height = dp(cursor.getInt(1)).coerceIn(32,450)
                val width = (if (cursor.getString(5) == "square") height else (height * 16f / 9).roundToInt()).coerceIn(48,800)
                val (top,bottom) = padding(cursor.getString(2)); val (before,after) = padding(cursor.getString(6))
                val placement = TilePlacement(row,width,height,height,dp(before).coerceAtMost(400),dp(after).coerceAtMost(400),dp(top).coerceAtMost(400),dp(bottom).coerceAtMost(400))
                order += leader; tiles[leader] = LayoutTile(cursor.getString(4)?.takeIf { it.isNotBlank() },placement,members.drop(1))
            }
        }
        require(order.isNotEmpty()) { "No matching installed apps in the layout" }
        val hidden = installed.map { it.launchable }.filter { it !in order }
        return LayoutProfile(AppArrangement(order,hidden),tiles,8,HorizontalAlignment.LEFT,AppName.OFF)
    }
}
