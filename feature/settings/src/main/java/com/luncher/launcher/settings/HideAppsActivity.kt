package com.luncher.launcher.settings

import android.app.Activity
import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.ListView
import android.widget.TextView
import com.luncher.domain.apps.AppVisibility
import com.luncher.domain.apps.ArrangedApps
import com.luncher.domain.apps.homeApps
import com.luncher.launcher.ui.ThemedText
import com.luncher.launcher.ui.PopupAppearance
import kotlin.math.roundToInt
import com.luncher.launcher.ui.styleAll
import com.luncher.launcher.ui.stylePanel
import com.luncher.launcher.ui.R as UiR
import java.util.Locale

/**
 * The settings panel's list of every app by name, a side sheet in the panel's place: OK on an app
 * hides it from the home screen, or shows it again; a hidden one has "Hidden". Each app is listed
 * by its real name, the device's, in that order, with the name the user gave it on the home
 * screen below it. Each change is stored at once, and the home screen shows it when it comes
 * back. Where a hidden or shown app goes among the others is the domain's decision
 * ([ArrangedApps.hide], [ArrangedApps.show]).
 */
class HideAppsActivity : Activity() {

    private val installedApps by lazy { graph.installedApps }
    private val arrangements by lazy { graph.appArrangements }
    private val customizations by lazy { graph.appCustomizations }
    private lateinit var arranged: ArrangedApps
    private var rows: List<AppVisibility> = emptyList()
    private var hasRenamedApps = false
    private val adapter = Rows()
    private lateinit var list: ListView
    private val theme by lazy {
        ScreenTheme(graph.appearanceSettings) {
            checkNotNull(window).stylePanel(it)
            list.invalidateViews()
        }
    }

    // Installed, updated or removed while the list shows: in it at once.
    private val showAppChanges: () -> Unit = {
        readApps()
        adapter.notifyDataSetChanged()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.settings_hide_apps_activity)
        placeAsSheet(checkNotNull(window), graph.appearanceSettings.read().topBar)
        list = findViewById(R.id.settings_apps)
        window.stylePanel(theme.roles)
        readApps()
        list.adapter = adapter
        list.setOnItemClickListener { _, _, position, _ -> toggle(rows[position]) }
        list.requestFocus()
    }

    // The apps are watched only while the list shows; back from elsewhere, they're read again. The
    // names the user gave aren't watched: only the home screen renames, which can't while this shows.
    override fun onStart() {
        super.onStart()
        installedApps.addListener(showAppChanges)
        theme.start()
    }

    override fun onRestart() {
        super.onRestart()
        showAppChanges()
    }

    override fun onStop() {
        super.onStop()
        installedApps.removeListener(showAppChanges)
        theme.stop()
    }

    /**
     * The rows for the apps installed now, and why there are none if there aren't, over the list:
     * the list stays, with the focus, for an app installed while it shows (an empty view would
     * take the list away, and its focus with it).
     */
    private fun readApps() {
        arranged = homeApps(installedApps.tvApps(), packageName, arrangements.read(), customizations.read(), Locale.getDefault())
        rows = arranged.byLabel()
        hasRenamedApps = rows.any { it.app.customization.name != null }
        findViewById<View>(R.id.settings_no_apps).visibility = if (rows.isEmpty()) View.VISIBLE else View.GONE
    }

    private fun toggle(row: AppVisibility) {
        arranged = if (row.hidden) arranged.show(row.app) else arranged.hide(row.app)
        arrangements.save(arranged.arrangement)
        rows = arranged.byLabel()   // by name, so every row stays where it was
        adapter.notifyDataSetChanged()
    }

    /** One shared pitch for D-pad scrolling, but never shorter than actual text/indicator content. */
    private fun rowHeight(row: View): Int {
        fun line(id: Int) = row.findViewById<TextView>(id).paint.fontMetricsInt.let { it.bottom - it.top }
        val style = PopupAppearance.read(this)
        val density = resources.displayMetrics.density
        val spacing = (style.rowSpacingDp * density).roundToInt()
        val names = line(R.id.settings_app_label) + if (hasRenamedApps) line(R.id.settings_app_name) else 0
        val margin = (resources.getDimensionPixelSize(R.dimen.settings_app_names_margin) + spacing / 2).coerceAtLeast(0)
        val floor = (PopupAppearance.MIN_ROW_HEIGHT_DP * density).roundToInt()
        val base = resources.getDimensionPixelSize(UiR.dimen.row_height)
        return maxOf(floor, base + spacing, names + 2 * margin, row.findViewById<View>(R.id.settings_app_hidden).minimumHeight)
    }

    /** Draws the rows of [rows], reusing the views of rows scrolled away. */
    private inner class Rows : BaseAdapter() {

        override fun getCount() = rows.size

        override fun getItem(position: Int) = rows[position]

        override fun getItemId(position: Int) = position.toLong()

        override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
            val view = convertView ?: layoutInflater.inflate(R.layout.settings_app_row, parent, false)
            val row = rows[position]
            // The app's real name, as the device has it; below it, the one the user gave it, if any.
            view.findViewById<ThemedText>(R.id.settings_app_label).apply {
                text = row.app.installed.label
                changeRole(if (row.hidden) ThemedText.ON_SURFACE_VARIANT else ThemedText.ON_SURFACE)
            }
            val name = row.app.customization.name
            view.findViewById<ThemedText>(R.id.settings_app_name).apply {
                visibility = if (name != null) View.VISIBLE else View.GONE
                if (name != null) text = getString(R.string.settings_app_renamed, name)
            }
            view.findViewById<View>(R.id.settings_app_hidden).visibility = if (row.hidden) View.VISIBLE else View.GONE
            view.styleAll(PopupAppearance.read(this@HideAppsActivity).roles(theme.roles))
            // Compute after shared font styling; recycled rows get the current density too.
            view.layoutParams.height = rowHeight(view)
            return view
        }
    }
}
