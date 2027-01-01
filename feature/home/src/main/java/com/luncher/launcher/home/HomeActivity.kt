package com.luncher.launcher.home

import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlertDialog
import android.content.ActivityNotFoundException
import android.content.BroadcastReceiver
import android.content.Context
import android.content.IntentFilter
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.KeyEvent
import android.view.View
import android.view.ViewTreeObserver
import android.widget.TextView
import android.widget.ImageView
import android.widget.Toast
import android.widget.ArrayAdapter
import android.widget.LinearLayout
import android.view.ViewGroup
import android.view.Gravity
import android.content.ComponentName
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import com.luncher.launcher.settings.FolderPopupStyle
import com.luncher.launcher.settings.TileUninstallAccess
import android.window.OnBackInvokedDispatcher
import com.luncher.domain.appearance.Appearance
import com.luncher.domain.appearance.AppName
import com.luncher.domain.appearance.VerticalAlignment
import com.luncher.domain.appearance.ThemeAppearance
import com.luncher.domain.appearance.colorRoles
import com.luncher.domain.apps.AppAction
import com.luncher.domain.apps.ArrangedApps
import com.luncher.domain.apps.HomeApp
import com.luncher.domain.apps.TilePlacement
import com.luncher.domain.apps.squareIcon
import com.luncher.domain.apps.MAX_APP_NAME
import com.luncher.domain.apps.appActions
import com.luncher.domain.apps.appName
import com.luncher.domain.apps.homeApps
import com.luncher.launcher.settings.R as SettingsR
import com.luncher.launcher.settings.SettingsActivity
import com.luncher.launcher.settings.TileBannerActivity
import com.luncher.launcher.settings.TileWallpaperActivity
import com.luncher.launcher.ui.Handover
import com.luncher.launcher.ui.DialogButton
import com.luncher.launcher.ui.NameDialog
import com.luncher.launcher.ui.color
import com.luncher.launcher.ui.homeTileSize
import com.luncher.launcher.ui.R as UiR
import java.util.Locale

/**
 * The home screen: the time, the date and a settings entry above the TV apps the user didn't hide,
 * as tiles; OK on a tile opens its app, OK on the settings entry (or the Menu key) opens the
 * settings panel. A long press of OK on a tile opens its [TileMenu], to move its app ([MoveMode],
 * which gets every key first while it's on), hide it, rename it, choose a picture for its tile
 * ([TileBannerActivity]), or open its info in the device's settings.
 *
 * How it looks follows the user's [Appearance] while it's shown: each part goes to the view that
 * draws it (the background to the window, [HomeWallpaper]), which compares it with what it has, so
 * an unchanged part costs nothing.
 */
class HomeActivity : Activity() {

    private val installedApps by lazy { graph.installedApps }
    private val arrangements by lazy { graph.appArrangements }
    private val customizations by lazy { graph.appCustomizations }
    private val images by lazy { graph.appImages }
    private val tileImages by lazy { graph.preparedTileImages }
    private val appInfoScreen by lazy { graph.appInfoScreen }
    private val clock by lazy { graph.clock }
    private val appearanceSettings by lazy { graph.appearanceSettings }
    private lateinit var topBar: TopBarView
    private lateinit var mediaOverlay: NowPlayingOverlay
    private val NOW_PLAYING_AUDIO_PERMISSION=8055
    private val nowPlaying by lazy { NowPlayingController(this,::mediaChanged) }
    private val visualizer by lazy { NowPlayingVisualizer(this) { mediaOverlay.meter(it) } }
    private var mediaEnabled=false
    private var mediaResumed=false
    private var mediaBackHandled=false
    private var mediaTrack:PlayingTrack?=null
    private var mediaDialog:AlertDialog?=null
    private var mediaColorDialog:AlertDialog?=null
    private var mediaPermissionPending=false
    private val logoLoader by lazy { graph.focusJobs?.let { com.luncher.domain.jobs.LatestRequest(it, com.luncher.domain.jobs.JobPriority.PICTURE_SCREENS) { action -> runOnUiThread { action() } } } }
    private var logoKey: Triple<com.luncher.domain.pictures.PictureId, Int, Int>? = null
    private lateinit var tiles: AppTilesView
    private lateinit var clockView: ClockView
    private lateinit var settingsEntry: View
    private lateinit var vpnEntry: ImageView
    private lateinit var notificationsEntry: ImageView
    private var notificationsDialog: AlertDialog? = null
    private val notificationsChanged: () -> Unit = { updateNotifications() }
    private val vpnChanged: () -> Unit = { updateVpnShortcut() }
    private var vpnActive: Boolean? = null
    private lateinit var empty: TextView
    private lateinit var move: MoveMode
    private lateinit var wallpaper: HomeWallpaper
    private lateinit var tilePalette: HomeTilePalette
    private var adaptiveSelection:Pair<Boolean,com.luncher.launcher.ui.AdaptiveTheme.Source>? = null
    private val focusChange = ViewTreeObserver.OnGlobalFocusChangeListener { _, next ->
        if (next != null) {
            val tile=next as? AppTileView
            val customization=tile?.app?.customization
            wallpaper.focus(customization?.focusWallpaper,customization?.focusWallpaperDim ?: 0, customization?.focusWallpaperQuality)
            tilePalette.focus(tile)
        }
    }
    private lateinit var working: HomeWorking

    /** The tiles' menu: made the first time a long press opens it. */
    private var menu: TileMenu? = null

    /** The dialog Rename in a tile's menu opened; null when none was. */
    private var renameDialog: NameDialog? = null

    /** What the tiles show; null until the first [onStart]. */
    private var shown: List<HomeApp>? = null

    /** The apps as last read, shown and hidden: what the tiles' menu acts on. */
    private var arranged: ArrangedApps? = null

    private val showAppearance: () -> Unit = { show(appearanceSettings.read()) }

    /** The theme the screen shows, so an equal one changes nothing; null before the first. */
    private var shownTheme: ThemeAppearance? = null
    private var shownRoles: com.luncher.domain.appearance.ColorRoles? = null

