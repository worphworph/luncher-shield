package com.luncher.launcher.settings

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.TextView
import com.luncher.domain.apps.LaunchableApp
import com.luncher.domain.apps.homeApps
import com.luncher.domain.jobs.Cancellable
import com.luncher.domain.jobs.JobPriority
import com.luncher.domain.jobs.LatestRequest
import com.luncher.domain.pictures.FolderPicture
import com.luncher.domain.pictures.Framing
import com.luncher.domain.pictures.ImportResult
import com.luncher.domain.pictures.Picture
import com.luncher.domain.pictures.PictureId
import com.luncher.domain.pictures.PictureStyle
import com.luncher.domain.pictures.inListOrder
import com.luncher.launcher.ui.styleAll
import com.luncher.launcher.ui.styleScreen
import java.util.Locale

/** Select a tile's focus wallpaper directly from the media folder, or reuse a library image.
 * Only the selected file is imported; thumbnails are loaded for recycled visible rows. */
class TileWallpaperActivity : Activity() {
    private sealed interface Entry {
        data object Default : Entry
        data class Folder(val picture: FolderPicture<Uri>) : Entry
        data class Library(val picture: Picture) : Entry
    }

    private val main = Handler(Looper.getMainLooper())
    private val theme by lazy { ScreenTheme(graph.appearanceSettings) {
        window.styleScreen(it)
        rows.notifyDataSetChanged()
    } }
    private val rows = Rows()
    private lateinit var list: ListView
    private lateinit var launchable: LaunchableApp
    private val logoMode get() = intent.getBooleanExtra(EXTRA_LOGO, false)
    private lateinit var status: TextView
    private var entries: List<Entry> = listOf(Entry.Default)
    private var selected: PictureId? = null
    private var active = false
    private var generation = 0
    private var importing: Cancellable? = null
    private var working: AlertDialog? = null
    private var dimDialog: AlertDialog? = null
    private var dimRequest: LatestRequest? = null
    private val requests = mutableMapOf<View, LatestRequest>()
    private val width by lazy { resources.getDimensionPixelSize(R.dimen.settings_pictures_thumbnail_width) }
    private val height by lazy { resources.getDimensionPixelSize(R.dimen.settings_pictures_thumbnail_height) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (!logoMode) {
            val pkg = intent.getStringExtra(EXTRA_PACKAGE) ?: return finish()
            val component = intent.getStringExtra(EXTRA_ACTIVITY) ?: return finish()
            launchable = LaunchableApp(pkg, component)
        }
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val padding = resources.getDimensionPixelSize(R.dimen.settings_pictures_margin_horizontal)
            setPadding(padding, padding / 2, padding, padding / 2)
        }
        val title = TextView(this).apply {
            setText(if (logoMode) R.string.settings_header_logo_choose else R.string.settings_tile_wallpaper_title)
            textSize = 24f
            setTextColor(theme.roles.onSurface)
        }
        status = TextView(this).apply {
            textSize = 14f
            setTextColor(theme.roles.onSurfaceVariant)
            text = graph.originalGraphicsFolder?.destination() ?: dropFolder()
        }
        list = ListView(this).apply {
            adapter = rows
            divider = null
            isFocusable = true
            isFocusableInTouchMode = true
            setItemsCanFocus(false)
            setRecyclerListener { view -> requests.remove(view)?.stop() }
            setOnItemClickListener { _, _, position, _ -> choose(entries[position]) }
        }
        root.addView(title)
        root.addView(status)
        root.addView(list, LinearLayout.LayoutParams(-1, 0, 1f))
        setContentView(root)
        window.styleScreen(theme.roles)
        list.requestFocus()
    }

    override fun onStart() {
        super.onStart()
        if (!::list.isInitialized) return
        active = true
        theme.start()
        status.text = graph.originalGraphicsFolder?.destination() ?: dropFolder()
        val request = ++generation
        selected = if (logoMode) graph.appearanceSettings.read().topBar.logoPicture else {
            val arrangements = arranged()
            (arrangements.shown + arrangements.hidden).firstOrNull { it.launchable == launchable }?.customization?.focusWallpaper
        }
        graph.folderPictures.list { found ->
            if (!active || request != generation) return@list
            val library = graph.pictures.read()
            val ordered = inListOrder(found, Locale.getDefault())
            entries = listOf(Entry.Default) + ordered.map { Entry.Folder(it) } +
                library.sortedBy { it.name.lowercase(Locale.ROOT) }
                    .filter { picture -> ordered.none { it.name == picture.name && it.bytes == picture.bytes } }
                    .map { Entry.Library(it) }
            rows.notifyDataSetChanged()
            val index = entries.indexOfFirst { entry ->
                when (entry) {
                    Entry.Default -> selected == null
                    is Entry.Library -> entry.picture.id == selected
                    is Entry.Folder -> library.any { it.id == selected && it.name == entry.picture.name && it.bytes == entry.picture.bytes }
                }
            }
            list.setSelection(index.coerceAtLeast(0))
        }
    }

    override fun onStop() {
        active = false
        generation++
        requests.values.forEach { it.stop() }
        requests.clear()
        importing?.cancel()
        importing = null
        working?.dismiss()
        working = null
        dimRequest?.stop()
        dimDialog?.dismiss()
        dimDialog = null
        if (::list.isInitialized) {
            theme.stop()
            graph.folderPictures.forgetPreviews()
        }
        super.onStop()
    }

    private fun arranged() = homeApps(graph.installedApps.tvApps(), packageName,
        graph.appArrangements.read(), graph.appCustomizations.read(), Locale.getDefault())

    private fun save(id: PictureId?, dim: Int = 0, quality: com.luncher.domain.appearance.WallpaperQuality? = null) {
        if (logoMode) {
            val settings = graph.appearanceSettings
            val appearance = settings.read()
            settings.write(appearance.copy(topBar = appearance.topBar.copy(logoPicture = id, logoDim = if (id == null) 0 else dim)))
            return finish()
        }
        val latest = arranged()
        val app = (latest.shown + latest.hidden).firstOrNull { it.launchable == launchable } ?: return finish()
        graph.appCustomizations.save(latest.withFocusWallpaper(app, id, dim, quality))
        finish()
    }

    private fun editDim(id: PictureId) {
        val picture = graph.pictures.read().firstOrNull { it.id == id } ?: return
        val current = if (logoMode) graph.appearanceSettings.read().topBar.let { if (it.logoPicture == id) it.logoDim else 0 }
            else graph.appCustomizations.read()[launchable]?.let { if (it.focusWallpaper == id) it.focusWallpaperDim else 0 } ?: 0
        var quality = if (logoMode) null else graph.appCustomizations.read()[launchable]
            ?.takeIf { it.focusWallpaper == id }?.focusWallpaperQuality
        val density = resources.displayMetrics.density
        val preview = ImageView(this).apply { scaleType = ImageView.ScaleType.FIT_CENTER }
        val slider = GraphicDimSlider(this).apply {
            show(current)
            changed = { value -> preview.colorFilter = com.luncher.launcher.ui.graphicDim(value) }
        }
        preview.colorFilter = com.luncher.launcher.ui.graphicDim(current)
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val pad = (16 * density).toInt()
            setPadding(pad, pad, pad, pad)
            addView(preview, LinearLayout.LayoutParams(-1, (160 * density).toInt()))
            addView(slider, LinearLayout.LayoutParams(-1, -2))
            if (!logoMode) addView(com.luncher.launcher.ui.PillButton(this@TileWallpaperActivity).apply {
                showWallpaperQuality(quality)
                minimumHeight = resources.getDimensionPixelSize(com.luncher.launcher.ui.R.dimen.button_height)
                isFocusable = true
                isFocusableInTouchMode = true
                kind = com.luncher.launcher.ui.PillButton.TONAL
                style(theme.roles)
                setOnClickListener { pickWallpaperQuality(quality) { value -> quality = value; showWallpaperQuality(value) } }
            }, LinearLayout.LayoutParams(-1, -2))
        }
        val dialog = com.luncher.launcher.ui.LuncherAlertDialogBuilder(this).setTitle(picture.name).setView(content)
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(android.R.string.ok) { _, _ -> save(id, slider.value, quality) }.create()
        dimDialog = dialog
        val request = LatestRequest(graph.jobs, JobPriority.PICTURE_SCREENS) { main.post(it) }
        dimRequest = request
        dialog.setOnDismissListener {
            request.stop()
            if (dimDialog === dialog) dimDialog = null
            if (dimRequest === request) dimRequest = null
        }
        dialog.show()
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).isEnabled = false
        val screenRatio = resources.displayMetrics.widthPixels.toFloat() / resources.displayMetrics.heightPixels.coerceAtLeast(1)
        val ratio = if (logoMode) picture.width.toFloat() / picture.height.coerceAtLeast(1) else screenRatio
        val (w, h) = if (ratio >= 1f) 640 to (640 / ratio).toInt().coerceAtLeast(1) else (640 * ratio).toInt().coerceAtLeast(1) to 640
        request.load({ stopped -> graph.thumbnails.render(id, w, h, PictureStyle(), stopped) }) { bitmap ->
            if (dimDialog === dialog && dialog.isShowing) {
                preview.setImageBitmap(bitmap)
                dialog.getButton(AlertDialog.BUTTON_POSITIVE).isEnabled = bitmap != null
            }
        }
    }

    private fun choose(entry: Entry) {
        if (importing != null) return
        when (entry) {
            Entry.Default -> save(null)
            is Entry.Library -> editDim(entry.picture.id)
            is Entry.Folder -> {
                requests.values.forEach { it.stop() }
                requests.clear()
                working = com.luncher.launcher.ui.LuncherAlertDialogBuilder(this).setMessage(R.string.settings_pictures_adding)
                    .setNegativeButton(android.R.string.cancel) { _, _ ->
                        importing?.cancel()
                        importing = null
                        rows.notifyDataSetChanged()
                    }.setCancelable(false).show()
                importing = graph.pictureImport.add(entry.picture.source) { result ->
                    importing = null
                    working?.dismiss()
                    working = null
                    if (!active) return@add
                    when (result) {
                        is ImportResult.Added -> editDim(result.picture.id)
                        is ImportResult.AlreadyThere -> editDim(result.picture.id)
                        is ImportResult.SameFile -> editDim(result.picture.id)
                        else -> {
                            com.luncher.launcher.ui.LuncherAlertDialogBuilder(this).setTitle(notAddedTitle(result))
                                .setMessage(whyNotAdded(result)).setPositiveButton(android.R.string.ok, null).show()
                            rows.notifyDataSetChanged()
                        }
                    }
                }
            }
        }
    }

    private inner class Rows : BaseAdapter() {
        override fun getCount() = entries.size
        override fun getItem(position: Int) = entries[position]
        override fun getItemId(position: Int) = position.toLong()

        override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
            val row = convertView ?: layoutInflater.inflate(R.layout.settings_pictures_row, parent, false)
            requests.remove(row)?.stop()
            row.isFocusable = false
            row.isFocusableInTouchMode = false
            val entry = entries[position]
            val image = row.findViewById<ImageView>(R.id.settings_pictures_thumbnail)
            val label = row.findViewById<TextView>(R.id.settings_pictures_name)
            val detail = row.findViewById<TextView>(R.id.settings_pictures_details)
            val check = row.findViewById<View>(R.id.settings_pictures_chosen)
            image.setImageDrawable(null)
            detail.visibility = View.VISIBLE
            val chosen = when (entry) {
                Entry.Default -> {
                    label.setText(if (logoMode) R.string.settings_header_logo_none else R.string.settings_tile_wallpaper_default)
                    detail.visibility = View.GONE
                    selected == null
                }
                is Entry.Library -> {
                    label.text = entry.picture.name
                    detail.text = details(entry.picture.width, entry.picture.height, entry.picture.bytes).let { detailText ->
                        if (graph.originalGraphicsFolder?.destination() != null) getString(R.string.settings_pictures_saved_library) + " · " + detailText
                        else detailText
                    }
                    selected == entry.picture.id
                }
                is Entry.Folder -> {
                    label.text = entry.picture.name
                    detail.text = details(entry.picture.width, entry.picture.height, entry.picture.bytes)
                    graph.pictures.read().any { it.id == selected && it.name == entry.picture.name && it.bytes == entry.picture.bytes }
                }
            }
            row.isActivated = chosen
            check.visibility = if (chosen) View.VISIBLE else View.GONE
            row.styleAll(theme.roles)
            if (active && entry != Entry.Default) {
                val request = LatestRequest(graph.jobs, JobPriority.PICTURE_SCREENS) { main.post(it) }
                requests[row] = request
                request.load({ stopped ->
                    when (entry) {
                        Entry.Default -> null
                        is Entry.Library -> graph.thumbnails.render(entry.picture.id, width, height, PictureStyle(), stopped)
                        is Entry.Folder -> graph.folderPictures.preview(entry.picture, width, height, Framing(), stopped)
                    }
                }) { bitmap: Bitmap? ->
                    if (requests[row] === request) {
                        requests.remove(row)
                        image.setImageBitmap(bitmap)
                    }
                }
            }
            return row
        }
    }

    companion object {
        private const val EXTRA_LOGO = "header.logo"
        fun logoIntent(context: Context) = Intent(context, TileWallpaperActivity::class.java).putExtra(EXTRA_LOGO, true)
        private const val EXTRA_PACKAGE = "wallpaper.package"
        private const val EXTRA_ACTIVITY = "wallpaper.activity"

        fun intent(context: Context, app: LaunchableApp): Intent =
            Intent(context, TileWallpaperActivity::class.java)
                .putExtra(EXTRA_PACKAGE, app.packageName)
                .putExtra(EXTRA_ACTIVITY, app.activityName)
    }
}
