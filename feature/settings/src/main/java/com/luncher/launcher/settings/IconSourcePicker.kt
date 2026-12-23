package com.luncher.launcher.settings

import android.app.Activity
import android.app.AlertDialog
import android.content.pm.ApplicationInfo
import android.graphics.Bitmap
import android.os.Handler
import android.os.Looper
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.TextView
import com.luncher.domain.apps.DYNAMIC_CALENDAR_ICON
import com.luncher.domain.apps.IconPacks
import com.luncher.domain.apps.calendarSeriesPrefix
import com.luncher.domain.apps.LaunchableApp
import com.luncher.domain.jobs.Jobs
import com.luncher.domain.jobs.JobPriority
import com.luncher.domain.jobs.LatestRequest
import com.luncher.launcher.ui.LuncherAlertDialogBuilder
import com.luncher.launcher.ui.PopupAppearance
import com.luncher.launcher.ui.clockTypeface
import java.util.Locale

/** One source at a time. Catalogs contain names only and the list recycles visible icon rows. */
internal class IconSourcePicker(
    private val activity: Activity,
    private val app: LaunchableApp,
    private val packs: IconPacks<Bitmap>?,
    jobs: Jobs,
    private val isUsed: (String, String) -> Boolean = { _, _ -> false },
    private val selected: (String?, String?) -> Unit,
) {
    private val pm = activity.packageManager
    private val handler = Handler(Looper.getMainLooper())
    private val request = LatestRequest(jobs, JobPriority.PICTURE_SCREENS) { handler.post(it) }
    private var dialog: AlertDialog? = null
    private fun dp(value: Int) = (value * activity.resources.displayMetrics.density).toInt()
    private fun text(id: Int) = activity.getString(id)

    private data class Source(val label: String, val action: () -> Unit)
    private data class Entry(val label: String, val pkg: String, val drawable: String? = null, val snapshot: IconPacks.Saved? = null)

    fun show() {
        close()
        val sources = mutableListOf(
            Source(text(if (app.isFolder) R.string.settings_folder_square_icon else R.string.settings_icon_original)) { selected(null, null) },
            Source(text(R.string.settings_icons_installed)) { showApps(false) },
            Source(text(R.string.settings_icons_system)) { showApps(true) },
            Source(text(R.string.settings_dynamic_calendar)) { showDynamicCalendars() },
        )
        val savedCount = packs?.savedIcons()?.size ?: 0
        if (packs != null) sources += Source(activity.getString(R.string.settings_saved_icons_count, savedCount)) { showSaved() }
        for (pack in packs?.discover().orEmpty()) sources += Source(pack.name) { showPack(pack) }
        dialog = LuncherAlertDialogBuilder(activity).setTitle(R.string.settings_choose_icon)
            .setItems(sources.map { it.label }.toTypedArray()) { _, index -> sources[index].action() }
            .setNegativeButton(android.R.string.cancel, null).show()
    }

    fun close() {
        request.stop()
        dialog?.dismiss()
        dialog = null
    }

    private fun showApps(system: Boolean) {
        val entries = pm.getInstalledApplications(0).filter {
            it.icon != 0 && it.packageName != app.packageName &&
                (it.flags and ApplicationInfo.FLAG_SYSTEM != 0) == system
        }.map { Entry(it.loadLabel(pm).toString(), it.packageName) }
            .sortedBy { it.label.lowercase(Locale.ROOT) }
        showEntries(text(if (system) R.string.settings_icons_system else R.string.settings_icons_installed),
            entries) { entry, image -> image.setImageDrawable(runCatching { pm.getApplicationIcon(entry.pkg) }.getOrNull()) }
    }

    private fun showPack(pack: IconPacks.Pack) {
        close()
        val catalog = packs ?: return
        val loading = LuncherAlertDialogBuilder(activity).setTitle(pack.name)
            .setMessage(R.string.settings_icon_pack_loading).setNegativeButton(android.R.string.cancel, null).show()
        dialog = loading
        loading.setOnDismissListener { request.stop() }
        request.load({ stopped -> catalog.icons(pack, stopped) }) { icons ->
            if (!loading.isShowing || activity.isFinishing || activity.isDestroyed) return@load
            loading.dismiss()
            showEntries(pack.name, icons.map { Entry(it.name, pack.packageName, it.drawable) }) { entry, image ->
                val drawable = entry.drawable
                if (drawable != null) image.setImageBitmap(catalog.thumbnail(pack, IconPacks.Icon(drawable, entry.label), dp(48)))
            }
        }
    }

    private fun showDynamicCalendars() {
        close()
        val catalog = packs
        if (catalog == null) { showCalendarSources(emptyList()); return }
        val loading = LuncherAlertDialogBuilder(activity).setTitle(R.string.settings_dynamic_calendar)
            .setMessage(R.string.settings_calendar_searching).setNegativeButton(android.R.string.cancel, null).show()
        dialog = loading
        loading.setOnDismissListener { request.stop() }
        request.load({ stopped -> catalog.calendars(stopped) }) { series ->
            if (!loading.isShowing || activity.isFinishing || activity.isDestroyed) return@load
            loading.dismiss()
            showCalendarSources(series)
        }
    }

    private fun showCalendarSources(series: List<IconPacks.CalendarSeries>) {
        close()
        val catalog = packs
        val sources = mutableListOf(Source(text(R.string.settings_calendar_builtin)) { selected(DYNAMIC_CALENDAR_ICON, null) })
        if (catalog != null) {
            val saved = catalog.savedIcons().filter { calendarSeriesPrefix(it.drawable) != null }
            val packsById = series.groupBy { it.pack.packageName }
            val ids = (packsById.keys + saved.map { it.packageName }).distinct()
            for (pkg in ids) {
                val available = packsById[pkg].orEmpty()
                val pack = available.firstOrNull()?.pack ?: IconPacks.Pack(pkg, pkg)
                val local = saved.filter { it.packageName == pkg }
                val entries = available.map { item ->
                    val snapshot = local.firstOrNull { it.drawable == item.drawable }
                    Entry(item.name, pkg, item.drawable, snapshot)
                } + local.filter { item -> available.none { it.drawable == item.drawable } }
                    .map { Entry(it.name, pkg, it.drawable, it) }
                sources += Source("${pack.name} (${entries.size})") {
                    showEntries(pack.name, entries) { entry, image ->
                        val icon = entry.drawable ?: return@showEntries
                        val bitmap = entry.snapshot?.let { catalog.savedThumbnail(it, dp(48)) }
                            ?: catalog.thumbnail(pack, IconPacks.Icon(icon, entry.label), dp(48))
                        image.setImageBitmap(bitmap)
                    }
                }
            }
        }
        dialog = LuncherAlertDialogBuilder(activity).setTitle(R.string.settings_dynamic_calendar)
            .setItems(sources.map { it.label }.toTypedArray()) { _, index -> sources[index].action() }
            .setNegativeButton(R.string.settings_icon_sources_back) { _, _ -> show() }.show()
    }

    private fun saveCalendar(entry: Entry) {
        val catalog = packs ?: return
        val marker = entry.drawable ?: return
        close()
        val loading = LuncherAlertDialogBuilder(activity).setTitle(R.string.settings_dynamic_calendar)
            .setMessage(R.string.settings_calendar_saving).setNegativeButton(android.R.string.cancel, null).show()
        dialog = loading
        loading.setOnDismissListener { request.stop() }
        request.load({ stopped -> catalog.saveCalendar(entry.pkg, marker, stopped) }) { saved ->
            if (!loading.isShowing || activity.isFinishing || activity.isDestroyed) return@load
            loading.dismiss()
            if (saved) selected(entry.pkg, marker)
            else {
                android.widget.Toast.makeText(activity, R.string.settings_saved_icon_failed, android.widget.Toast.LENGTH_LONG).show()
                showDynamicCalendars()
            }
        }
    }

    private fun showSaved() {
        val catalog = packs ?: return
        val icons = catalog.savedIcons()
        val size = android.text.format.Formatter.formatFileSize(activity, icons.sumOf { it.bytes })
        showEntries(activity.getString(R.string.settings_saved_icons_size, size),
            icons.map { Entry(it.name + " · " + it.packageName, it.packageName, it.drawable, it) },
            manage = true) { entry, image ->
            entry.snapshot?.let { image.setImageBitmap(catalog.savedThumbnail(it, dp(48))) }
        }
    }

    private fun showEntries(title: String, entries: List<Entry>, manage: Boolean = false, thumbnail: (Entry, ImageView) -> Unit) {
        close()
        val style = PopupAppearance.read(activity)
        val panel = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(8), dp(16), dp(4))
        }
        val search = EditText(activity).apply {
            setSingleLine()
            hint = text(R.string.settings_icon_search)
            inputType = android.text.InputType.TYPE_CLASS_TEXT
            setTextColor(style.foreground)
            setHintTextColor(style.foreground)
        }
        val count = TextView(activity).apply { setTextColor(style.foreground) }
        val list = ListView(activity).apply { id = android.R.id.list; isFocusable = true; dividerHeight = 0 }
        val adapter = object : BaseAdapter() {
            var visible = entries
            override fun getCount() = visible.size
            override fun getItem(position: Int) = visible[position]
            override fun getItemId(position: Int) = position.toLong()
            override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
                val row = (convertView as? LinearLayout) ?: LinearLayout(activity).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(dp(8), dp(5), dp(8), dp(5))
                    minimumHeight = dp(56)
                    addView(ImageView(activity).apply { scaleType = ImageView.ScaleType.FIT_CENTER },
                        LinearLayout.LayoutParams(dp(46), dp(46)))
                    addView(TextView(activity).apply {
                        textSize = 16f
                        maxLines = 1
                        ellipsize = android.text.TextUtils.TruncateAt.END
                        setPadding(dp(12), 0, 0, 0)
                        typeface = clockTypeface(style.font, style.weight)
                        isDuplicateParentStateEnabled = true
                        setTextColor(com.luncher.launcher.ui.stateColors(style.foreground,
                            if (style.foreground == android.graphics.Color.WHITE) android.graphics.Color.BLACK else android.graphics.Color.WHITE))
                    }, LinearLayout.LayoutParams(0, -2, 1f))
                }
                val entry = getItem(position)
                val image = row.getChildAt(0) as ImageView
                image.setImageDrawable(null)
                thumbnail(entry, image)
                (row.getChildAt(1) as TextView).text = entry.label
                PopupAppearance.applyRowSpacing(row, style)
                PopupAppearance.applyFonts(row, style)
                return row
            }
            fun filter(query: String) {
                val needle = query.trim().lowercase(Locale.ROOT)
                visible = if (needle.isEmpty()) entries else entries.filter {
                    it.label.lowercase(Locale.ROOT).contains(needle) ||
                        it.drawable?.lowercase(Locale.ROOT)?.contains(needle) == true
                }
                notifyDataSetChanged()
            }
        }
        list.adapter = adapter
        val highlight = if (style.foreground == android.graphics.Color.WHITE) android.graphics.Color.WHITE else android.graphics.Color.BLACK
        list.selector = android.graphics.drawable.StateListDrawable().apply {
            addState(intArrayOf(android.R.attr.state_focused), com.luncher.launcher.ui.roundRect(highlight, style.corner(activity).coerceAtMost(dp(12).toFloat())))
            addState(intArrayOf(), android.graphics.drawable.ColorDrawable(android.graphics.Color.TRANSPARENT))
        }
        search.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, countChanged: Int) {
                adapter.filter(s.toString())
                count.text = activity.getString(R.string.settings_icon_pack_count, adapter.getCount())
            }
            override fun afterTextChanged(s: Editable?) = Unit
        })
        count.text = if (entries.isEmpty()) text(R.string.settings_icon_pack_empty) else activity.getString(R.string.settings_icon_pack_count, entries.size)
        panel.addView(search, LinearLayout.LayoutParams(-1, -2))
        panel.addView(count, LinearLayout.LayoutParams(-1, -2))
        if (manage) panel.addView(TextView(activity).apply {
            text = activity.getString(R.string.settings_saved_icons_hint)
            setTextColor(style.foreground)
        }, LinearLayout.LayoutParams(-1, -2))
        val height = (activity.resources.displayMetrics.heightPixels * .53f).toInt().coerceAtLeast(dp(100))
        panel.addView(list, LinearLayout.LayoutParams(-1, height))
        val next = LuncherAlertDialogBuilder(activity).setTitle(title).setView(panel)
            .setNegativeButton(R.string.settings_icon_sources_back) { _, _ -> show() }.show()
        dialog = next
        list.setOnItemClickListener { _, _, position, _ ->
            val entry = adapter.getItem(position)
            if (calendarSeriesPrefix(entry.drawable) != null && entry.snapshot == null) {
                next.dismiss()
                saveCalendar(entry)
                return@setOnItemClickListener
            }
            if (entry.drawable != null && entry.snapshot == null && packs?.saveIcon(entry.pkg, entry.drawable) != true) {
                android.widget.Toast.makeText(activity, R.string.settings_saved_icon_failed, android.widget.Toast.LENGTH_LONG).show()
                return@setOnItemClickListener
            }
            next.dismiss()
            selected(entry.pkg, entry.drawable)
        }
        if (manage) list.setOnItemLongClickListener { _, _, position, _ ->
            val icon = adapter.getItem(position).snapshot ?: return@setOnItemLongClickListener true
            if (isUsed(icon.packageName, icon.drawable)) {
                LuncherAlertDialogBuilder(activity).setTitle(R.string.settings_saved_icon_in_use)
                    .setMessage(R.string.settings_saved_icon_in_use_message).setPositiveButton(android.R.string.ok, null).show()
            } else {
                LuncherAlertDialogBuilder(activity).setTitle(R.string.settings_saved_icon_delete)
                    .setMessage(icon.name).setNegativeButton(android.R.string.cancel, null)
                    .setPositiveButton(R.string.settings_saved_icon_delete) { _, _ ->
                        if (!isUsed(icon.packageName, icon.drawable) && packs?.deleteSaved(icon) == true) showSaved()
                    }.show()
            }
            true
        }
        if (entries.isNotEmpty()) list.requestFocus() else search.requestFocus()
    }
}
