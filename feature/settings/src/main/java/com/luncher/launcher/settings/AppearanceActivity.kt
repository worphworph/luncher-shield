package com.luncher.launcher.settings

import android.app.Activity
import android.app.AlertDialog
import android.graphics.Color
import com.luncher.launcher.ui.homeTileSize
import com.luncher.launcher.ui.screenSize
import android.widget.SeekBar
import com.luncher.domain.appearance.colorRoles
import android.app.Dialog
import android.content.Intent
import android.os.Bundle
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import com.luncher.domain.appearance.Appearance
import com.luncher.domain.appearance.AppearanceContext
import com.luncher.domain.appearance.AppearanceTopic
import com.luncher.domain.appearance.appearanceOptions
import com.luncher.launcher.ui.Badge
import com.luncher.launcher.ui.DialogButton
import com.luncher.launcher.ui.MessageDialog
import com.luncher.launcher.ui.styleScreen
import com.luncher.launcher.ui.R as UiR

/**
 * The editor of the home screen's appearance and Luncher's theme, full-screen: the groups of
 * options of the domain's [appearanceOptions] at the end (the start in a right-to-left language,
 * mirrored like the other panels), in their container, and at the start the title, a preview of
 * the result, and below it Background and Reset to defaults. OK on a group shows its options below
 * it, and hides those of the group that showed; all are hidden at first. Left and Right on an
 * option step through its values, toward the arrow on that side, around from the last to the
 * first; each change is stored at once, the theme's restyling the editor in place, and the home
 * screen shows it when it comes back. An option that changes nothing with the others as they are
 * is dimmed, and the focus passes it by. Reset to defaults asks, Cancel focused, then puts every
 * option back to its default. Back closes it, as any activity.
 *
 * The group edited apart (the background's) is the Background button: it opens its own screen
 * ([BackgroundActivity]), where the picture and its options are saved together; back here, the
 * editor reads the appearance again.
 *
 * Which options there are, in which groups, their values and what a step does are the domain's;
 * what each one is called is decided in OptionLabels.kt, per option.
 */
class AppearanceActivity : Activity() {

    private val settings by lazy { graph.appearanceSettings }
    private val theme by lazy { ScreenTheme(settings) { checkNotNull(window).styleScreen(it) } }

    private lateinit var appearance: Appearance
    private lateinit var preview: AppearancePreviewView
    private val rows = mutableListOf<AppearanceRow>()
    private val groups = mutableListOf<Group>()

    /** The group whose options show; at most one, so the list stays short. */
    private var open: Group? = null

