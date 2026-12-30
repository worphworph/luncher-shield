package com.luncher.launcher.settings

import android.app.Activity
import android.app.AlertDialog
import android.content.ActivityNotFoundException
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import com.luncher.domain.appearance.WallpaperQuality
import com.luncher.domain.appearance.BannerQuality
import com.luncher.domain.apps.homeApps
import com.luncher.launcher.ui.homeTileSize
import com.luncher.domain.jobs.LatestRequest
import com.luncher.domain.jobs.JobPriority
import com.luncher.launcher.ui.screenSize
import android.provider.Settings
import android.view.View
import android.widget.ImageView
import android.widget.EditText
import com.luncher.domain.apps.LayoutProfile
import com.luncher.domain.apps.LayoutTile
import java.io.ByteArrayOutputStream
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import com.luncher.domain.settings.SettingsEntry
import com.luncher.domain.settings.settingsMenu
import com.luncher.launcher.ui.stylePanel
import com.luncher.domain.appearance.ColorRoles
import com.luncher.launcher.ui.R as UiR

/**
 * The settings panel: a side sheet over the home screen ([placeAsSheet]) that lists the entries of
 * [settingsMenu], each with its icon, its name, and where it goes. Back closes it, as any
 * activity, and the home screen's focus is where it was.
 *
 * What an entry shows and does is decided here, per kind of entry, in [label], [icon] and [open];
 * which entries exist and in which order is the domain's decision.
 */
class SettingsActivity : Activity() {