    // Hidden or shown in the settings, over the home screen, or hidden from a tile's menu: shown at
    // once. Not while moving an app, whose own save this is, with the tiles showing it already.
    private val calendarDateChanged = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) = refreshDynamicCalendars()
    }

    private fun refreshDynamicCalendars() {
        for (i in 0 until tiles.childCount) (tiles.getChildAt(i) as AppTileView).refreshDynamicCalendar()
    }

    private val showArrangement: () -> Unit = { if (!move.active) refresh() }

    /** Apps installed, updated or removed while the user moves an app, read when the mode ends. */
    private var appsChangedWhileMoving = false

    // Installed, updated or removed, or renamed, while shown: shown at once, or, while moving an
    // app, whose tiles are the user's work in progress, once it ends.
    private val showAppChanges: () -> Unit = {
        if (move.active) appsChangedWhileMoving = true else refresh()
    }

    // A tile's picture prepared while shown: that tile drawn again with it, the others as they are.
    private val showTileImages: () -> Unit = { followTileImages() }

    /**
     * The settings panel closing takes its animation from the window under it, the top full-screen
     * one of Android's transition (seen on Android 7.0 to 13, not on 16): Android's own, four times
     * as long as the panel's fade. So this window has the panel's closing animation while the panel
     * is over it, and its own again a moment after it's back, by when that transition has started:
     * Android plays that one as the Home key comes back from an app.
     */
    private var animations = 0
    private val ownAnimations = Runnable { window.setWindowAnimations(animations) }

    private var groupDialog: AlertDialog? = null
    private var uninstalling = false
    private var homeStarted = false

    private val openApp = View.OnClickListener { openTile((it as AppTileView).app) }

    private val openMenu = View.OnLongClickListener {
        val arranged = arranged ?: return@OnLongClickListener false
        val tile = it as AppTileView
        val menu = menu ?: TileMenu(this).also { menu = it }
        menu.style(com.luncher.launcher.ui.AdaptiveTheme.roles(shownTheme ?: appearanceSettings.read().theme), tiles.tileStyle.corners)
        val canUninstall = !uninstalling && !tile.app.launchable.isFolder &&
            TileUninstallAccess.candidate(this, tile.app.launchable.packageName, graph.vpnShortcut.read()?.packageName) != null
        menu.show(tile, appActions(arranged, tile.app, appInfoScreen.exists(), canUninstall)) { action -> act(action, tile) }
        true
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.home_activity)
        animations = window.attributes.windowAnimations   // the theme's, once the window has its content
        topBar = findViewById(R.id.home_top_bar)
        mediaOverlay=NowPlayingOverlay(this) { settingsEntry.requestFocus() }
        findViewById<android.widget.FrameLayout>(android.R.id.content).addView(mediaOverlay,android.widget.FrameLayout.LayoutParams(-1,-1))
        mediaOverlay.card.actions({nowPlaying.previous()},{nowPlaying.toggle()},{nowPlaying.next()})
        topBar.externalHorizontalFocus=::headerToMedia
        mediaOverlay.horizontalExit=::mediaToHeader
        tiles = findViewById(R.id.home_apps)
        empty = findViewById(R.id.home_empty)
        clockView = findViewById(R.id.home_clock)
        settingsEntry = findViewById(R.id.home_settings)
        settingsEntry.setOnClickListener { openSettings() }
        notificationsEntry = findViewById(R.id.home_notifications)
        notificationsEntry.setOnClickListener { showNotifications() }
        vpnEntry = findViewById(R.id.home_vpn)
        vpnEntry.setOnClickListener {
            val app = graph.vpnShortcut.read()
            if (app == null) openSettings() else {
                val launchable = installedApps.tvApps().firstOrNull { it.launchable == app }
                if (launchable != null) open(HomeApp(launchable)) else openSettings()
            }
        }
        com.luncher.launcher.ui.AdaptiveTheme.initialize(this)
        working = HomeWorking(this, graph.wallpaper, tileImages)
        wallpaper = HomeWallpaper(this, graph.wallpaper, graph.focusImages, graph.focusJobs, graph.focusFrost, ::showOnPicture,
            { colorRoles(appearanceSettings.read().theme).homeAccent }, ::onAdaptivePalette
        ) { tiles.frost = it }
        tilePalette = HomeTilePalette(this, graph.logoImages, graph.paletteAppImages, graph.focusJobs,
            { colorRoles(appearanceSettings.read().theme).homeAccent }, ::onAdaptivePalette)
        move = MoveMode(
            tiles,
            normalBar = listOf(clockView, notificationsEntry, settingsEntry, vpnEntry, findViewById<View>(R.id.home_logo)),
            title = findViewById(R.id.home_move_title),
            hint = findViewById(R.id.home_move_hint),
            arrangements,
            customizations,
            onPreview = { preview -> show(preview.shown) },
            onEnd = ::movingEnded,
        )
        // A home activity must not finish on Back: Back only ends moving an app. From Android 16
        // (API 36) on, Back no longer calls onBackPressed in apps targeting it, nor reaches them
        // as a key, and closes the activity unless a callback takes it; before that,
        // onBackPressed below does.
        if (Build.VERSION.SDK_INT >= 36) {
            onBackInvokedDispatcher.registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_DEFAULT) {
                move.back()
            }
        }
    }

    // Visible from onStart to onStop; paused only, e.g. behind a dialog or the settings panel, it
    // still shows. The appearance, the arrangement, the names and the installed apps, as the clock,
    // only while visible: a change made meanwhile (in the appearance or background editor, which
    // cover the home screen whole) is applied once, when it comes back. The apps are read again
    // here, not as it resumes: started again behind the settings panel, it shows what changed while
    // it was hidden (a picture deleted from the tiles that showed it) at once, not only once the
    // panel closes; and while it's started, the listeners show every change, so resuming needs no
    // read. Moving an app ended as it stopped.
    override fun onResume() {
        super.onResume()
        mediaResumed=true
        BridgeTransferOverlay.home(findViewById(R.id.home_settings))
        com.luncher.launcher.settings.AutoStopApps.onHomeResumed(this)
        val adaptive = com.luncher.launcher.ui.AdaptiveTheme
        val selection = adaptive.isEnabled(this) to adaptive.source(this)
        if (selection != adaptiveSelection) {
            adaptiveSelection = selection
            adaptive.initialize(this)
            onAdaptivePalette(true)
            if (selection.first && selection.second == com.luncher.launcher.ui.AdaptiveTheme.Source.WALLPAPER) wallpaper.restorePalette()
            else tilePalette.restore(tiles.focusedChild as? AppTileView)
        } else if (selection.first) onAdaptivePalette(true)
        window.decorView.postDelayed(ownAnimations, OWN_ANIMATIONS_AFTER)
        if(intent?.getBooleanExtra("edit_now_playing",false)==true) {
            intent.removeExtra("edit_now_playing")
            window.decorView.post { editNowPlaying() }
        }
        updateVisualizer()
    }

    override fun onStart() {
        super.onStart()
        homeStarted = true
        val adaptive = com.luncher.launcher.ui.AdaptiveTheme
        adaptive.initialize(this)
        adaptiveSelection = adaptive.isEnabled(this) to adaptive.source(this)
        HomeNotifications.addListener(notificationsChanged)
        graph.vpnShortcut.addListener(vpnChanged)
        updateVpnShortcut()
        graph.vpnStatus.start { vpnActive = it; updateVpnShortcut() }
        clockView.start(clock)
        wallpaper.start()
        tilePalette.start()
        window.decorView.viewTreeObserver.addOnGlobalFocusChangeListener(focusChange)
        working.start()
        tileImages.addListener(showTileImages)
        appearanceSettings.addListener(showAppearance)
        showAppearance()
        arrangements.addListener(showArrangement)
        customizations.addListener(showAppChanges)
        installedApps.addListener(showAppChanges)
        val dateEvents = IntentFilter().apply {
            addAction(Intent.ACTION_DATE_CHANGED)
            addAction(Intent.ACTION_TIME_CHANGED)
            addAction(Intent.ACTION_TIMEZONE_CHANGED)
        }
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(calendarDateChanged, dateEvents, Context.RECEIVER_NOT_EXPORTED)
        else @Suppress("DEPRECATION") registerReceiver(calendarDateChanged, dateEvents)
        refresh()
        refreshDynamicCalendars()
    }

    override fun onPause() {
        mediaResumed=false
        if(mediaEnabled)visualizer.stop()
        BridgeTransferOverlay.home(null)
        com.luncher.launcher.settings.AutoStopApps.onHomePaused()
        super.onPause()
    }

    override fun onStop() {
        homeStarted = false
        if(mediaEnabled)nowPlaying.stop()
        mediaEnabled=false
        mediaColorDialog?.dismiss()
        if(!mediaPermissionPending)mediaDialog?.dismiss()
        super.onStop()
        unregisterReceiver(calendarDateChanged)
        // Leaving the home screen (another app, the screen off) closes the menu, or the rename
        // dialog, and ends moving.
        menu?.dismiss()
        renameDialog?.dismiss()
        groupDialog?.dismiss()
        HomeNotifications.removeListener(notificationsChanged)
        notificationsDialog?.dismiss()
        notificationsDialog = null
        move.end()
        graph.vpnStatus.stop()
        graph.vpnShortcut.removeListener(vpnChanged)
        clockView.stop()
        logoLoader?.stop()
        logoKey = null
        topBar.showLogo(null)
        window.decorView.viewTreeObserver.removeOnGlobalFocusChangeListener(focusChange)
        wallpaper.stop()
        tilePalette.stop()
        working.stop()
        tileImages.removeListener(showTileImages)
        appearanceSettings.removeListener(showAppearance)
        arrangements.removeListener(showArrangement)
        customizations.removeListener(showAppChanges)
        installedApps.removeListener(showAppChanges)
    }

    // Home while the home screen is in front.
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if(intent.getBooleanExtra("edit_now_playing",false)) {
            intent.removeExtra("edit_now_playing")
            window.decorView.post { editNowPlaying() }
        }
        menu?.dismiss()
        renameDialog?.dismiss()
        groupDialog?.dismiss()
        notificationsDialog?.dismiss()
        move.end()
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if(move.dispatchKeyEvent(event))return true
        if(event.keyCode==KeyEvent.KEYCODE_BACK) {
            if(event.action==KeyEvent.ACTION_DOWN && ::mediaOverlay.isInitialized && mediaOverlay.card.hasFocus() && mediaOverlay.card.exitMode()) {mediaBackHandled=true;return true}
            if(event.action==KeyEvent.ACTION_UP && mediaBackHandled){mediaBackHandled=false;return true}
        }
        return super.dispatchKeyEvent(event)
    }

    /**
     * Reads the apps again: apps may have been installed or removed, hidden or shown in the
     * settings, or renamed, since the home screen was last shown.
     */
    private fun refresh() {
        val arranged = homeApps(installedApps.tvApps(), packageName, arrangements.read(), customizations.read(), Locale.getDefault())
        this.arranged = arranged
        // Unchanged, as on most returns to the home screen: keep the tiles, their images and focus.
        if (arranged.shown != shown) show(arranged.shown)
        showWhyEmpty(arranged)
        prepareTiles()
        val focused=tiles.focusedChild as? AppTileView
        wallpaper.focus(focused?.app?.customization?.focusWallpaper,focused?.app?.customization?.focusWallpaperDim ?: 0, focused?.app?.customization?.focusWallpaperQuality)
        tilePalette.focus(focused)
    }

    /**
     * The pictures the tiles show, hidden apps' too, prepared for tiles of the size they have now
     * if they aren't: asked only when what they're drawn from, or the screen, changed. Tiles made
     * meanwhile, or whose picture was prepared while the home screen was stopped, follow it too.
     */
    private fun prepareTiles() {
        val arranged = arranged ?: return
        tileImages.prepare(arranged.tileDrawings(appearanceSettings.read().bannerQuality) { homeTileSize(tiles.tileGeometry, it.customization.placement) })
        followTileImages()
    }

    /** Each tile whose picture was prepared since it was drawn without it, drawn again with it. */
    private fun followTileImages() {
        for (i in 0 until tiles.childCount) (tiles.getChildAt(i) as AppTileView).followPreparing()
        tilePalette.refreshArtwork(tiles.focusedChild as? AppTileView)
    }

    private fun showLogo(bar: com.luncher.domain.appearance.TopBarAppearance) {
        findViewById<ImageView>(R.id.home_logo).colorFilter = com.luncher.launcher.ui.graphicDim(bar.logoDim)
        val picture = graph.focusPictures?.read()?.firstOrNull { it.id == bar.logoPicture }
        val images = graph.logoImages
        val loader = logoLoader
        if (picture == null || images == null || loader == null) {
            logoLoader?.stop()
            logoKey = null
            topBar.showLogo(null)
            return
        }
        val density = resources.displayMetrics.density
        val maxWidth = minOf((bar.logoWidthDp * density).toInt(), resources.displayMetrics.widthPixels / 3)
        val maxHeight = minOf((160 * density).toInt(), resources.displayMetrics.heightPixels / 4)
        val (w,h) = com.luncher.domain.appearance.headerLogoSize(picture.width, picture.height, maxWidth, maxHeight)
        val key = Triple(picture.id,w,h)
        if (logoKey == key) return
        logoKey = key
        loader.load({ stopped -> images.render(picture.id, w, h, com.luncher.domain.pictures.PictureStyle(), stopped) },
            { bitmap -> bitmap?.recycle() }) { bitmap ->
            topBar.showLogo(bitmap, w, h)
            if (move.active) findViewById<View>(R.id.home_logo).visibility = View.GONE
        }
    }

    private fun show(appearance: Appearance) {
        tiles.tileGeometry = appearance.tileGeometry
        tiles.tileStyle = appearance.tileStyle
        tiles.paints.bannerQuality = appearance.bannerQuality
        topBar.appearance = appearance.topBar
        mediaOverlay.config=appearance.topBar.nowPlaying
        val enabled=homeStarted&&appearance.topBar.nowPlaying.enabled
        if(enabled!=mediaEnabled) {
            mediaEnabled=enabled
            if(enabled)nowPlaying.start() else {nowPlaying.stop();visualizer.stop()}
        }
        updateVisualizer()
        showLogo(appearance.topBar)
        wallpaper.show(appearance.background, appearance.wallpaperQuality)
        showTheme(appearance.theme)
        showIconFocus(appearance)
        // Another tile size: the pictures prepared for it.
        prepareTiles()
    }

    /**
     * The theme's accent on the tiles' focus frame and the gear's disc, and its colors in the
     * tile's menu and the window while the wallpaper is drawn or the tiles' pictures prepared; the
     * home screen itself stays dark, on its wallpaper. Applied only when the theme changed.
     */
    private fun showTheme(theme: ThemeAppearance) {
        shownTheme = theme
        val roles = com.luncher.launcher.ui.AdaptiveTheme.roles(theme)
        if (roles == shownRoles) return
        shownRoles = roles
        tiles.accent = roles.homeAccent
        menu?.style(roles, tiles.tileStyle.corners)
        working.roles = roles
    }

    private fun onAdaptivePalette(settled: Boolean) {
        if (settled) {
            val appearance = appearanceSettings.read()
            tiles.accent = com.luncher.launcher.ui.AdaptiveTheme.roles(appearance.theme).homeAccent
            showTheme(appearance.theme)
            showIconFocus(appearance)
        } else {
            val accent = com.luncher.launcher.ui.AdaptiveTheme.color() ?: return
            tiles.accent = accent
            (notificationsEntry.background as? IconFocusPulse)?.updateAccent(accent)
            (settingsEntry.background as? IconFocusPulse)?.updateAccent(accent)
            (vpnEntry.background as? IconFocusPulse)?.updateAccent(accent)
            iconFocusStyle = iconFocusStyle?.let { Triple(accent,it.second,it.third) }
        }
    }

    private var iconFocusStyle: Triple<Int, Int, Boolean>? = null

    private fun showIconFocus(appearance: Appearance) {
        val color = com.luncher.launcher.ui.AdaptiveTheme.color() ?: colorRoles(appearance.theme).homeAccent
        val opacity = appearance.tileStyle.frameOpacity
        val animated = appearance.tileStyle.frameFade
        val key = Triple(color, opacity, animated)
        if (key == iconFocusStyle) return
        val previous = iconFocusStyle
        iconFocusStyle = key
        for (entry in listOf(notificationsEntry, settingsEntry, vpnEntry)) {
            val pulse = entry.background as? IconFocusPulse
            if (pulse != null && previous != null && previous.second == opacity && previous.third == animated) pulse.updateAccent(color)
            else entry.background = IconFocusPulse(color, opacity, animated)
        }
    }

    /**
     * The secondary texts (the date, the move hint, why there are no tiles) in an opaque gray over
     * a picture: translucent, they'd take its colors, muddy inside their dark edge on a light one.
     * On the plain color, translucent, as Luncher's other secondary texts.
     */
    private fun showOnPicture(onPicture: Boolean) {
        val color = color(if (onPicture) UiR.color.text_secondary_on_picture else UiR.color.text_secondary)
        for (id in intArrayOf(R.id.home_date, R.id.home_move_hint, R.id.home_empty)) findViewById<TextView>(id).setTextColor(color)
    }

    /** What OK on an entry of [tile]'s menu does. */
    private fun act(action: AppAction, tile: AppTileView) {
        val arranged = arranged ?: return
        when (action) {
            AppAction.Move -> {
                groupDialog?.dismiss()
                groupDialog = com.luncher.launcher.ui.LuncherAlertDialogBuilder(this).setTitle(R.string.home_move_size_title)
                    .setItems(arrayOf(getString(R.string.home_move_fit), getString(R.string.home_move_keep))) { _, which ->
                        val latest = this.arranged ?: return@setItems
                        val currentTile = (0 until tiles.childCount).map { tiles.getChildAt(it) as AppTileView }
                            .firstOrNull { it.app.launchable == tile.app.launchable } ?: return@setItems
                        move.start(latest, currentTile, fit = which == 0)
                    }.setNegativeButton(android.R.string.cancel, null).create().also { it.show() }
            }
            // Stored, and shown as any change of the arrangement is (showArrangement).
            AppAction.Hide -> arrangements.save(arranged.hide(tile.app).arrangement)
            AppAction.Rename -> askName(tile.app)
            // The two screens keep the menu up until they come over it (Handover.toScreen): the home
            // screen isn't left bare while they start.
            // Full-screen, so the home screen is stopped meanwhile, and shows the tile as stored once
            // it's back (onStart). Its preview shows the tile where it is here, over that part of the wallpaper.
            AppAction.TileBanner -> Handover.toScreen {
                startActivity(TileBannerActivity.intent(this, tile.app.launchable, tiles.placeOf(tile)))
                true
            }
            AppAction.TileWallpaper -> Handover.toScreen {
                startActivity(TileWallpaperActivity.intent(this, tile.app.launchable))
                true
            }
            AppAction.Placement -> editPlacement(tile.app)
            AppAction.Group -> editGroup(tile.app)
            AppAction.Info -> Handover.toScreen { openAppInfo(tile.app) }
            AppAction.Uninstall -> confirmTileUninstall(tile.app)
            AppAction.DeleteFolder -> deleteFolder(tile.app)
        }
    }

    /**
     * Asks for [app]'s new name in a dialog, the field holding the name it shows; for an app the
     * user renamed, its original name below it, which Reset puts back (dimmed for one that has
     * it). Rename, or the keyboard's Done, stores the name typed ([appName]: an empty field, or
     * the original name, is the original name again), which shows as any change of the names does
     * (showAppChanges); nothing is refused.
     */
    private fun askName(app: HomeApp) {
        val renamed = app.customization.name != null
        val dialog = NameDialog(
            this,
            com.luncher.launcher.ui.AdaptiveTheme.roles(shownTheme ?: appearanceSettings.read().theme),
            getString(R.string.home_rename_title),
            app.name,
            getString(R.string.home_rename_cancel),
            getString(R.string.home_rename_confirm),
            note = if (renamed) getString(R.string.home_rename_original, app.installed.label) else null,
            extra = DialogButton(getString(R.string.home_rename_reset), DialogButton.Kind.TONAL, UiR.drawable.icon_reset, available = renamed) {
                rename(app, null)
            },
            maxLength = MAX_APP_NAME,
        ) { typed ->
            rename(app, appName(typed, app.installed.label))
            null
        }
        renameDialog = dialog
        dialog.show()
    }

    /** Stores [app] named [name], or by its own label for null, as the apps are now. */
    private fun rename(app: HomeApp, name: String?) {
        val arranged = arranged ?: return
        customizations.save(arranged.renamed(app, name))
    }

    /**
     * The app's page in the device's settings, in a task of its own, as any other app; Back from it
     * returns here. The menu offered it only if the page exists (AppInfoScreen), which the
     * intent's action and Uri must match; a settings app disabled since gets a message. Whether it
     * opened.
     */
    private fun openAppInfo(app: HomeApp): Boolean {
        val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", app.launchable.packageName, null))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        try {
            startActivity(intent)
            return true
        } catch (e: ActivityNotFoundException) {
            Toast.makeText(this, R.string.home_menu_info_unavailable, Toast.LENGTH_SHORT).show()
            return false
        }
    }

    /** Moving an app ended: the tiles show [arranged] already, unless apps changed meanwhile. */
    private fun movingEnded(arranged: ArrangedApps) {
        topBar.restoreLogo()
        updateNotifications()
        this.arranged = arranged
        shown = arranged.shown
        if (appsChangedWhileMoving) {
            appsChangedWhileMoving = false
            refresh()
        }
    }

    private fun show(apps: List<HomeApp>) {
        // The menu, or the rename dialog, is of a tile that may be gone, or of an app that changed.
        menu?.dismiss()
        renameDialog?.dismiss()
        val focusedTile = tiles.focusedChild as? AppTileView
        val focused = focusedTile?.app?.launchable
        val focusedIndex = focusedTile?.let { tiles.indexOfChild(it) } ?: 0
        // Focus in the top bar (on the settings entry) stays there; the tiles don't take it.
        val topBarFocused = topBar.hasFocus()
        // Apps still there keep their tile and its image: installing one app draws one banner. A
        // renamed app is another HomeApp, so its tile is made again, with its new name.
        val kept = (0 until tiles.childCount).map { tiles.getChildAt(it) as AppTileView }.associateBy { it.app }
        tiles.removeAllViews()
        for (app in apps) {
            tiles.addView(
                kept[app] ?: AppTileView(this, app, images, tileImages, tiles.paints).apply {
                    setOnClickListener(openApp)
                    setOnLongClickListener(openMenu)
                },
            )
        }
        shown = apps
        // The focused app gone (hidden, uninstalled): the tile now in its place, or the last one;
        // without tiles, the settings entry.
        val index = apps.indexOfFirst { it.launchable == focused }.takeIf { it >= 0 } ?: focusedIndex.coerceAtMost(apps.size - 1)
        if (!topBarFocused) (tiles.getChildAt(index) ?: settingsEntry).requestFocus()
    }

    /** Without tiles, says why: nothing installed, or everything hidden (and where to show apps again). */
    private fun showWhyEmpty(arranged: ArrangedApps) {
        if (arranged.shown.isNotEmpty()) {
            empty.visibility = View.GONE
            return
        }
        empty.text = if (arranged.hidden.isEmpty()) {
            getString(R.string.home_no_apps)
        } else {
            getString(R.string.home_all_hidden, getString(SettingsR.string.settings_title), getString(SettingsR.string.settings_hide_apps))
        }
        empty.visibility = View.VISIBLE
    }

    /** Explicit row assignment and dimensions, edited with the remote without typing. */
    private fun editPlacement(app: HomeApp) {
        val current = arranged ?: return
        val geometry = appearanceSettings.read().tileGeometry
        val width = geometry.tileWidthDp.coerceIn(48, 800)
        val image = app.customization.image
        val iconTile = image?.let { it.useAppIcon && it.picture == null } == true
        val icon = iconTile && image.iconBackgroundColor == null
        val defaultPlacement = TilePlacement(1, width, (width * 9 / 16).coerceIn(32, 450))
        val base = app.customization.placement ?: if (iconTile) defaultPlacement.squareIcon() else defaultPlacement
        val placement = if (icon) base.squareIcon() else base
        val labels = arrayOf(
            getString(R.string.home_placement_row, placement.row),
            getString(R.string.home_placement_width, placement.widthDp),
            getString(R.string.home_placement_height, placement.heightDp),
            getString(R.string.home_placement_row_height, placement.rowHeightDp),
            getString(R.string.home_placement_reset),
            getString(R.string.home_placement_row_up),
            getString(R.string.home_placement_row_down),
            getString(R.string.home_placement_tile_before, placement.beforeDp),
            getString(R.string.home_placement_tile_after, placement.afterDp),
            getString(R.string.home_placement_row_top, placement.rowTopDp),
            getString(R.string.home_placement_row_bottom, placement.rowBottomDp),
            getString(R.string.home_placement_row_left, placement.rowLeftDp),
            getString(R.string.home_placement_uniform_row),
            getString(R.string.home_placement_row_names, rowNameLabel(placement.rowAppName)),
            getString(R.string.home_placement_center_section, if (placement.centerSection) sectionAlignmentLabel(placement.sectionAlignment) else getString(R.string.home_row_name_off)),
        )
        groupDialog?.dismiss()
        groupDialog = com.luncher.launcher.ui.LuncherAlertDialogBuilder(this).setTitle(R.string.home_menu_placement)
            .setItems(labels) { _, which ->
                when (which) {
                    0 -> {
                        val max = current.shown.maxOfOrNull { it.customization.placement?.row ?: 0 } ?: 0
                        choosePlacement(R.string.home_placement_choose_row, (1..(max + 1).coerceIn(1, 99)).toList(), placement.row) {
                            val target = current.shown.firstOrNull { other -> other.customization.placement?.row == it }
                                ?.customization?.placement
                            savePlacement(app, placement.copy(row = it,
                                rowHeightDp = target?.rowHeightDp ?: placement.heightDp,
                                rowTopDp = target?.rowTopDp ?: 0, rowBottomDp = target?.rowBottomDp ?: 0,
                                rowLeftDp = target?.rowLeftDp ?: 0, rowAppName = target?.rowAppName, centerSection = target?.centerSection ?: false, sectionAlignment = target?.sectionAlignment ?: VerticalAlignment.CENTER))
                        }
                    }
                    1 -> choosePlacement(R.string.home_placement_choose_width, (48..(if (icon) 450 else 800) step 16).toList(), placement.widthDp) {
                        savePlacement(app, if (icon) placement.squareIcon(it) else placement.copy(widthDp = it))
                    }
                    2 -> choosePlacement(R.string.home_placement_choose_height, ((if (icon) 48 else 32)..450 step 16).toList(), placement.heightDp) {
                        savePlacement(app, if (icon) placement.squareIcon(it) else placement.copy(heightDp = it))
                    }
                    3 -> choosePlacement(R.string.home_placement_choose_row_height, (32..600 step 16).toList(), placement.rowHeightDp) {
                        savePlacement(app, placement.copy(rowHeightDp = it), wholeRow = true)
                    }
                    4 -> savePlacement(app, null)
                    5, 6 -> app.customization.placement?.let { selected ->
                        arranged?.moveRow(selected.row, towardTop = which == 5)?.let(customizations::save)
                    }
                    7 -> choosePlacement(R.string.home_placement_gap, (0..400 step 4).toList(), placement.beforeDp) {
                        savePlacement(app, placement.copy(beforeDp = it))
                    }
                    8 -> choosePlacement(R.string.home_placement_gap, (0..400 step 4).toList(), placement.afterDp) {
                        savePlacement(app, placement.copy(afterDp = it))
                    }
                    9 -> choosePlacement(R.string.home_placement_gap, (0..400 step 4).toList(), placement.rowTopDp) {
                        savePlacement(app, placement.copy(rowTopDp = it), wholeRow = true)
                    }
                    10 -> choosePlacement(R.string.home_placement_gap, (0..400 step 4).toList(), placement.rowBottomDp) {
                        savePlacement(app, placement.copy(rowBottomDp = it), wholeRow = true)
                    }
                    11 -> choosePlacement(R.string.home_placement_gap, (0..400 step 4).toList(), placement.rowLeftDp) {
                        savePlacement(app, placement.copy(rowLeftDp = it), wholeRow = true)
                    }
                    13 -> chooseRowNames(app, placement)
                    14 -> chooseSection(app, placement)
                    12 -> {
                        val latest = arranged ?: return@setItems
                        if (latest.shown.none { it.launchable == app.launchable }) return@setItems
                        groupDialog = com.luncher.launcher.ui.LuncherAlertDialogBuilder(this)
                            .setMessage(R.string.home_placement_uniform_confirm)
                            .setNegativeButton(android.R.string.cancel, null)
                            .setPositiveButton(android.R.string.ok) { _, _ ->
                                val updated = arranged ?: return@setPositiveButton
                                val selected = updated.shown.firstOrNull { it.launchable == app.launchable } ?: return@setPositiveButton
                                val explicit = if (selected.customization.placement != null) updated else {
                                    val index = updated.shown.indexOf(selected)
                                    val placements = tiles.automaticPlacements(updated.shown, index, null) ?: return@setPositiveButton
                                    updated.withMovedTiles(updated.shown, placements)
                                }
                                explicit.shown.firstOrNull { it.launchable == app.launchable }
                                    ?.let { customizations.save(explicit.withUniformRowStyle(it)) }
                            }.create().also { it.show() }
                    }
                }
            }.setNegativeButton(R.string.home_rename_cancel, null)
            .create().also { it.show() }
    }

    private fun sectionAlignmentLabel(value: VerticalAlignment): String = getString(when (value) {
        VerticalAlignment.TOP -> R.string.home_section_top
        VerticalAlignment.CENTER -> R.string.home_section_center
        VerticalAlignment.BOTTOM -> R.string.home_section_bottom
    })

    private fun chooseSection(app: HomeApp, placement: TilePlacement) {
        val values = listOf(null, VerticalAlignment.TOP, VerticalAlignment.CENTER, VerticalAlignment.BOTTOM)
        groupDialog = com.luncher.launcher.ui.LuncherAlertDialogBuilder(this).setTitle(R.string.home_center_section_title)
            .setSingleChoiceItems(values.map { if (it == null) getString(R.string.home_row_name_off) else sectionAlignmentLabel(it) }.toTypedArray(), if (placement.centerSection) values.indexOf(placement.sectionAlignment) else 0) { dialog, index ->
                dialog.dismiss()
                val alignment = values[index]
                if (app.customization.placement != null) savePlacement(app, placement.copy(centerSection = alignment != null, sectionAlignment = alignment ?: VerticalAlignment.CENTER), wholeRow = true)
                else if (alignment != null) {
                    val latest = arranged ?: return@setSingleChoiceItems
                    val i = latest.shown.indexOfFirst { it.launchable == app.launchable }
                    val positions = tiles.automaticPlacements(latest.shown, i, null, centerSection = true, sectionAlignment = alignment) ?: return@setSingleChoiceItems
                    val changes = customizations.read().toMutableMap()
                    for ((id, pos) in positions) changes[id] = (changes[id] ?: com.luncher.domain.apps.AppCustomization.NONE).copy(placement = pos)
                    customizations.save(changes)
                }
            }.setNegativeButton(android.R.string.cancel, null).create().also { it.show() }
    }

    private fun rowNameLabel(value: AppName?): String = getString(when (value) {
        null -> R.string.home_row_name_global
        AppName.OFF -> R.string.home_row_name_off
        AppName.ALWAYS -> R.string.home_row_name_always
        AppName.WHEN_FOCUSED -> R.string.home_row_name_focused
    })

    private fun chooseRowNames(app: HomeApp, placement: TilePlacement) {
        val options = listOf(null, AppName.WHEN_FOCUSED, AppName.ALWAYS, AppName.OFF)
        groupDialog = com.luncher.launcher.ui.LuncherAlertDialogBuilder(this).setTitle(R.string.home_row_name_title)
            .setSingleChoiceItems(options.map(::rowNameLabel).toTypedArray(), options.indexOf(placement.rowAppName)) { dialog, index ->
                dialog.dismiss()
                if (app.customization.placement != null) savePlacement(app, placement.copy(rowAppName = options[index]), wholeRow = true)
                else if (options[index] != null) {
                    // Materialize the current automatic grid before assigning a per-row override.
                    val latest = arranged ?: return@setSingleChoiceItems
                    val visible = latest.shown
                    val indexOfApp = visible.indexOfFirst { it.launchable == app.launchable }
                    if (indexOfApp < 0) return@setSingleChoiceItems
                    val placements = tiles.automaticPlacements(visible, indexOfApp, options[index]) ?: return@setSingleChoiceItems
                    val changes = customizations.read().toMutableMap()
                    for ((id, pos) in placements) {
                        changes[id] = (changes[id] ?: com.luncher.domain.apps.AppCustomization.NONE).copy(placement = pos)
                    }
                    customizations.save(changes)
                }
            }.setNegativeButton(android.R.string.cancel, null).create().also { it.show() }
    }

    private fun choosePlacement(title: Int, values: List<Int>, selected: Int, save: (Int) -> Unit) {
        val options = (values + selected).distinct().sorted()
        groupDialog = com.luncher.launcher.ui.LuncherAlertDialogBuilder(this).setTitle(title)
            .setSingleChoiceItems(options.map(Int::toString).toTypedArray(), options.indexOf(selected)) { dialog, which ->
                dialog.dismiss()
                save(options[which])
            }.setNegativeButton(R.string.home_rename_cancel, null)
            .create().also { it.show() }
    }

    private fun savePlacement(app: HomeApp, placement: TilePlacement?, wholeRow: Boolean = false) {
        val latest = arranged ?: return
        val current = latest.shown.firstOrNull { it.launchable == app.launchable } ?: return
        customizations.save(if (wholeRow && placement != null) latest.withRowHeight(current, placement) else latest.withPlacement(current, placement))
    }

    /** Opening a folder always opens its list; ordinary ungrouped apps launch directly. */
    private fun openTile(app: HomeApp) {
        val choices = arranged?.groupApps(app).orEmpty()
        if (!app.launchable.isFolder && choices.size < 2) {
            open(app)
            return
        }
        if (choices.isEmpty()) {
            editGroup(app)
            return
        }
        val style = FolderPopupStyle.read(this)
        val density = resources.displayMetrics.density
        fun dp(value: Int) = (value * density).toInt()
        val adapter = object : ArrayAdapter<HomeApp>(this, android.R.layout.simple_list_item_1, choices) {
            override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
                val row = (convertView as? LinearLayout) ?: LinearLayout(this@HomeActivity).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(dp(20), dp(8), dp(20), dp(8))
                    minimumHeight = dp(52)
                    addView(ImageView(this@HomeActivity).apply { scaleType = ImageView.ScaleType.FIT_CENTER },
                        LinearLayout.LayoutParams(dp(32), dp(32)))
                    addView(TextView(this@HomeActivity).apply {
                        textSize = 16f
                        setPadding(dp(14), 0, 0, 0)
                        setSingleLine(true)
                        ellipsize = android.text.TextUtils.TruncateAt.END
                    }, LinearLayout.LayoutParams(0, -2, 1f))
                }
                val item = choices[position]
                val drawable = runCatching { packageManager.getActivityIcon(ComponentName(item.launchable.packageName, item.launchable.activityName)) }
                    .getOrNull() ?: packageManager.defaultActivityIcon
                (row.getChildAt(0) as ImageView).setImageDrawable(drawable)
                (row.getChildAt(1) as TextView).apply {
                    text = if (!app.launchable.isFolder && item.launchable == app.launchable) getString(R.string.home_group_main_app, item.installed.label) else item.installed.label
                    setTextColor(style.foreground)
                    typeface = com.luncher.launcher.ui.clockTypeface(style.font, style.weight)
                    // Focus inverts the text color; a fixed shadow would blur dark glyphs on the bright selection.
                    setShadowLayer(0f, 0f, 0f, Color.TRANSPARENT)
                }
                com.luncher.launcher.ui.PopupAppearance.applyRowSpacing(row, style)
                com.luncher.launcher.ui.PopupAppearance.applyFonts(row, style)
                return row
            }
        }
        val title = TextView(this).apply {
            text = app.name
            textSize = 20f
            setTextColor(style.foreground)
            typeface = com.luncher.launcher.ui.clockTypeface(style.font, style.weight)
            setPadding(dp(22), dp(18), dp(22), dp(10))
            setShadowLayer(density, 0f, density, if (style.foreground == Color.WHITE) Color.BLACK else Color.WHITE)
        }
        groupDialog?.dismiss()
        groupDialog = com.luncher.launcher.ui.LuncherAlertDialogBuilder(this)
            .setCustomTitle(title)
            .setAdapter(adapter) { _, which -> open(choices[which]) }
            .setNegativeButton(R.string.home_rename_cancel, null)
            .create().also { dialog ->
                dialog.show()
                com.luncher.launcher.ui.PopupAppearance.applyFonts(dialog.window!!.decorView, style)
            }
    }

    private fun confirmTileUninstall(app: HomeApp) {
        if (app.launchable.isFolder || uninstalling) return
        val target = TileUninstallAccess.candidate(this, app.launchable.packageName, graph.vpnShortcut.read()?.packageName)
        if (target == null) {
            Toast.makeText(this, R.string.home_uninstall_unavailable, Toast.LENGTH_SHORT).show()
            return
        }
        groupDialog?.dismiss()
        groupDialog = com.luncher.launcher.ui.LuncherAlertDialogBuilder(this)
            .setTitle(getString(R.string.home_uninstall_title, app.installed.label))
            .setMessage(getString(R.string.home_uninstall_message, target.packageName))
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(R.string.home_uninstall_confirm) { _, _ ->
                if (!uninstalling) {
                    uninstalling = true
                    val context = applicationContext
                    val vpn = graph.vpnShortcut.read()?.packageName
                    Thread({
                        val result = TileUninstallAccess.uninstall(context, target, vpn)
                        runOnUiThread {
                            uninstalling = false
                            if (!isDestroyed && homeStarted) {
                                // Android also announces package removal through InstalledApps.
                                if (result == TileUninstallAccess.Result.REMOVED) refresh()
                                val message = when (result) {
                                    TileUninstallAccess.Result.REMOVED -> getString(R.string.home_uninstall_removed, app.installed.label)
                                    TileUninstallAccess.Result.FAILED -> getString(R.string.home_uninstall_failed)
                                    TileUninstallAccess.Result.UNCONFIRMED -> getString(R.string.home_uninstall_uncertain)
                                    TileUninstallAccess.Result.UNAVAILABLE -> getString(R.string.home_uninstall_unavailable)
                                }
                                Toast.makeText(this, message, Toast.LENGTH_LONG).show()
                            }
                        }
                    }, "shield-tile-uninstall").start()
                }
            }.show().also { it.getButton(AlertDialog.BUTTON_NEGATIVE).requestFocus() }
    }

    private fun deleteFolder(app: HomeApp) {
        if (!app.launchable.isFolder) return
        groupDialog?.dismiss()
        groupDialog = com.luncher.launcher.ui.LuncherAlertDialogBuilder(this).setTitle(R.string.home_delete_folder)
            .setMessage(R.string.home_delete_folder_confirm)
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(android.R.string.ok) { _, _ ->
                val id = app.launchable
                customizations.save(customizations.read() - id)
                val arrangement = arrangements.read()
                arrangements.save(arrangement.copy(order = arrangement.order?.filterNot { it == id }, hidden = arrangement.hidden.filterNot { it == id }))
                tileImages.forget(id)
            }.show()
    }

    /** Choose additional apps; the tile's original app is always available. */
    private fun editGroup(app: HomeApp) {
        val current = arranged ?: return
        val choices = current.byLabel().map { it.app }.filter { it.launchable != app.launchable && !it.launchable.isFolder }
        val available = choices.mapTo(HashSet()) { it.launchable }
        val members = app.customization.groupMembers
        val selected = BooleanArray(choices.size) { choices[it].launchable in members }
        groupDialog?.dismiss()
        groupDialog = com.luncher.launcher.ui.LuncherAlertDialogBuilder(this)
            .setTitle(R.string.home_menu_group)
            .setMultiChoiceItems(choices.map { it.installed.label }.toTypedArray(), selected) { _, which, checked -> selected[which] = checked }
            .setNegativeButton(R.string.home_rename_cancel, null)
            .setPositiveButton(R.string.home_group_save) { _, _ ->
                val picked = members.filter { it !in available } + choices.filterIndexed { index, _ -> selected[index] }.map { it.launchable }
                val latest = arranged ?: return@setPositiveButton
                val currentApp = latest.shown.firstOrNull { it.launchable == app.launchable } ?: return@setPositiveButton
                customizations.save(latest.withGroup(currentApp, picked))
            }
            .create().also { it.show() }
    }

    private fun open(app: HomeApp) {
        if (app.launchable.isFolder) return
        val intent = Intent(Intent.ACTION_MAIN)
            .addCategory(Intent.CATEGORY_LEANBACK_LAUNCHER)
            .setClassName(app.launchable.packageName, app.launchable.activityName)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
        try {
            startActivity(intent)
            com.luncher.launcher.settings.AutoStopApps.onAppLaunched(this, app.launchable.packageName)
        } catch (e: ActivityNotFoundException) {
            refresh()   // uninstalled since the tiles were read: drop its tile
        }
    }

    private fun updateNotifications() {
        val active = HomeNotifications.read()
        val visible = active.isNotEmpty() && !move.active
        if (!visible && notificationsEntry.isFocused) settingsEntry.requestFocus()
        notificationsEntry.visibility = if (visible) View.VISIBLE else View.GONE
        if (active.isEmpty()) {
            notificationsDialog?.dismiss()
            notificationsDialog = null
        }
    }

    private fun showNotifications() {
        val active = HomeNotifications.read()
        if (active.isEmpty()) return
        notificationsDialog?.dismiss()
        val builder = com.luncher.launcher.ui.LuncherAlertDialogBuilder(this)
            .setTitle(R.string.home_notifications)
        val labels = active.map {
            it.bridgeFilename ?: listOf(it.app, it.title).filter(String::isNotBlank).joinToString(" — ")
        }
        if (active.any { it.bridgeFilename != null }) {
            val adapter = object : ArrayAdapter<String>(builder.context, android.R.layout.select_dialog_item, labels) {
                override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
                    val row = super.getView(position, convertView, parent) as TextView
                    val icon = active[position].bridgeFilename?.let { receivedFileIcon(row.context, it, true) }
                    row.setCompoundDrawablesRelativeWithIntrinsicBounds(icon, null, null, null)
                    row.compoundDrawablePadding = if (icon == null) 0 else (12 * resources.displayMetrics.density).toInt()
                    return row
                }
            }
            builder.setAdapter(adapter) { _, index -> showNotification(active[index].key) }
        } else builder.setItems(labels.toTypedArray()) { _, index -> showNotification(active[index].key) }
        notificationsDialog = builder.setNegativeButton(android.R.string.cancel, null).show()
    }

    private val bridgeFileOpener by lazy { BridgeFileOpener(this) }

    @Suppress("DEPRECATION", "OVERRIDE_DEPRECATION")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        if (requestCode == BridgeFileOpener.CHOOSE_FOLDER) {
            bridgeFileOpener.folderResult(resultCode, data)
            return
        }
        if(requestCode==BridgeFileOpener.CHOOSE_STORAGE_ACCESS) {
            bridgeFileOpener.storageAccessResult()
            return
        }
        super.onActivityResult(requestCode, resultCode, data)
    }

    private fun showNotification(key: String) {
        val item = HomeNotifications.read().firstOrNull { it.key == key } ?: return
        val builder = com.luncher.launcher.ui.LuncherAlertDialogBuilder(this)
        val filename = item.bridgeFilename
        if (filename != null) {
            builder.setTitle(item.title)
                .setView(receivedFileDetailView(builder.context, filename))
                .setPositiveButton(R.string.home_notification_open_file) { _, _ -> bridgeFileOpener.open(filename) }
            if (item.clearable) builder.setNegativeButton(R.string.home_notification_dismiss) { _, _ ->
                HomeNotifications.dismiss(item.key)
            }
        } else {
            builder.setTitle(item.app)
                .setMessage(listOf(item.title, item.text).filter(String::isNotBlank).joinToString("\n\n"))
                .setNegativeButton(R.string.home_notification_back) { _, _ -> showNotifications() }
            if (item.clearable) builder.setPositiveButton(R.string.home_notification_dismiss) { _, _ ->
                HomeNotifications.dismiss(item.key)
            }
        }
        notificationsDialog = builder.show()
    }

    private fun updateVpnShortcut() {
        if (!::vpnEntry.isInitialized) return
        vpnEntry.setImageResource(if (vpnActive == true) R.drawable.home_vpn_on else R.drawable.home_vpn_off)
        vpnEntry.contentDescription = getString(when (vpnActive) {
            true -> R.string.home_vpn_on
            false -> R.string.home_vpn_off
            null -> R.string.home_vpn_unknown
        })
    }

    private fun headerToMedia(focused:View,direction:Int,local:View?):View? {
        val target=mediaOverlay.card.mainPanelScreenRect() ?: return null
        val source=screenRect(focused) ?: return null
        val gap=horizontalGap(source,target,direction) ?: return null
        val localGap=local?.let(::screenRect)?.let{horizontalGap(source,it,direction)}
        return if(local==null||local===focused||(localGap!=null&&gap<localGap))mediaOverlay.card else null
    }
    private fun mediaToHeader(direction:Int):View? {
        val source=mediaOverlay.card.mainPanelScreenRect() ?: return null
        return listOf(notificationsEntry,settingsEntry,vpnEntry).mapNotNull { v->
            val bounds=screenRect(v) ?: return@mapNotNull null
            val gap=horizontalGap(source,bounds,direction) ?: return@mapNotNull null
            v to gap
        }.minByOrNull{it.second}?.first
    }

    private fun mediaChanged(track:PlayingTrack?) {
        mediaTrack=track
        mediaOverlay.track(track)
        updateVisualizer()
    }
    private fun updateVisualizer() {
        if(mediaEnabled && appearanceSettings.read().topBar.nowPlaying.visualizer && mediaTrack?.audioPlaying==true && homeStarted && mediaResumed)
            visualizer.update(true)
        else if(::mediaOverlay.isInitialized && mediaEnabled)visualizer.stop()
    }

    private fun editNowPlaying() {
        if(mediaDialog?.isShowing==true)return
        mediaOverlay.preview(true)
        val current={appearanceSettings.read().topBar.nowPlaying}
        fun dp(n:Int)=(n*resources.displayMetrics.density).toInt()
        val content=LinearLayout(this).apply {
            orientation=LinearLayout.VERTICAL; setPadding(dp(16),dp(6),dp(16),dp(8))
        }
        fun save(a:com.luncher.domain.appearance.NowPlayingAppearance) {
            val existing=appearanceSettings.read()
            appearanceSettings.write(existing.copy(topBar=existing.topBar.copy(nowPlaying=a.normalized())))
        }
        val enabled=android.widget.CheckBox(this).apply {
            text=getString(R.string.home_now_playing_enable)
            isChecked=current().enabled
            isFocusable=true; isFocusableInTouchMode=true
        }
        content.addView(enabled)
        val controls=mutableListOf<View>()
        fun slider(label:Int,value:()->Int,max:Int,offset:Int,precise:Boolean=false,focusPreview:Boolean=false,plain:Boolean=false,change:(Int)->Unit) {
            val row=LinearLayout(this).apply { orientation=LinearLayout.HORIZONTAL;gravity=Gravity.CENTER_VERTICAL }
            row.addView(TextView(this).apply { text=getString(label);textSize=13f },LinearLayout.LayoutParams(dp(110),-2))
            fun valueLabel():String=if(precise)java.text.DecimalFormat("0.##").format(value()/4.0)+"%" else if(plain)value().toString() else "${value()}%"
            val valueText=TextView(this).apply { text=valueLabel();textSize=13f }
            val seek=android.widget.SeekBar(this).apply {
                this.max=max;progress=value()-offset;keyProgressIncrement=if(precise||focusPreview||plain)1 else 5
                isFocusable=true;isFocusableInTouchMode=true;contentDescription=getString(label)
                progressTintList=android.content.res.ColorStateList.valueOf(0xffff7043.toInt())
                thumbTintList=android.content.res.ColorStateList.valueOf(0xffff7043.toInt())
            }
            if(focusPreview)seek.setOnFocusChangeListener{_,focused->mediaOverlay.previewFocus(focused)}
            row.addView(seek,LinearLayout.LayoutParams(0,dp(34),1f))
            row.addView(valueText,LinearLayout.LayoutParams(dp(64),-2))
            seek.setOnSeekBarChangeListener(object:android.widget.SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(bar:android.widget.SeekBar,p:Int,fromUser:Boolean) {
                    if(fromUser)change(p+offset)
                    valueText.text=valueLabel()
                }
                override fun onStartTrackingTouch(bar:android.widget.SeekBar)=Unit
                override fun onStopTrackingTouch(bar:android.widget.SeekBar)=Unit
            })
            content.addView(row);controls+=row
        }
        slider(R.string.home_now_playing_x,{current().x},400,0,true){save(current().copy(x=it))}
        slider(R.string.home_now_playing_y,{current().y},400,0,true){save(current().copy(y=it))}
        slider(R.string.home_now_playing_scale,{current().scale},75,75){save(current().copy(scale=it))}
        slider(R.string.home_now_playing_width,{current().width},115,85){save(current().copy(width=it))}
        slider(R.string.home_now_playing_opacity,{current().opacity},100,0){save(current().copy(opacity=it))}
        slider(R.string.home_now_playing_main_opacity,{current().mainOpacity},100,0){save(current().copy(mainOpacity=it))}
        slider(R.string.home_now_playing_radius,{current().cornerRadius},30,0,plain=true){save(current().copy(cornerRadius=it))}
        slider(R.string.home_now_playing_focus_opacity,{current().focusOpacity},100,0,focusPreview=true){save(current().copy(focusOpacity=it))}
        val colorButton=android.widget.Button(this).apply { isFocusable=true;isFocusableInTouchMode=true;textSize=13f }
        fun updateColorLabel(){colorButton.text=getString(R.string.home_now_playing_focus_color,String.format(java.util.Locale.ROOT,"#%06X",current().focusColor and 0xffffff))}
        updateColorLabel()
        colorButton.setOnFocusChangeListener{_,focused->mediaOverlay.previewFocus(focused)}
        colorButton.setOnClickListener{editNowPlayingFocusColor(current,::save,::updateColorLabel)}
        content.addView(colorButton,LinearLayout.LayoutParams(-1,dp(38)));controls+=colorButton
        val visual=android.widget.CheckBox(this).apply {
            text=getString(R.string.home_now_playing_visualizer)
            isChecked=current().visualizer&&visualizer.permitted()
            isFocusable=true;isFocusableInTouchMode=true
        }
        content.addView(visual);controls+=visual
        fun refresh(){controls.forEach{it.visibility=if(current().enabled)View.VISIBLE else View.GONE}}
        enabled.setOnCheckedChangeListener{_,checked->save(current().copy(enabled=checked));refresh()}
        visual.setOnClickListener {
            if(visual.isChecked&&!visualizer.permitted()) {
                visual.isChecked=false
                mediaPermissionPending=true
                requestPermissions(arrayOf(android.Manifest.permission.RECORD_AUDIO),NOW_PLAYING_AUDIO_PERMISSION)
            } else save(current().copy(visualizer=visual.isChecked))
        }
        refresh()
        val panel=com.luncher.launcher.ui.LuncherAlertDialogBuilder(this)
            .setTitle(R.string.home_now_playing_title).setView(content).setPositiveButton(android.R.string.ok,null)
            .create()
        panel.setOnDismissListener {
            mediaDialog=null
            mediaColorDialog?.dismiss()
            mediaOverlay.previewFocus(false)
            mediaOverlay.preview(false)
        }
        mediaDialog=panel
        panel.show()
        panel.window?.apply {
            clearFlags(android.view.WindowManager.LayoutParams.FLAG_DIM_BEHIND)
            setGravity(Gravity.BOTTOM or Gravity.RIGHT)
            setLayout(minOf(dp(440),resources.displayMetrics.widthPixels/2),-2)
        }
        enabled.requestFocus()
    }
    private fun editNowPlayingFocusColor(current:()->com.luncher.domain.appearance.NowPlayingAppearance,
        save:(com.luncher.domain.appearance.NowPlayingAppearance)->Unit,updated:()->Unit) {
        val hsv=FloatArray(3)
        Color.colorToHSV(current().focusColor,hsv)
        fun dp(n:Int)=(n*resources.displayMetrics.density).toInt()
        val panel=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL;setPadding(dp(16),dp(6),dp(16),dp(8))}
        val sample=View(this)
        panel.addView(sample,LinearLayout.LayoutParams(-1,dp(28)))
        val hex=TextView(this)
        panel.addView(hex)
        fun redraw(){
            val color=Color.HSVToColor(hsv)
            sample.setBackgroundColor(color)
            hex.text=String.format(java.util.Locale.ROOT,"#%06X",color and 0xffffff)
        }
        for((index,label) in listOf(R.string.home_now_playing_focus_hue,R.string.home_now_playing_focus_saturation,R.string.home_now_playing_focus_value).withIndex()){
            panel.addView(TextView(this).apply{text=getString(label)})
            val seek=android.widget.SeekBar(this).apply{
                max=if(index==0)359 else 100
                progress=if(index==0)hsv[index].toInt() else (hsv[index]*100).toInt()
                keyProgressIncrement=1;isFocusable=true;isFocusableInTouchMode=true;contentDescription=getString(label)
                progressTintList=android.content.res.ColorStateList.valueOf(0xffff7043.toInt())
                thumbTintList=android.content.res.ColorStateList.valueOf(0xffff7043.toInt())
            }
            panel.addView(seek,LinearLayout.LayoutParams(-1,dp(34)))
            seek.setOnSeekBarChangeListener(object:android.widget.SeekBar.OnSeekBarChangeListener{
                override fun onProgressChanged(bar:android.widget.SeekBar,progress:Int,fromUser:Boolean){
                    if(!fromUser)return
                    hsv[index]=if(index==0)progress.toFloat() else progress/100f
                    save(current().copy(focusColor=Color.HSVToColor(hsv)));redraw();updated()
                }
                override fun onStartTrackingTouch(bar:android.widget.SeekBar)=Unit
                override fun onStopTrackingTouch(bar:android.widget.SeekBar)=Unit
            })
        }
        redraw()
        val dialog=com.luncher.launcher.ui.LuncherAlertDialogBuilder(this)
            .setTitle(R.string.home_now_playing_focus_color_title).setView(panel)
            .setNeutralButton(R.string.home_now_playing_focus_reset){_,_->
                save(current().copy(focusColor=0xffb0b0b0.toInt()));updated()
            }
            .setPositiveButton(android.R.string.ok,null).create()
        mediaColorDialog=dialog
        dialog.setOnDismissListener{mediaColorDialog=null;mediaOverlay.previewFocus(mediaDialog?.isShowing==true)}
        dialog.show()
        mediaOverlay.previewFocus(true)
        dialog.window?.apply{clearFlags(android.view.WindowManager.LayoutParams.FLAG_DIM_BEHIND);setGravity(Gravity.BOTTOM or Gravity.RIGHT);setLayout(minOf(dp(440),resources.displayMetrics.widthPixels/2),-2)}
    }

    override fun onRequestPermissionsResult(requestCode:Int,permissions:Array<out String>,grantResults:IntArray) {
        super.onRequestPermissionsResult(requestCode,permissions,grantResults)
        if(requestCode!=NOW_PLAYING_AUDIO_PERMISSION)return
        mediaPermissionPending=false
        val a=appearanceSettings.read()
        val granted=grantResults.firstOrNull()==android.content.pm.PackageManager.PERMISSION_GRANTED
        appearanceSettings.write(a.copy(topBar=a.topBar.copy(nowPlaying=a.topBar.nowPlaying.copy(visualizer=granted))))
        mediaDialog?.dismiss()
        editNowPlaying()
    }

    private fun openSettings() {
        window.decorView.removeCallbacks(ownAnimations)
        window.setWindowAnimations(R.style.Animation_Luncher_Home_UnderPanel)
        SettingsActivity.openControlCenter(this)
    }

    // The Menu key opens the settings too, on remotes that have one; the top bar's entry is the
    // way on those that don't. On release, and only for a press that started here: not the end
    // of a press that closed something else.
    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        if (keyCode != KeyEvent.KEYCODE_MENU) return super.onKeyDown(keyCode, event)
        event.startTracking()
        return true
    }

    override fun onKeyUp(keyCode: Int, event: KeyEvent): Boolean {
        if (keyCode != KeyEvent.KEYCODE_MENU) return super.onKeyUp(keyCode, event)
        if (event.isTracking && !event.isCanceled) openSettings()
        return true
    }

    // Back on Android 15 (API 35) and older; onCreate handles Android 16, which lint doesn't see.
    // Deprecated, but its replacements need AndroidX (OnBackPressedCallback) or API 33
    // (OnBackInvokedCallback). Doesn't call super, which would close the home screen.
    @SuppressLint("GestureBackNavigation")
    @Deprecated("Deprecated in Java")
    override fun onBackPressed() = move.back()
}

/** How long after the home screen is back its window has its own animations again, in ms: Android's transition starts well within it. */
private const val OWN_ANIMATIONS_AFTER = 1000L