    /** The reset question while it shows. */
    private var dialog: Dialog? = null
    private val adaptive get() = com.luncher.launcher.ui.AdaptiveTheme
    private val paletteRequest by lazy { com.luncher.domain.jobs.LatestRequest(graph.jobs, com.luncher.domain.jobs.JobPriority.PICTURE_PREFETCH) { action -> runOnUiThread { action() } } }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        adaptive.initialize(this)
        setContentView(R.layout.settings_appearance_activity)
        preview = findViewById(R.id.settings_appearance_preview)
        // Its width, or on a narrow screen half of it, so the preview keeps the other half.
        findViewById<View>(R.id.settings_appearance_end).layoutParams.width = minOf(
            resources.getDimensionPixelSize(R.dimen.settings_appearance_options_width),
            resources.displayMetrics.widthPixels / 2,
        )
        val options = findViewById<LinearLayout>(R.id.settings_appearance_options)
        for (group in appearanceOptions().groups) {
            if (group.editedApart) continue   // the Background button
            val header = layoutInflater.inflate(R.layout.settings_appearance_group, options, false)
            options.addView(header)
            val rows = group.options.map { option ->
                val view = layoutInflater.inflate(R.layout.settings_appearance_option, options, false)
                options.addView(view)
                // Nothing here depends on a context: the background's options are edited apart.
                AppearanceRow(option, AppearanceLabels, view, { appearance }, { AppearanceContext.UNKNOWN }, ::change)
            }
            this.rows += rows
            val groupViews = rows.map { it.view }.toMutableList()
            if (group.topic == AppearanceTopic.TOP_BAR) {
                val logo = layoutInflater.inflate(R.layout.settings_appearance_group, options, false)
                logo.findViewById<TextView>(R.id.settings_group_title).setText(R.string.settings_header_logo)
                logo.findViewById<ImageView>(R.id.settings_group_icon).setImageResource(UiR.drawable.icon_palette)
                logo.findViewById<ImageView>(R.id.settings_group_arrow).setImageResource(UiR.drawable.icon_chevron)
                logo.setOnClickListener { editLogo() }
                options.addView(logo)
                groupViews += logo
                val media = layoutInflater.inflate(R.layout.settings_appearance_group, options, false)
                media.findViewById<TextView>(R.id.settings_group_title).setText(R.string.settings_now_playing)
                media.findViewById<ImageView>(R.id.settings_group_icon).setImageResource(UiR.drawable.icon_palette)
                media.findViewById<ImageView>(R.id.settings_group_arrow).setImageResource(UiR.drawable.icon_chevron)
                media.setOnClickListener { editNowPlaying() }
                options.addView(media)
                groupViews += media
                val weather = layoutInflater.inflate(R.layout.settings_appearance_group, options, false)
                weather.findViewById<TextView>(R.id.settings_group_title).setText(R.string.settings_weather)
                weather.findViewById<ImageView>(R.id.settings_group_icon).setImageResource(UiR.drawable.icon_palette)
                weather.findViewById<ImageView>(R.id.settings_group_arrow).setImageResource(UiR.drawable.icon_chevron)
                weather.setOnClickListener { chooseWeather() }
                options.addView(weather)
                groupViews += weather
            }
            if (group.topic == AppearanceTopic.THEME) {
                val custom = layoutInflater.inflate(R.layout.settings_appearance_group, options, false)
                custom.findViewById<TextView>(R.id.settings_group_title).setText(R.string.settings_custom_accent)
                custom.findViewById<ImageView>(R.id.settings_group_icon).setImageResource(UiR.drawable.icon_palette)
                custom.findViewById<ImageView>(R.id.settings_group_arrow).setImageResource(UiR.drawable.icon_chevron)
                custom.setOnClickListener { chooseCustomAccent() }
                options.addView(custom)
                groupViews += custom
                val menus = layoutInflater.inflate(R.layout.settings_appearance_group, options, false)
                menus.findViewById<TextView>(R.id.settings_group_title).setText(R.string.settings_menu_appearance)
                menus.findViewById<ImageView>(R.id.settings_group_icon).setImageResource(UiR.drawable.icon_palette)
                menus.findViewById<ImageView>(R.id.settings_group_arrow).setImageResource(UiR.drawable.icon_chevron)
                menus.setOnClickListener { FolderPopupStyle.edit(this) {
                    window.styleScreen(theme.roles)
                    show()
                } }
                options.addView(menus)
                groupViews += menus
                val adaptiveRow = layoutInflater.inflate(R.layout.settings_appearance_group, options, false)
                adaptiveRow.findViewById<TextView>(R.id.settings_group_title).setText(R.string.settings_adaptive_theme)
                adaptiveRow.findViewById<ImageView>(R.id.settings_group_icon).setImageResource(UiR.drawable.icon_palette)
                adaptiveRow.findViewById<ImageView>(R.id.settings_group_arrow).setImageResource(UiR.drawable.icon_chevron)
                adaptiveRow.setOnClickListener { adaptiveOptions() }
                options.addView(adaptiveRow)
                groupViews += adaptiveRow
            }
            groups += Group(header, group.topic, groupViews)
        }
        findViewById<View>(R.id.settings_appearance_background).setOnClickListener {
            startActivity(Intent(this, BackgroundActivity::class.java))
        }
        findViewById<View>(R.id.settings_appearance_reset).setOnClickListener { confirmReset() }