    private val main = Handler(Looper.getMainLooper())
    private val optimizing by lazy { LatestRequest(graph.jobs, JobPriority.PICTURE_LIBRARY) { main.post(it) } }
    private var optimizeDialog: AlertDialog? = null
    private val layoutFolder by lazy { LayoutFolder(this) }
    private var bannerListener: (() -> Unit)? = null
    private lateinit var panel: View
    private lateinit var entries: LinearLayout
    private var rdFooter: RealDebridFooter? = null
    private var rebootClient:DeviceShizukuClient?=null
    private var rebootWorker:Thread?=null
    private val theme by lazy { ScreenTheme(graph.appearanceSettings) { styleMenu(it) } }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.settings_activity)
        panel = findViewById(R.id.settings_panel)
        placeAsSheet(panel, graph.appearanceSettings.read().topBar, wrapContent = true)
        // Only this menu loses the right 24dp icon + 16dp gap; preserve its label width.
        panel.layoutParams = panel.layoutParams.apply {
            width = minOf(width, resources.getDimensionPixelSize(R.dimen.settings_menu_sheet_width))
        }
        entries = findViewById(R.id.settings_entries)
        show(settingsMenu())
        rdFooter = graph.realDebrid?.let { RealDebridFooter(this, it) }
        styleMenu(theme.roles)
        entries.getChildAt(0)?.requestFocus()
        consumeControlCenterRoute(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        consumeControlCenterRoute(intent)
    }

    // SettingsActivity is not exported; the combined overlay can reuse only these existing
    // actions. Ordinary settings launches have no extra and remain completely unchanged.
    private fun consumeControlCenterRoute(intent:Intent) {
        val route=intent.getStringExtra(CONTROL_CENTER_ENTRY) ?: return
        intent.removeExtra(CONTROL_CENTER_ENTRY)
        val entry=when(route) {
            "RESTART_SHIELD"->SettingsEntry.RestartShield
            "FIND_REMOTE"->SettingsEntry.FindRemote
            "FOLDERS"->SettingsEntry.Folders
            "LAYOUTS"->SettingsEntry.Layouts
            "GRAPHICS"->SettingsEntry.OptimizeWallpapers
            else->null
        } ?: return
        entries.post { if(!isFinishing && !isDestroyed) open(entry) }
    }



    override fun onStart() {
        super.onStart()
        theme.start()
        rdFooter?.start()
    }

    override fun onStop() {
        super.onStop()
        rdFooter?.stop()
        rebootWorker?.interrupt(); rebootWorker=null
        rebootClient?.stop(); rebootClient=null
        optimizing.stop()
        bannerListener?.let(graph.preparedTileImages::removeListener)
        bannerListener = null
        optimizeDialog?.dismiss()
        optimizeDialog = null
        theme.stop()
    }

    private fun styleMenu(roles: ColorRoles) {
        panel.stylePanel(roles)
    }

    override fun onResume() {
        super.onResume()
        if (::panel.isInitialized) styleMenu(theme.roles)
    }

    private fun show(menu: List<SettingsEntry>) {
        for (entry in menu) {
            val view = layoutInflater.inflate(R.layout.settings_entry, entries, false)
            view.findViewById<TextView>(R.id.settings_entry_title).setText(label(entry))
            view.findViewById<ImageView>(R.id.settings_entry_icon).setImageResource(icon(entry))
            view.findViewById<ImageView>(R.id.settings_entry_end).setImageResource(end(entry))
            view.setOnClickListener { open(entry) }
            // The account status is part of the scroll, always after every normal menu entry.
            entries.addView(view, entries.indexOfChild(findViewById<View>(R.id.settings_rd_footer)))
        }
    }

    private fun label(entry: SettingsEntry): Int = when (entry) {
        SettingsEntry.HideApps -> R.string.settings_hide_apps
        SettingsEntry.Appearance -> R.string.settings_appearance
        SettingsEntry.Vpn -> R.string.settings_vpn
        SettingsEntry.Notifications -> R.string.settings_notification_filters
        SettingsEntry.DeviceStatus -> R.string.settings_device_status
        SettingsEntry.SmartHome -> R.string.settings_smart_home
        SettingsEntry.RestartShield -> R.string.settings_restart_shield
        SettingsEntry.FindRemote -> R.string.settings_find_remote
        SettingsEntry.Layouts -> R.string.settings_layouts
        SettingsEntry.Folders -> R.string.settings_create_folder
        SettingsEntry.OptimizeWallpapers -> R.string.settings_graphics_optimization
        SettingsEntry.SystemSettings -> R.string.settings_system
    }

    private fun icon(entry: SettingsEntry): Int = when (entry) {
        SettingsEntry.HideApps -> UiR.drawable.icon_eye_off
        SettingsEntry.Appearance -> UiR.drawable.icon_palette
        SettingsEntry.Vpn -> UiR.drawable.icon_tv
        SettingsEntry.Notifications -> UiR.drawable.icon_notification_envelope
        SettingsEntry.DeviceStatus -> UiR.drawable.icon_tv
        SettingsEntry.SmartHome -> R.drawable.smart_home_lightbulb
        SettingsEntry.RestartShield -> R.drawable.settings_restart
        SettingsEntry.FindRemote -> R.drawable.settings_remote
        SettingsEntry.Layouts -> UiR.drawable.icon_folder
        SettingsEntry.Folders -> UiR.drawable.icon_folder
        SettingsEntry.OptimizeWallpapers -> UiR.drawable.icon_image
        SettingsEntry.SystemSettings -> UiR.drawable.icon_tv
    }

    /** At the entry's end: a screen of Luncher's, or another app. */
    private fun end(entry: SettingsEntry): Int = when (entry) {
        SettingsEntry.HideApps, SettingsEntry.Appearance, SettingsEntry.Vpn, SettingsEntry.Layouts, SettingsEntry.Folders, SettingsEntry.OptimizeWallpapers, SettingsEntry.Notifications, SettingsEntry.DeviceStatus, SettingsEntry.SmartHome -> UiR.drawable.icon_chevron
        SettingsEntry.SystemSettings, SettingsEntry.RestartShield, SettingsEntry.FindRemote -> UiR.drawable.icon_open
    }

    private fun open(entry: SettingsEntry) = when (entry) {
        SettingsEntry.HideApps -> openOwnPanel(Intent(this, HideAppsActivity::class.java))
        SettingsEntry.Appearance -> openOwnPanel(Intent(this, AppearanceActivity::class.java))
        SettingsEntry.Vpn -> VpnShortcutEditor.show(this)
        SettingsEntry.Notifications -> NotificationFilterEditor.show(this)
        SettingsEntry.DeviceStatus -> openOwnPanel(Intent(this, DeviceStatusActivity::class.java))
        SettingsEntry.SmartHome -> openOwnPanel(Intent(this, com.luncher.launcher.settings.smarthome.SmartHomeSettingsActivity::class.java))
        SettingsEntry.RestartShield -> askRestartShield()
        SettingsEntry.FindRemote -> findRemote()
        SettingsEntry.Layouts -> showLayouts()
        SettingsEntry.Folders -> showFolders()
        SettingsEntry.OptimizeWallpapers -> graphicsOptimization()
        SettingsEntry.SystemSettings -> openSystemSettings()
    }

    private fun askRestartShield() {
        if(!android.os.Build.MANUFACTURER.equals("NVIDIA",ignoreCase=true) || android.os.Build.VERSION.SDK_INT<26) {
            Toast.makeText(this,"Restart is unavailable on this device. Use Android system settings.",Toast.LENGTH_LONG).show()
            return
        }
        val client=rebootClient ?: DeviceShizukuClient(this) {
            Toast.makeText(this,"Shizuku status changed. Select Restart Shield again.",Toast.LENGTH_SHORT).show()
        }.also { rebootClient=it; it.start() }
        when(client.status()) {
            DeviceShizukuClient.Status.AUTHORIZED -> com.luncher.launcher.ui.LuncherAlertDialogBuilder(this)
                .setTitle("Restart Shield?")
                .setMessage("This restarts the whole device, closes apps and interrupts playback and connections.")
                .setNegativeButton(android.R.string.cancel,null)
                .setPositiveButton("Restart") { _,_ ->
                    if(rebootWorker?.isAlive==true) return@setPositiveButton
                    if(client.status()!=DeviceShizukuClient.Status.AUTHORIZED) {
                        Toast.makeText(this,"Shizuku is no longer authorized.",Toast.LENGTH_LONG).show()
                        return@setPositiveButton
                    }
                    rebootWorker=Thread {
                        val result=client.rebootShield()
                        main.post {
                            if(!isFinishing && !isDestroyed) Toast.makeText(this,
                                if(result==true) "Restart request accepted. Waiting for Android."
                                else "Restart could not be confirmed. Check the device before retrying.",Toast.LENGTH_LONG).show()
                        }
                    }.apply { isDaemon=true; start() }
                }.show()
            DeviceShizukuClient.Status.NEED_PERMISSION -> com.luncher.launcher.ui.LuncherAlertDialogBuilder(this)
                .setTitle("Authorize Shizuku").setMessage("Allow Luncher to request a device restart. No restart is sent until you confirm it separately.")
                .setNegativeButton(android.R.string.cancel,null)
                .setPositiveButton("Authorize") { _,_ -> if(!client.requestPermission()) Toast.makeText(this,"Authorization unavailable. Open Shizuku manager.",Toast.LENGTH_LONG).show() }.show()
            else -> com.luncher.launcher.ui.LuncherAlertDialogBuilder(this)
                .setTitle("Restart unavailable").setMessage("Start and authorize Shizuku first, or use Android system settings.")
                .setNegativeButton(android.R.string.cancel,null)
                .setPositiveButton("System settings") { _,_ -> openSystemSettings() }.show()
        }
    }

    private fun findRemote() {
        if(launchRemoteLocator(this)) return
        Toast.makeText(this,"Open Remotes & Accessories → SHIELD Accessories → SHIELD remote → Find this remote.",Toast.LENGTH_LONG).show()
        openSystemSettings()
    }

    private fun assignedWallpapers(): List<com.luncher.domain.pictures.Picture> {
        val appearance = graph.appearanceSettings.read()
        val ids = graph.appCustomizations.read().values.mapNotNull { it.focusWallpaper }.toSet() + listOfNotNull(appearance.background.picture)
        return graph.pictures.read().filter { it.id in ids }
    }

    private fun bannerLabel(quality: BannerQuality): String = "${quality.percent}% " + getString(when (quality) {
        BannerQuality.FULL -> R.string.settings_banner_full
        BannerQuality.BALANCED -> R.string.settings_banner_balanced
        BannerQuality.ECONOMY -> R.string.settings_banner_economy
        BannerQuality.MINIMUM -> R.string.settings_banner_minimum
    })

    private fun graphicsOptimization() {
        optimizeDialog?.dismiss()
        optimizeDialog = com.luncher.launcher.ui.LuncherAlertDialogBuilder(this)
            .setTitle(R.string.settings_graphics_optimization)
            .setItems(arrayOf(getString(R.string.settings_graphics_wallpapers),
                getString(R.string.settings_graphics_banners), getString(R.string.settings_originals_backup))) { _, choice ->
                optimizeDialog = null
                when (choice) {
                    0 -> graphicsGroup(false)
                    1 -> graphicsGroup(true)
                    2 -> showOriginalsBackup()
                }
            }.setNegativeButton(android.R.string.cancel, null).show()
    }

    private fun graphicsGroup(banners: Boolean) {
        optimizeDialog?.dismiss()
        val appearance = graph.appearanceSettings.read()
        val actions = if (banners) arrayOf(
            getString(R.string.settings_banner_quality, bannerLabel(appearance.bannerQuality)),
            getString(R.string.settings_rebuild_banners), getString(R.string.settings_banner_details),
            getString(R.string.settings_clear_banners)
        ) else arrayOf(
            getString(R.string.settings_wallpaper_quality, qualityLabel(appearance.wallpaperQuality)),
            getString(R.string.settings_rebuild_wallpapers), getString(R.string.settings_wallpaper_details),
            getString(R.string.settings_optimize_clear_all)
        )
        optimizeDialog = com.luncher.launcher.ui.LuncherAlertDialogBuilder(this)
            .setTitle(if (banners) R.string.settings_graphics_banners else R.string.settings_graphics_wallpapers)
            .setItems(actions) { _, index ->
                optimizeDialog = null
                if (banners) when (index) {
                    0 -> chooseBannerQuality()
                    1 -> rebuildBanners(appearance.bannerQuality)
                    2 -> bannerDetails()
                    3 -> clearBanners()
                    else -> Unit
                } else when (index) {
                    0 -> chooseWallpaperQuality()
                    1 -> prepareWallpapers(appearance.wallpaperQuality, assignedWallpapers(), clearAll = true)
                    2 -> optimizeWallpapers()
                    3 -> clearWallpaperCopies(null)
                    else -> Unit
                }
            }.setNegativeButton(android.R.string.cancel) { _, _ -> graphicsOptimization() }.show()
    }

    private fun bannerDrawings(quality: BannerQuality): Map<com.luncher.domain.apps.LaunchableApp, com.luncher.domain.apps.TileDrawing> {
        val geometry = graph.appearanceSettings.read().tileGeometry
        val arranged = homeApps(graph.installedApps.tvApps(), packageName, graph.appArrangements.read(), graph.appCustomizations.read(), java.util.Locale.getDefault())
        return arranged.tileDrawings(quality) { homeTileSize(geometry, it.customization.placement) }
    }

    private fun chooseBannerQuality() {
        val options = BannerQuality.entries
        optimizeDialog = com.luncher.launcher.ui.LuncherAlertDialogBuilder(this).setTitle(R.string.settings_banner_details)
            .setSingleChoiceItems(options.map(::bannerLabel).toTypedArray(), options.indexOf(graph.appearanceSettings.read().bannerQuality)) { dialog, index ->
                dialog.dismiss()
                rebuildBanners(options[index])
            }.setNegativeButton(android.R.string.cancel) { _, _ -> graphicsOptimization() }.show()
    }

    private fun rebuildBanners(quality: BannerQuality) {
        val progress = com.luncher.launcher.ui.LuncherAlertDialogBuilder(this).setTitle(R.string.settings_banner_details)
            .setMessage(R.string.settings_rebuild_banners).setCancelable(false).show()
        optimizeDialog = progress
        graph.preparedTileImages.clearPrepared {
            val appearance = graph.appearanceSettings.read()
            graph.appearanceSettings.write(appearance.copy(bannerQuality = quality))
            val drawings = bannerDrawings(quality)
            val coordinator = graph.preparedTileImages
            coordinator.prepare(drawings)
            if (optimizeDialog !== progress) return@clearPrepared
            fun finishWhenReady() {
                if (optimizeDialog !== progress) return
                val active = drawings.keys.count(coordinator::preparing)
                if (active > 0) {
                    progress.setMessage(getString(R.string.settings_optimize_progress, (drawings.size - active + 1).coerceAtMost(drawings.size), drawings.size))
                    return
                }
                bannerListener?.let(coordinator::removeListener)
                bannerListener = null
                progress.dismiss()
                optimizeDialog = null
                val ready = drawings.count { (app,drawing) -> graph.preparedTiles.whyPrepare(app,drawing) == null }
                Toast.makeText(this, getString(R.string.settings_optimize_done, ready, drawings.size), Toast.LENGTH_LONG).show()
                graphicsOptimization()
            }
            bannerListener?.let(coordinator::removeListener)
            bannerListener = ::finishWhenReady
            coordinator.addListener(checkNotNull(bannerListener))
            finishWhenReady()
        }
    }

    private fun clearBanners() {
        optimizeDialog = com.luncher.launcher.ui.LuncherAlertDialogBuilder(this).setTitle(R.string.settings_clear_banners)
            .setMessage(R.string.settings_optimize_clear_confirm)
            .setNegativeButton(android.R.string.cancel) { _, _ -> graphicsOptimization() }
            .setPositiveButton(android.R.string.ok) { _, _ ->
                graph.preparedTileImages.clearPrepared {
                    if (!isFinishing && !isDestroyed) graphicsOptimization()
                }
            }.show()
    }

    private fun bannerDetails() {
        val quality = graph.appearanceSettings.read().bannerQuality
        val drawings = bannerDrawings(quality).entries.toList()
        val pics = graph.pictures.read().associateBy { it.id }
        val names = graph.installedApps.tvApps().associate { it.launchable to it.label }
        fun status(entry: Map.Entry<com.luncher.domain.apps.LaunchableApp, com.luncher.domain.apps.TileDrawing>): String {
            val d = entry.value
            return if (graph.preparedTiles.whyPrepare(entry.key, d) == null) "${d.renderSize.width} × ${d.renderSize.height} px"
            else getString(R.string.settings_optimize_not_cached)
        }
        val labels = drawings.map { entry -> "${names[entry.key] ?: entry.key.packageName} · ${status(entry)}" }
        optimizeDialog = com.luncher.launcher.ui.LuncherAlertDialogBuilder(this).setTitle(R.string.settings_banner_details).setItems(labels.toTypedArray()) { _, index ->
            val entry = drawings[index]
            val d = entry.value
            val picture = pics[d.picture]
            val message = listOfNotNull(picture?.name, picture?.let { getString(R.string.settings_optimize_original, "${it.width} × ${it.height} px") },
                getString(R.string.settings_banner_display_size, "${d.size.width} × ${d.size.height} px"),
                getString(R.string.settings_optimize_copy, status(entry)),
                getString(R.string.settings_bitmap_ram, formatMiB(d.renderSize.width.toLong() * d.renderSize.height * 4))
            ).joinToString("\n\n")
            optimizeDialog = com.luncher.launcher.ui.LuncherAlertDialogBuilder(this).setTitle(names[entry.key] ?: entry.key.packageName).setMessage(message)
                .setPositiveButton(android.R.string.ok) { _, _ -> bannerDetails() }.show()
        }.setNegativeButton(android.R.string.cancel) { _, _ -> graphicsOptimization() }.show()
    }

    private fun formatMiB(bytes: Long) = String.format(java.util.Locale.ROOT, "%.1f MiB", bytes / (1024.0 * 1024))

    /** Manage disk copies separately from original library images and tile banners. */
    private fun optimizeWallpapers() {
        val images = graph.wallpaperOptimizer ?: return
        val appearance = graph.appearanceSettings.read()
        val quality = appearance.wallpaperQuality
        val screen = screenSize()
        val (width, height) = quality.size(screen.width, screen.height)
        val used = graph.appCustomizations.read().values.mapNotNull { it.focusWallpaper }.toSet() +
            listOfNotNull(appearance.background.picture)
        val pictures = graph.pictures.read().sortedWith(compareByDescending<com.luncher.domain.pictures.Picture> { it.id in used }.thenBy { it.name.lowercase() })
        optimizeDialog?.dismiss()
        val waiting = com.luncher.launcher.ui.LuncherAlertDialogBuilder(this).setTitle(R.string.settings_optimize_wallpapers)
            .setMessage(R.string.settings_optimize_reading).setNegativeButton(android.R.string.cancel) { _, _ -> optimizing.stop(); optimizeDialog = null }.show()
        optimizeDialog = waiting
        optimizing.load({ stopped ->
            pictures.map { picture -> if (stopped()) null else images.copyInfo(picture.id, width, height) }
        }) { copies ->
            if (optimizeDialog !== waiting) return@load
            waiting.dismiss()
            val entries = pictures.zip(copies).map { (picture, copy) ->
                val name = picture.name.take(44)
                val prepared = if (copy == null) getString(R.string.settings_optimize_not_cached) else "${copy.width} × ${copy.height} px"
                "$name\n${picture.width} × ${picture.height} → $prepared"
            }
            optimizeDialog = com.luncher.launcher.ui.LuncherAlertDialogBuilder(this).setTitle(R.string.settings_wallpaper_details)
                .setItems(entries.toTypedArray()) { _, index ->
                    val picture = pictures[index]
                    val copy = copies[index]
                    val message = listOf(
                        getString(R.string.settings_optimize_original, "${picture.width} × ${picture.height} px, ${formatMiB(picture.bytes)}"),
                        getString(R.string.settings_optimize_copy, if (copy == null) getString(R.string.settings_optimize_not_cached) else "${copy.width} × ${copy.height} px, ${formatMiB(copy.bytes)}"),
                        getString(R.string.settings_bitmap_ram, if (copy == null) "—" else formatMiB(copy.width.toLong() * copy.height * 4))
                    ).joinToString("\n\n")
                    optimizeDialog = com.luncher.launcher.ui.LuncherAlertDialogBuilder(this).setTitle(picture.name).setMessage(message)
                        .setNegativeButton(android.R.string.cancel) { _, _ -> optimizeWallpapers() }
                        .setNeutralButton(R.string.settings_optimize_clear_one) { _, _ -> clearWallpaperCopies(picture.id) }
                        .setPositiveButton(R.string.settings_optimize_prepare_one) { _, _ -> prepareWallpapers(quality, listOf(picture)) }.show()
                }.setNegativeButton(android.R.string.cancel) { _, _ -> graphicsOptimization() }.show()
        }
    }

    private fun qualityLabel(quality: WallpaperQuality): String = getString(when (quality) {
        WallpaperQuality.FULL_HD -> R.string.settings_optimize_full_hd
        WallpaperQuality.HD -> R.string.settings_optimize_hd
        WallpaperQuality.SD -> R.string.settings_optimize_sd
        WallpaperQuality.QHD -> R.string.settings_optimize_qhd
        WallpaperQuality.NATIVE -> R.string.settings_optimize_native
    })

    private fun chooseWallpaperQuality() {
        val options = listOf(WallpaperQuality.NATIVE, WallpaperQuality.QHD, WallpaperQuality.FULL_HD, WallpaperQuality.HD, WallpaperQuality.SD)
        val current = graph.appearanceSettings.read().wallpaperQuality
        optimizeDialog = com.luncher.launcher.ui.LuncherAlertDialogBuilder(this).setTitle(R.string.settings_optimize_wallpapers)
            .setSingleChoiceItems(options.map(::qualityLabel).toTypedArray(), options.indexOf(current)) { dialog, index ->
                dialog.dismiss()
                graph.appearanceSettings.write(graph.appearanceSettings.read().copy(wallpaperQuality = options[index]))
                val appearance = graph.appearanceSettings.read()
                val used = graph.appCustomizations.read().values.mapNotNull { it.focusWallpaper }.toSet() + listOfNotNull(appearance.background.picture)
                prepareWallpapers(options[index], graph.pictures.read().filter { it.id in used }, clearAll = true)
            }.setNegativeButton(android.R.string.cancel) { _, _ -> optimizeWallpapers() }.show()
    }

    private fun clearWallpaperCopies(picture: com.luncher.domain.pictures.PictureId?) {
        val images = graph.wallpaperOptimizer ?: return
        optimizeDialog = com.luncher.launcher.ui.LuncherAlertDialogBuilder(this).setTitle(if (picture == null) R.string.settings_optimize_clear_all else R.string.settings_optimize_clear_one)
            .setMessage(R.string.settings_optimize_clear_confirm)
            .setNegativeButton(android.R.string.cancel) { _, _ -> optimizeWallpapers() }
            .setPositiveButton(android.R.string.ok) { _, _ ->
                if (picture == null || graph.appearanceSettings.read().background.picture == picture) graph.wallpaper.clearPreparedCopy()
                optimizing.load({ if (!it()) images.clearCopies(picture) }) { optimizeWallpapers() }
            }.show()
    }

    private fun prepareWallpapers(quality: WallpaperQuality, pictures: List<com.luncher.domain.pictures.Picture>, clearAll: Boolean = false) {
        val images = graph.wallpaperOptimizer ?: return
        if (pictures.isEmpty()) {
            Toast.makeText(this, R.string.settings_optimize_empty, Toast.LENGTH_SHORT).show()
            optimizeWallpapers()
            return
        }
        val screen = screenSize()
        val (width,height) = quality.size(screen.width,screen.height)
        val background = graph.appearanceSettings.read().background
        if (clearAll || pictures.any { it.id == background.picture }) graph.wallpaper.rebuild(background, width, height)
        var index = 0
        var succeeded = 0
        val dialog = com.luncher.launcher.ui.LuncherAlertDialogBuilder(this).setTitle(R.string.settings_optimize_wallpapers)
            .setMessage(getString(R.string.settings_optimize_progress, 1, pictures.size))
            .setCancelable(false)
            .setNegativeButton(android.R.string.cancel) { _, _ -> optimizing.stop(); optimizeDialog = null; optimizeWallpapers() }.show()
        optimizeDialog = dialog
        fun next() {
            if (optimizeDialog !== dialog) return
            if (index == pictures.size) {
                optimizeDialog = null
                dialog.dismiss()
                Toast.makeText(this, getString(R.string.settings_optimize_done, succeeded, pictures.size), Toast.LENGTH_LONG).show()
                optimizeWallpapers()
                return
            }
            dialog.setMessage(getString(R.string.settings_optimize_progress, index + 1, pictures.size))
            val picture = pictures[index]
            optimizing.load({ stopped -> if (!stopped()) { images.clearCopies(picture.id); images.prepare(picture.id, width, height, stopped) } else false }) { ok ->
                if (ok) succeeded++
                index++
                next()
            }
        }
        if (clearAll) optimizing.load({ stopped -> if (!stopped()) images.clearCopies() }) { next() } else next()
    }

    private fun showFolders() = createFolder()

    private fun createFolder() {
        val name = EditText(this).apply { setSingleLine(true); setText(getString(R.string.settings_default_folder)) }
        val square = android.widget.CheckBox(this).apply { setText(R.string.settings_folder_square_icon); isFocusable = true }
        val controls = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val padding = (16 * resources.displayMetrics.density).toInt()
            setPadding(padding, 0, padding, 0)
            addView(name, LinearLayout.LayoutParams(-1, -2))
            addView(square, LinearLayout.LayoutParams(-1, -2))
        }
        com.luncher.launcher.ui.LuncherAlertDialogBuilder(this).setTitle(R.string.settings_create_folder).setView(controls)
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(android.R.string.ok) { _, _ ->
                val id = com.luncher.domain.apps.LaunchableApp.folder(java.util.UUID.randomUUID().toString())
                val label = name.text.toString().trim().take(100).ifBlank { getString(R.string.settings_default_folder) }
                val image = if (square.isChecked) com.luncher.domain.apps.TileImage(null, useAppIcon = true) else null
                graph.appCustomizations.save(graph.appCustomizations.read() + (id to com.luncher.domain.apps.AppCustomization(name = label, image = image)))
                if (square.isChecked) startActivity(TileBannerActivity.intent(this, id))
                Toast.makeText(this, R.string.settings_folder_created, Toast.LENGTH_SHORT).show()
            }.show()
    }


    private fun currentLayout(): LayoutProfile {
        val geometry = graph.appearanceSettings.read().tileGeometry
        return LayoutProfile(graph.appArrangements.read(), graph.appCustomizations.read().mapValues { (_, c) ->
            LayoutTile(c.name, c.placement, c.groupMembers, c.focusWallpaper, c.focusWallpaperDim)
        }, geometry.gapDp, geometry.horizontalAlignment, geometry.appName)
    }

    /** Saves a previous copy before restoring/importing; images already in the library are kept. */
    private fun applyLayout(profile: LayoutProfile) {
        com.luncher.launcher.ui.LuncherAlertDialogBuilder(this).setTitle(R.string.settings_layout_apply)
            .setMessage(R.string.settings_layout_confirm)
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(android.R.string.ok) { _, _ ->
                graph.layoutProfiles.save("Previous " + System.currentTimeMillis(), currentLayout())
                graph.appCustomizations.save(profile.applyTo(graph.appCustomizations.read()))
                graph.appArrangements.save(profile.arrangement)
                val appearance = graph.appearanceSettings.read()
                graph.appearanceSettings.write(appearance.copy(tileGeometry = appearance.tileGeometry.copy(
                    gapDp = profile.gapDp, horizontalAlignment = profile.alignment, appName = profile.appName)))
                Toast.makeText(this, R.string.settings_layout_applied, Toast.LENGTH_SHORT).show()
            }.show()
    }

    private fun showLayouts() {
        val actions = intArrayOf(R.string.settings_layout_save,R.string.settings_layout_load,R.string.settings_layout_import_scl,R.string.settings_layout_export,R.string.settings_layout_import,R.string.settings_layout_folder)
        com.luncher.launcher.ui.LuncherAlertDialogBuilder(this).setTitle(R.string.settings_layouts)
            .setItems(actions.map { getString(it) }.toTypedArray()) { _, choice ->
                when (choice) {
                    0 -> saveLayout()
                    1 -> loadLayout()
                    2 -> openLayoutFile(IMPORT_SCL)
                    3 -> exportLayout()
                    4 -> openLayoutFile(IMPORT_PROFILE)
                    5 -> chooseLayoutFolder()
                }
            }.setNegativeButton(android.R.string.cancel, null).show()
    }

    private fun saveLayout() {
        val name = EditText(this).apply { setSingleLine(true); setText("Layout " + (graph.layoutProfiles.names().size + 1)) }
        com.luncher.launcher.ui.LuncherAlertDialogBuilder(this).setTitle(R.string.settings_layout_save).setView(name)
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(android.R.string.ok) { _, _ ->
                val value = name.text.toString().trim().take(100)
                if (value.isNotBlank()) {
                    if (value in graph.layoutProfiles.names()) {
                        com.luncher.launcher.ui.LuncherAlertDialogBuilder(this).setMessage(R.string.settings_layout_overwrite)
                            .setNegativeButton(android.R.string.cancel, null)
                            .setPositiveButton(android.R.string.ok) { _, _ -> saveNamedLayout(value) }.show()
                    } else saveNamedLayout(value)
                }
            }.show()
    }

    private fun saveNamedLayout(name: String) {
        val profile = currentLayout()
        graph.layoutProfiles.save(name, profile)
        if (layoutFolder.name() == null) {
            Toast.makeText(this, R.string.settings_layout_saved_internal, Toast.LENGTH_LONG).show()
            return
        }
        Thread {
            val result = runCatching { layoutFolder.save(name, graph.layoutProfiles.encode(profile)) }
            runOnUiThread { if (!isFinishing && !isDestroyed) result.onSuccess {
                Toast.makeText(this, R.string.settings_layout_saved_external, Toast.LENGTH_SHORT).show()
            }.onFailure { layoutError() } }
        }.start()
    }

    private fun loadLayout() {
        val names = graph.layoutProfiles.names()
        Thread {
            val external = runCatching { layoutFolder.entries() }
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                if (external.isFailure) layoutError()
                val files = external.getOrDefault(emptyList())
                val labels = names + files.map { it.name }
                if (labels.isEmpty()) {
                    Toast.makeText(this, R.string.settings_layout_empty, Toast.LENGTH_SHORT).show()
                    return@runOnUiThread
                }
                com.luncher.launcher.ui.LuncherAlertDialogBuilder(this).setTitle(R.string.settings_layout_load).setItems(labels.toTypedArray()) { _, choice ->
                    if (choice < names.size) {
                        runCatching { graph.layoutProfiles.read(names[choice]) }.onSuccess { it?.let(::applyLayout) }.onFailure { layoutError() }
                    } else {
                        val file = files[choice - names.size]
                        Thread {
                            val result = runCatching { graph.layoutProfiles.decode(layoutFolder.read(file.uri)) }
                            runOnUiThread { if (!isFinishing && !isDestroyed) result.onSuccess(::applyLayout).onFailure { layoutError() } }
                        }.start()
                    }
                }.setNegativeButton(android.R.string.cancel, null).show()
            }
        }.start()
    }

    @Suppress("DEPRECATION")
    private fun chooseLayoutFolder() {
        com.luncher.launcher.ui.LuncherAlertDialogBuilder(this).setTitle(R.string.settings_layout_folder)
            .setMessage(layoutFolder.name() ?: getString(R.string.settings_layout_folder_description))
            .setPositiveButton(R.string.settings_layout_choose_folder) { _, _ ->
                try {
                    startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT_TREE).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or
                        Intent.FLAG_GRANT_WRITE_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION), CHOOSE_LAYOUT_FOLDER)
                } catch (_: ActivityNotFoundException) { layoutError() }
            }
            .setNeutralButton(R.string.settings_layout_clear_folder) { _, _ -> layoutFolder.clear() }
            .setNegativeButton(android.R.string.cancel, null).show()
    }

    @Suppress("DEPRECATION")
    private fun openLayoutFile(request: Int) {
        try { startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*"), request) }
        catch (_: ActivityNotFoundException) {
            try { startActivityForResult(Intent(Intent.ACTION_GET_CONTENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*"), request) }
            catch (_: ActivityNotFoundException) { layoutError() }
        }
    }

    @Suppress("DEPRECATION")
    private fun exportLayout() {
        try { startActivityForResult(Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("application/json").putExtra(Intent.EXTRA_TITLE, "Luncher-layout.json"), EXPORT_PROFILE) }
        catch (_: ActivityNotFoundException) { layoutError() }
    }

    @Deprecated("Android Activity result API supports the project's minimum SDK")
    @Suppress("DEPRECATION")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (handleOriginalsBackupResult(requestCode, resultCode, data)) return
        if (requestCode == CHOOSE_LAYOUT_FOLDER) {
            if (resultCode == RESULT_OK) {
                val folder = data?.data ?: return
                Thread {
                    val result = runCatching { layoutFolder.select(folder) }
                    runOnUiThread { if (!isFinishing && !isDestroyed) result.onSuccess {
                        Toast.makeText(this, getString(R.string.settings_layout_folder_set, layoutFolder.name()), Toast.LENGTH_LONG).show()
                    }.onFailure { layoutError() } }
                }.start()
            }
            return
        }
        if (resultCode != RESULT_OK || requestCode !in listOf(IMPORT_SCL, IMPORT_PROFILE, EXPORT_PROFILE)) return
        val uri = data?.data ?: return
        val profile = if (requestCode == EXPORT_PROFILE) currentLayout() else null
        val installed = graph.installedApps.tvApps().filter { it.launchable.packageName != packageName }
        val viewport = (resources.displayMetrics.widthPixels / resources.displayMetrics.density).toInt()
        Thread {
            val result = runCatching {
                if (profile != null) {
                    contentResolver.openOutputStream(uri)?.use { it.write(graph.layoutProfiles.encode(profile)) } ?: error("Cannot write layout")
                    null
                } else contentResolver.openInputStream(uri)?.use { input ->
                    if (requestCode == IMPORT_SCL) graph.layoutProfiles.importSideload(input, viewport, installed)
                    else {
                        val buffer = ByteArray(8192); val bytes = ByteArrayOutputStream()
                        while (true) { val count = input.read(buffer); if (count < 0) break; require(bytes.size() + count <= 1_048_576); bytes.write(buffer,0,count) }
                        graph.layoutProfiles.decode(bytes.toByteArray())
                    }
                } ?: error("Cannot read layout")
            }
            runOnUiThread { if (!isFinishing && !isDestroyed) result.onSuccess { imported ->
                if (imported != null) applyLayout(imported) else Toast.makeText(this, R.string.settings_layout_exported, Toast.LENGTH_SHORT).show()
            }.onFailure { layoutError() } }
        }.start()
    }

    private fun layoutError() = Toast.makeText(this, R.string.settings_layout_error, Toast.LENGTH_LONG).show()

    companion object {
        private const val CONTROL_CENTER_ENTRY="com.luncher.launcher.settings.CONTROL_CENTER_ENTRY"
        /** The same NVIDIA locator action, without opening Luncher's Settings first. */
        internal fun launchRemoteLocator(context:android.content.Context):Boolean {
            val pkg="com.nvidia.remotelocator"
            val component=android.content.ComponentName(pkg,"com.nvidia.remotelocator.ShieldRemoteLocatorActivity")
            val available=runCatching {
                val info=context.packageManager.getActivityInfo(component,0)
                info.enabled && info.exported && (info.permission.isNullOrEmpty() || context.checkCallingOrSelfPermission(info.permission)==android.content.pm.PackageManager.PERMISSION_GRANTED)
            }.getOrDefault(false)
            if(!available) return false
            return runCatching {
                val intent=Intent(Intent.ACTION_VIEW).setComponent(component)
                if(context !is android.app.Activity) intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                context.startActivity(intent)
            }.isSuccess
        }
        internal fun controlCenterIntent(context:android.content.Context,entry:String)=Intent(context,SettingsActivity::class.java).putExtra(CONTROL_CENTER_ENTRY,entry)
        private const val IMPORT_SCL = 201
        private const val IMPORT_PROFILE = 202
        private const val EXPORT_PROFILE = 203
        private const val CHOOSE_LAYOUT_FOLDER = 204
    }

    /**
     * Opens a panel of its own over this one (its theme is `Theme.Luncher.Settings.Panel`), in its
     * place: the same side sheet ([placeAsSheet]), so it covers this one, which stays shown under
     * it as it fades in and out, and with it the dimming of the home screen behind. The appearance
     * editor is full-screen, and covers both.
     */
    private fun openOwnPanel(intent: Intent) = startActivity(intent)

    /** In a task of its own, like any other app; Back from it returns to this panel. */
    private fun openSystemSettings() {
        try {
            startActivity(Intent(Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (e: ActivityNotFoundException) {
            Toast.makeText(this, R.string.settings_system_unavailable, Toast.LENGTH_SHORT).show()
        }
    }
}