        appearance = settings.read()
        preview.showWallpapers(graph.wallpaper, graph.pictureImages, graph.jobs)
        window.styleScreen(theme.roles)
        show()
        groups.first().header.requestFocus()
    }

    override fun onStart() {
        super.onStart()
        theme.start()
    }

    // Back from the background editor, which may have saved a new background. In onResume: it can
    // close before this screen was ever stopped.
    override fun onResume() {
        super.onResume()
        val stored = settings.read()
        if (stored != appearance) {
            appearance = stored
            show()
        }
    }

    override fun onRestart() {
        super.onRestart()
        preview.resumeWallpaper()
    }

    override fun onStop() {
        super.onStop()
        theme.stop()
        paletteRequest.stop()
        preview.stopWallpaper()
    }

    override fun onDestroy() {
        super.onDestroy()
        dialog?.dismiss()
    }

    /** Shows [group]'s options, and hides any other group's; or hides [group]'s if they show. */
    private fun toggle(group: Group) {
        open = if (open == group) null else group
        for (each in groups) each.show(open == each)
    }

    /**
     * Asks before putting every option back to its default, Cancel focused, saying whether the
     * home screen loses its picture; nothing to ask while every option is at its default already.
     */
    private fun confirmReset() {
        if (appearance == Appearance()) return
        val text = if (appearance.background.picture != null) R.string.settings_appearance_reset_text_background else R.string.settings_appearance_reset_text
        dialog?.dismiss()
        dialog = MessageDialog(
            this,
            theme.roles,
            getString(R.string.settings_appearance_reset_question),
            getString(text),
            // Cancel first, so a repeated OK doesn't reset.
            listOf(
                DialogButton(getString(R.string.settings_pictures_cancel), DialogButton.Kind.TONAL) {},
                DialogButton(getString(R.string.settings_appearance_reset_confirm), DialogButton.Kind.DANGER, UiR.drawable.icon_reset) { change(Appearance()) },
            ),
            Badge.Kind.DANGER to UiR.drawable.icon_reset,
        ).apply { show() }
    }

    private fun editLogo() {
        val bar = settings.read().topBar
        val options = arrayOf(getString(R.string.settings_header_logo_choose),
            getString(R.string.settings_header_logo_size, bar.logoWidthDp),
            getString(R.string.settings_header_logo_position, bar.logoSide.name.lowercase().replaceFirstChar { it.uppercase() }))
        dialog?.dismiss()
        dialog = com.luncher.launcher.ui.LuncherAlertDialogBuilder(this).setTitle(R.string.settings_header_logo).setItems(options) { _, index ->
            when (index) {
                0 -> startActivity(TileWallpaperActivity.logoIntent(this))
                1 -> {
                    val sizes = (32..480 step 16).toList()
                    dialog = com.luncher.launcher.ui.LuncherAlertDialogBuilder(this).setTitle(R.string.settings_header_logo_width_title)
                        .setSingleChoiceItems(sizes.map { "$it dp" }.toTypedArray(), sizes.indexOf(bar.logoWidthDp)) { d, which ->
                            change(settings.read().let { it.copy(topBar = it.topBar.copy(logoWidthDp = sizes[which])) })
                            d.dismiss()
                        }.setNegativeButton(android.R.string.cancel, null).show()
                }
                2 -> {
                    val positions = com.luncher.domain.appearance.Side.entries
                    dialog = com.luncher.launcher.ui.LuncherAlertDialogBuilder(this).setTitle(R.string.settings_header_logo)
                        .setSingleChoiceItems(arrayOf("Left", "Center", "Right"), positions.indexOf(bar.logoSide)) { d, which ->
                            change(settings.read().let { it.copy(topBar = it.topBar.copy(logoSide = positions[which])) })
                            d.dismiss()
                        }.setNegativeButton(android.R.string.cancel, null).show()
                }
            }
        }.setNegativeButton(android.R.string.cancel, null).show()
    }

    private fun editNowPlaying() {
        fun dp(n: Int) = (n * resources.displayMetrics.density).toInt()
        val content = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(18),dp(8),dp(18),dp(8)) }
        val sample = NowPlayingPreview(this)
        content.addView(sample, LinearLayout.LayoutParams(-1, dp(90)))
        val enable = android.widget.CheckBox(this).apply {
            text = getString(R.string.settings_now_playing_enable)
            isFocusable = true
            isFocusableInTouchMode = true
            isChecked = settings.read().topBar.nowPlaying.enabled
        }
        content.addView(enable)
        fun current() = settings.read().topBar.nowPlaying
        val controls = mutableListOf<View>()
        fun refresh() {
            sample.config = current()
            controls.forEach { it.visibility = if (current().enabled) View.VISIBLE else View.GONE }
        }
        fun save(a: com.luncher.domain.appearance.NowPlayingAppearance) {
            val stored = settings.read()
            change(stored.copy(topBar = stored.topBar.copy(nowPlaying = a.normalized())))
            refresh()
        }
        fun slider(label: Int, value: () -> Int, max: Int, offset: Int, step: Int, update: (Int) -> Unit) {
            val control = com.luncher.launcher.settings.smarthome.compactAppearanceSlider(
                this, getString(label), { "${value()}%" }, max, value()-offset, step
            ) { p, fromUser -> if (fromUser) update(p+offset) }
            content.addView(control.row)
            controls += control.row
        }
        slider(R.string.settings_now_playing_x, { current().x }, 100, 0, 5) { save(current().copy(x=it)) }
        slider(R.string.settings_now_playing_y, { current().y }, 100, 0, 5) { save(current().copy(y=it)) }
        slider(R.string.settings_now_playing_scale, { current().scale }, 75, 75, 5) { save(current().copy(scale=it)) }
        content.addView(TextView(this).apply {
            text = getString(R.string.settings_now_playing_permission)
            textSize = 12f
            maxLines = 3
        })
        enable.setOnCheckedChangeListener { _, checked -> save(current().copy(enabled=checked)) }
        refresh()
        dialog?.dismiss()
        dialog = com.luncher.launcher.ui.LuncherAlertDialogBuilder(this)
            .setTitle(R.string.settings_now_playing)
            .setView(content)
            .setPositiveButton(android.R.string.ok, null)
            .show()
        enable.requestFocus()
    }

    private fun adaptiveOptions() {
        val enabled = adaptive.isEnabled(this)
        val selected = adaptive.source(this)
        val sourceLabel = getString(if (selected == com.luncher.launcher.ui.AdaptiveTheme.Source.WALLPAPER)
            R.string.settings_adaptive_source_wallpaper else R.string.settings_adaptive_source_tile)
        val actions = arrayOf(getString(if (enabled) R.string.settings_adaptive_disable else R.string.settings_adaptive_enable),
            getString(R.string.settings_adaptive_source_value,sourceLabel), getString(R.string.settings_adaptive_generate))
        dialog?.dismiss()
        dialog = com.luncher.launcher.ui.LuncherAlertDialogBuilder(this)
            .setTitle(R.string.settings_adaptive_theme)
            .setItems(actions) { _, which ->
                if (which == 0) {
                    adaptive.setEnabled(this, !enabled)
                    window.styleScreen(theme.roles)
                    show()
                    adaptiveOptions()
                } else if (which == 1) chooseAdaptiveSource() else generatePalettes(force=true)
            }.setNegativeButton(android.R.string.cancel,null).show()
    }

    private fun chooseAdaptiveSource() {
        val values = com.luncher.launcher.ui.AdaptiveTheme.Source.entries
        val choices = arrayOf(getString(R.string.settings_adaptive_source_wallpaper),getString(R.string.settings_adaptive_source_tile))
        dialog?.dismiss()
        dialog = com.luncher.launcher.ui.LuncherAlertDialogBuilder(this)
            .setTitle(R.string.settings_adaptive_source)
            .setSingleChoiceItems(choices,values.indexOf(adaptive.source(this))) { d,which ->
                adaptive.setSource(this,values[which])
                d.dismiss()
                window.styleScreen(theme.roles)
                show()
                adaptiveOptions()
            }.setNegativeButton(android.R.string.cancel,null).show()
    }

    /** Sequential, low-priority generation for the selected source. Shared artwork is sampled once. */
    private fun generatePalettes(force:Boolean=false) {
        data class PaletteJob(val id:com.luncher.domain.pictures.PictureId,val prepare:(()->Boolean)->Boolean)
        val appearance=graph.appearanceSettings.read()
        val sources = if (adaptive.source(this) == com.luncher.launcher.ui.AdaptiveTheme.Source.WALLPAPER) {
            val screen=screenSize()
            val (width,height)=appearance.wallpaperQuality.size(screen.width,screen.height)
            val base=appearance.background
            val artworks=listOfNotNull(base.picture?.let { it to base.style }) +
                graph.appCustomizations.read().values.mapNotNull { customization ->
                    customization.focusWallpaper?.let { it to com.luncher.domain.pictures.PictureStyle(dim=customization.focusWallpaperDim) }
                }
            artworks.distinct().map { (id,style) ->
                val key=adaptive.pictureKey(com.luncher.launcher.ui.AdaptiveTheme.Source.WALLPAPER,id,width,height,style)
                val shown=if(id==base.picture && style==base.style) graph.wallpaper.readyFor(base) else null
                PaletteJob(key) { stopped ->
                    if(shown!=null && adaptive.prepareVisible(this,key,shown,stopped,force)) true
                    else adaptive.prepare(this,id,graph.paletteImages,stopped,width,height,key,style,force)
                }
            }.distinctBy { it.id }
        } else com.luncher.domain.apps.homeApps(graph.installedApps.tvApps(), packageName,
            graph.appArrangements.read(), graph.appCustomizations.read(), java.util.Locale.getDefault())
            .shown.map {
                val size=homeTileSize(appearance.tileGeometry,it.customization.placement)
                com.luncher.launcher.ui.tilePaletteSource(this,it,size.width,size.height)
            }.distinctBy { it.id }.map { source ->
                PaletteJob(source.id) { stopped -> source.prepare(this,graph.paletteImages,graph.paletteAppImages,force=force,stopped=stopped) }
            }
        val missing=if(force) sources else sources.filterNot { adaptive.hasPalette(this,it.id) }
        if (missing.isEmpty()) {
            android.widget.Toast.makeText(this,getString(R.string.settings_adaptive_done,sources.size,sources.size),android.widget.Toast.LENGTH_SHORT).show()
            return
        }
        val progress = com.luncher.launcher.ui.LuncherAlertDialogBuilder(this)
            .setTitle(R.string.settings_adaptive_generate)
            .setMessage(getString(R.string.settings_adaptive_progress,0,missing.size))
            .setNegativeButton(android.R.string.cancel,null).show()
        dialog = progress
        progress.setOnDismissListener {
            paletteRequest.stop()
            adaptive.refreshActive(this)
            window.styleScreen(theme.roles)
            show()
        }
        var succeeded = sources.size - missing.size
        fun next(index:Int) {
            if (!progress.isShowing || isFinishing || isDestroyed) return
            if (index == missing.size) {
                progress.dismiss()
                android.widget.Toast.makeText(this,getString(R.string.settings_adaptive_done,succeeded,sources.size),android.widget.Toast.LENGTH_LONG).show()
                return
            }
            adaptive.retry(missing[index].id)
            paletteRequest.load({ stopped -> missing[index].prepare(stopped) }) { ok ->
                if (ok) succeeded++
                progress.setMessage(getString(R.string.settings_adaptive_progress,index+1,missing.size))
                next(index+1)
            }
        }
        next(0)
    }

    /** Three D-pad adjustable ranges cover all HSV colors; the swatch changes as they move. */
    private fun chooseCustomAccent() {
        val hsv = FloatArray(3)
        Color.colorToHSV(colorRoles(appearance.theme).homeAccent, hsv)
        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val padding = (24 * resources.displayMetrics.density).toInt()
            setPadding(padding, padding, padding, padding)
        }
        val sample = View(this)
        panel.addView(sample, LinearLayout.LayoutParams(-1, (48 * resources.displayMetrics.density).toInt()))
        val hex = TextView(this)
        panel.addView(hex)
        fun redraw() {
            val color = Color.HSVToColor(hsv)
            sample.setBackgroundColor(color)
            hex.text = String.format(java.util.Locale.ROOT, "#%06X", color and 0xFFFFFF)
        }
        val labels = listOf(R.string.settings_accent_hue, R.string.settings_accent_saturation, R.string.settings_accent_brightness)
        for (i in labels.indices) {
            val label = TextView(this)
            label.setText(labels[i])
            panel.addView(label)
            val slider = SeekBar(this)
            slider.max = if (i == 0) 359 else 100
            slider.progress = (if (i == 0) hsv[i] else hsv[i] * 100).toInt()
            slider.keyProgressIncrement = 1
            slider.isFocusable = true
            slider.contentDescription = getString(labels[i])
            slider.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onStartTrackingTouch(seekBar: SeekBar?) = Unit
                override fun onStopTrackingTouch(seekBar: SeekBar?) = Unit
                override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                    hsv[i] = if (i == 0) progress.toFloat() else progress / 100f
                    redraw()
                }
            })
            panel.addView(slider, LinearLayout.LayoutParams(-1,-2))
        }
        redraw()
        dialog?.dismiss()
        dialog = com.luncher.launcher.ui.LuncherAlertDialogBuilder(this).setTitle(R.string.settings_custom_accent).setView(panel)
            .setNegativeButton(android.R.string.cancel, null)
            .setNeutralButton(R.string.settings_accent_preset) { _, _ ->
                change(appearance.copy(theme = appearance.theme.copy(customAccent = null)))
            }
            .setPositiveButton(android.R.string.ok) { _, _ ->
                change(appearance.copy(theme = appearance.theme.copy(customAccent = Color.HSVToColor(hsv))))
            }.create().also { it.show() }
    }

    private fun change(appearance: Appearance) {
        if (appearance == this.appearance) return
        this.appearance = appearance
        settings.write(appearance)
        show()
    }

    private fun show() {
        for (row in rows) row.show()
        preview.appearance = adaptive.color()?.let { appearance.copy(theme = appearance.theme.copy(customAccent = it)) } ?: appearance
    }

    /** A group's entry, which shows or hides its options' [rows] below it. Hidden at first. */
    private inner class Group(val header: View, topic: AppearanceTopic, private val rows: List<View>) {

        private val arrow = header.findViewById<ImageView>(R.id.settings_group_arrow)

        init {
            header.findViewById<TextView>(R.id.settings_group_title).setText(topicTitle(topic))
            header.findViewById<ImageView>(R.id.settings_group_icon).setImageResource(topicIcon(topic))
            header.setOnClickListener { toggle(this) }
            show(false)
        }

        fun show(open: Boolean) {
            for (row in rows) row.visibility = if (open) View.VISIBLE else View.GONE
            // Down at the options to show, up while they show.
            arrow.setImageResource(if (open) UiR.drawable.icon_caret_up else UiR.drawable.icon_caret_down)
        }
    }
}
