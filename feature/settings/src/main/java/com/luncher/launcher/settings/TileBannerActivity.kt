package com.luncher.launcher.settings

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.drawable.BitmapDrawable
import android.os.Build
import android.os.Bundle
import android.view.View
import android.widget.TextView
import android.window.OnBackInvokedDispatcher
import com.luncher.domain.apps.ArrangedApps
import com.luncher.domain.apps.Banner
import com.luncher.domain.apps.HomeApp
import com.luncher.domain.apps.LaunchableApp
import com.luncher.domain.apps.TileBackdrop
import com.luncher.domain.apps.TileFocusShape
import com.luncher.domain.apps.TileImage
import com.luncher.domain.apps.TileImageContext
import com.luncher.domain.apps.TileImageOption
import com.luncher.domain.apps.TileLook
import com.luncher.domain.apps.TileLighting
import com.luncher.domain.apps.bannerFor
import com.luncher.domain.apps.homeApps
import com.luncher.domain.apps.ownBanner
import com.luncher.domain.apps.tileImageOptions
import com.luncher.domain.layout.TilePlace
import com.luncher.domain.pictures.Picture
import com.luncher.domain.pictures.PictureId
import com.luncher.domain.pictures.choosing
import com.luncher.launcher.ui.WorkingDialog
import com.luncher.launcher.ui.homeTileSize
import com.luncher.launcher.ui.styleScreen
import java.util.Locale

/**
 * The tile banner picker, full-screen, opened from a tile's menu on the home screen ([intent]):
 * where a picture of the library is chosen for one app's tile, in place of its own banner, and
 * framed. The background editor's layout and parts, with a tile in place of the home screen: at
 * the end, the pictures to choose from, in their container: Original banner (no picture), the
 * library's pictures by name, and Add from folder, a hint above them; at the start, a preview of
 * the app's tile with the chosen image, at rest and focused, as the home screen will show it at the
 * tile's place there, which the home screen gives ([intent]), the app's name below it, the
 * tile image's options as fields, two a row (Fit, Position; then the tile's look, Backdrop and
 * Focus, dimmed but for a see-through picture), and Save with Delete all beside it. Mirrored in a
 * right-to-left language, like the other settings screens; the preview's content isn't.
 *
 * What the user changes is a draft, as in the background editor: OK on a picture chooses it, OK on
 * an option opens its values in a list beside its field ([OptionList]), the preview following; a
 * picture chosen shows as it is, in the middle, its fit kept, the stored one as it's stored, the
 * tile's look kept whichever is chosen; the values offered are those that move the picture in a
 * tile's shape ([TileImageContext]), and a look changed where it's dimmed is no change. Nothing
 * is stored until Save, which stores the choice at once, through the per-app port, then prepares
 * the tile's picture for the home screen, at its tiles' size, behind a window that shows for half
 * a second at least, and closes once it's done, so the home screen reads the tile as it comes
 * back; a choice whose tile is prepared already (another backdrop, drawn live) closes at once.
 * Original banner saved takes the picture off the tile, and closes at once. Back with the draft changed asks first;
 * Back, or Home, leaves the tile as it was. A picture another tile or the wallpaper uses can be
 * chosen too.
 *
 * Rename, Delete and Delete all are the background editor's ([PictureActions]): Delete all deletes
 * the whole library. The app is found among the installed apps as the picker starts, and again
 * while they change; gone (uninstalled), the picker closes.
 */
class TileBannerActivity : Activity() {

    private lateinit var lightingEntry: android.widget.Button
    private lateinit var iconCornerPanel: android.widget.LinearLayout
    private lateinit var iconBackgroundButton: android.widget.Button
    private lateinit var iconScaleLabel: TextView
    private lateinit var iconScaleSlider: android.widget.SeekBar
    private lateinit var backgroundOpacityLabel: TextView
    private lateinit var backgroundOpacitySlider: android.widget.SeekBar
    private lateinit var backgroundCornerLabel: TextView
    private lateinit var backgroundCornerSlider: android.widget.SeekBar

    private val settings by lazy { graph.appearanceSettings }
    private val pictures by lazy { graph.pictures }
    private val installedApps by lazy { graph.installedApps }
    private val arrangements by lazy { graph.appArrangements }
    private val customizations by lazy { graph.appCustomizations }
    private val tileImages by lazy { graph.preparedTileImages }
    private val theme by lazy {
        ScreenTheme(settings) {
            checkNotNull(window).styleScreen(it)
            list.style(it)
        }
    }

    /** Which app's tile, from the intent. */
    private lateinit var launchable: LaunchableApp

    /** The app as last read, with what's stored for it. */
    private lateinit var app: HomeApp

    /** The image stored for the app's tile, as last read: no picture for its own banner. */
    private val stored: TileImage get() = app.customization.image ?: TileImage(null)

    /** The image as the user has chosen it so far, stored only on Save. */
    private lateinit var draft: PictureDraft<TileImage, TileImageContext>

    private lateinit var preview: TilePreviewView
    private lateinit var name: TextView
    private lateinit var list: LibraryList
    private lateinit var save: View
    private lateinit var deleteAll: View
    private lateinit var options: OptionGrid<TileImage, TileImageContext, TileImageOption<*>>

    /** The window while the tile saved is prepared: made the first time Save waits. */
    private var saving: WorkingDialog? = null

    /** The library as it shows, and renaming and deleting its pictures. */
    private val actions by lazy { PictureActions(this, pictures, settings, graph.wallpaper, installedApps, arrangements, customizations, { theme.roles }, ::deleted) }
    private val library get() = actions.library

    /** The pictures not prepared for this screen, prepared at its start, while a window says so. */
    private val preparing by lazy {
        PicturePreparing(this, graph.preparedPictures, graph.jobs, { theme.roles }, { if (started) showLibrary() }, ::finish)
    }

    /** Whether it opened on an app it found: else it closes at once, and its lifecycle does nothing. */
    private var opened = false
    private var started = false

    private val showLibrary: () -> Unit = { showLibrary() }

    // Installed, updated or removed while it shows: the app as it is now, or closed if it's gone.
    private val showApp: () -> Unit = { if (readApp()) show() }

    /** What's done on the list: OK chooses, a long press offers Rename and Delete. */
    private val listener = object : LibraryList.Listener {
        override fun chosen(picture: PictureId?) = choose(picture)

        override fun longPressed(picture: Picture) = actions.offer(picture)

        /**
         * Add from folder added [chosen] (or found it there already): chosen, and focused as the
         * list shows next; or added several (Add all): the first of them in the list focused, none
         * chosen.
         */
        override fun added(chosen: PictureId?) {
            if (chosen != null) choose(chosen)
            if (started) showLibrary()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        launchable = intent.app() ?: return finish()
        if (!readApp()) return
        opened = true
        setContentView(R.layout.settings_tile_banner_activity)
        preview = findViewById(R.id.settings_tile_banner_preview)
        // The app's tile twice, at rest and focused, side by side; gone where they'd be too small to show
        // anything, the app's name then on the title's line.
        val least = resources.getDimensionPixelSize(R.dimen.settings_pictures_preview_least)
        name = findViewById(R.id.settings_tile_banner_name)
        findViewById<PictureStartColumn>(R.id.settings_tile_banner_start).hold(preview, least, name) { preview.shape() }

        // Its picture's shape is known once the library is read, as it starts (showLibrary).
        draft = PictureDraft(
            this,
            savedInstanceState,
            stored,
            { stored },
            ::contextOf,
            TileImage::offeredIn,
            TileImage::counted,
            TileImageState,
            getString(R.string.settings_tile_banner_discard_text),
        ) { theme.roles }

        options = OptionGrid(
            findViewById(R.id.settings_picture_editor_options),
            tileImageOptions,
            TileImageLabels,
            { draft.value },
            { draft.context },
            { theme.roles },
        ) { changed -> setDraft(changed) }
        findViewById<GraphicDimSlider>(R.id.settings_graphic_dim).changed = { setDraft(draft.value.copy(dim = it)) }
        findViewById<TextView>(R.id.settings_image_quality).setOnClickListener {
            pickBannerQuality(draft.value.qualityOverride) { setDraft(draft.value.copy(qualityOverride = it)) }
        }
        val dimControl = findViewById<GraphicDimSlider>(R.id.settings_graphic_dim)
        val controls = dimControl.parent as android.widget.LinearLayout
        iconCornerPanel = android.widget.LinearLayout(this).apply { orientation = android.widget.LinearLayout.VERTICAL }
        iconBackgroundButton = android.widget.Button(this).apply { setOnClickListener { chooseIconBackground() } }
        iconScaleLabel = TextView(this)
        iconScaleSlider = android.widget.SeekBar(this).apply {
            max = 35
            keyProgressIncrement = 1
            tag = "icon_size_slider"
            isFocusable = true
            contentDescription = getString(R.string.settings_icon_scale_accessibility)
            setOnSeekBarChangeListener(object : android.widget.SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(bar: android.widget.SeekBar?, progress: Int, fromUser: Boolean) {
                    if (fromUser) {
                        val value = draft.value
                        setDraft(if (value.iconBackgroundColor == null) value.copy(bareIconScale = (25 + progress * 5).coerceIn(25, 200))
                            else value.copy(iconScale = (25 + progress * 5).coerceIn(25, 200)))
                    }
                }
                override fun onStartTrackingTouch(bar: android.widget.SeekBar?) = Unit
                override fun onStopTrackingTouch(bar: android.widget.SeekBar?) = Unit
            })
        }
        backgroundOpacityLabel = TextView(this)
        backgroundOpacitySlider = android.widget.SeekBar(this).apply {
            max = 100
            keyProgressIncrement = 5
            isFocusable = true
            contentDescription = getString(R.string.settings_icon_background_opacity_accessibility)
            setOnSeekBarChangeListener(object : android.widget.SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(bar: android.widget.SeekBar?, progress: Int, fromUser: Boolean) {
                    if (!fromUser) return
                    val color = draft.value.iconBackgroundColor ?: return
                    val alpha = ((100 - progress) * 255 + 50) / 100
                    setDraft(draft.value.copy(iconBackgroundColor = (color and 0xFFFFFF) or (alpha shl 24)))
                }
                override fun onStartTrackingTouch(bar: android.widget.SeekBar?) = Unit
                override fun onStopTrackingTouch(bar: android.widget.SeekBar?) = Unit
            })
        }
        backgroundCornerLabel = TextView(this)
        backgroundCornerSlider = android.widget.SeekBar(this).apply {
            max = 50
            keyProgressIncrement = 2
            isFocusable = true
            contentDescription = getString(R.string.settings_icon_background_corner_accessibility)
            setOnSeekBarChangeListener(object : android.widget.SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(bar: android.widget.SeekBar?, progress: Int, fromUser: Boolean) {
                    if (fromUser) setDraft(draft.value.copy(iconBackgroundCorner = progress))
                }
                override fun onStartTrackingTouch(bar: android.widget.SeekBar?) = Unit
                override fun onStopTrackingTouch(bar: android.widget.SeekBar?) = Unit
            })
        }
        iconCornerPanel.addView(iconBackgroundButton)
        iconCornerPanel.addView(backgroundOpacityLabel)
        iconCornerPanel.addView(backgroundOpacitySlider)
        iconCornerPanel.addView(backgroundCornerLabel)
        iconCornerPanel.addView(backgroundCornerSlider)
        iconCornerPanel.addView(iconScaleLabel)
        iconCornerPanel.addView(iconScaleSlider)
        controls.addView(iconCornerPanel, controls.indexOfChild(dimControl) + 1)
        lightingEntry = android.widget.Button(this).apply {
            tag = "tile_lighting_entry"
            isFocusable = true
            setOnClickListener { chooseLighting() }
        }
        controls.addView(lightingEntry, controls.indexOfChild(dimControl) + 2)

        save = findViewById(R.id.settings_picture_editor_save)
        save.setOnClickListener { save() }
        deleteAll = findViewById(R.id.settings_picture_editor_delete_all)
        deleteAll.setOnClickListener {
            // Delete all is dimmed then, with nothing left to delete.
            actions.confirmDeleteAll { save.requestFocus() }
        }

        val thumbnailWidth = resources.getDimensionPixelSize(R.dimen.settings_pictures_thumbnail_width)
        val thumbnailHeight = resources.getDimensionPixelSize(R.dimen.settings_pictures_thumbnail_height)
        list = LibraryList(
            this,
            findViewById(R.id.settings_pictures_column),
            getString(R.string.settings_tile_banner_original),
            BitmapDrawable(resources, graph.appBanners.render(app, ownBanner(app), thumbnailWidth, thumbnailHeight)),
            graph.thumbnails,
            graph.jobs,
            { theme.roles },
            listener,
            LibraryList.Alternate(
                getString(if (app.launchable.isFolder) R.string.settings_folder_square_icon else R.string.settings_tile_banner_app_icon),
                BitmapDrawable(resources, graph.appBanners.render(app, Banner.IconOnly, thumbnailWidth, thumbnailHeight)),
            ) { chooseIcon() },
            compactFilenames = true,
        )

        preview.drawWith(graph.appBanners, graph.preparedTiles, graph.wallpaper, graph.jobs, intent.place())
        show()
        window.styleScreen(theme.roles)
        list.style(theme.roles)
        // Android 16 (API 36) on, for apps targeting it, sends Back here, not to onBackPressed.
        if (Build.VERSION.SDK_INT >= 36) {
            onBackInvokedDispatcher.registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_DEFAULT) { draft.back(::finish) }
        }
    }

    // Back on Android 15 (API 35) and older; onCreate handles Android 16, which lint doesn't see.
    // Deprecated, but its replacements need AndroidX (OnBackPressedCallback) or API 33
    // (OnBackInvokedCallback). Doesn't call super: the draft closes the picker when it should.
    @SuppressLint("GestureBackNavigation")
    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (opened) draft.back(::finish) else finish()
    }

    override fun onStart() {
        super.onStart()
        if (!opened) return
        // Uninstalled while another screen covered it: closed.
        if (!readApp()) return
        theme.start()
        started = true
        installedApps.addListener(showApp)
        pictures.addListener(showLibrary)
        preview.style(settings.read())
        preview.start()
        showLibrary()
    }

    override fun onStop() {
        super.onStop()
        if (!started) return
        theme.stop()
        started = false
        installedApps.removeListener(showApp)
        pictures.removeListener(showLibrary)
        iconPicker?.close()
        iconPicker = null
        list.stop()
        preview.stop()
        preparing.stop()
    }

    override fun onDestroy() {
        super.onDestroy()
        if (!opened) return
        options.closeLists()
        draft.dismiss()
        actions.dismiss()
        preparing.dismiss()
        saving?.dismiss()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        if (opened) draft.save(outState)
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        @Suppress("DEPRECATION")
        super.onActivityResult(requestCode, resultCode, data)
        if (opened) list.result(requestCode, resultCode, data)
    }

    /** The installed apps as the user set them up, shown and hidden, each with what's stored for it. */
    private fun arranged(): ArrangedApps =
        homeApps(installedApps.tvApps(), packageName, arrangements.read(), customizations.read(), Locale.getDefault())

    /** The app as it is now, shown or hidden; false, and the picker closing, if it isn't installed. */
    private fun readApp(): Boolean {
        val arranged = arranged()
        val app = (arranged.shown + arranged.hidden).firstOrNull { it.launchable == launchable }
        if (app == null) {
            finish()
            return false
        }
        this.app = app
        return true
    }

    /**
     * Chooses [picture] in the draft ([choosing]): the stored picture as it's stored, another one
     * as it is, in the middle, its fit kept; null, the app's own banner.
     */
    private fun choose(picture: PictureId?) = setDraft(draft.value.choosing(picture, stored).copy(useAppIcon = false, iconPackage = null, iconDrawable = null))

    private var iconPicker: IconSourcePicker? = null

    /** Choose sources separately, automatically discovering packs every time the picker opens. */
    private fun chooseIcon() {
        iconPicker?.close()
        iconPicker = IconSourcePicker(this, app.launchable, graph.iconPacks, graph.jobs, isUsed = { pkg, name ->
            val current = draft.value
            (current.useAppIcon && current.iconPackage == pkg && current.iconDrawable == name) ||
                customizations.read().values.any { value ->
                    value.image?.let { it.useAppIcon && it.iconPackage == pkg && it.iconDrawable == name } == true
                }
        }) { pkg, drawable ->
            setDraft(TileImage(null, useAppIcon = true, dim = draft.value.dim,
                iconPackage = pkg, iconCorner = draft.value.iconCorner, iconBackgroundColor = draft.value.iconBackgroundColor,
                iconScale = draft.value.iconScale, iconBackgroundCorner = draft.value.iconBackgroundCorner, iconDrawable = drawable, bareIconScale = draft.value.bareIconScale, lighting = draft.value.lighting))
        }.also { it.show() }
    }

    /** A remote-friendly full color palette, with an explicit no-background choice. */
    private fun chooseIconBackground() {
        val hsv = FloatArray(3)
        val initialColor = draft.value.iconBackgroundColor ?: android.graphics.Color.DKGRAY
        val alpha = android.graphics.Color.alpha(initialColor)
        android.graphics.Color.colorToHSV(initialColor, hsv)
        val panel = android.widget.LinearLayout(this).apply {
            orientation = android.widget.LinearLayout.VERTICAL
            val padding = (24 * resources.displayMetrics.density).toInt()
            setPadding(padding, padding, padding, padding)
        }
        val sample = View(this)
        panel.addView(sample, android.widget.LinearLayout.LayoutParams(-1, (48 * resources.displayMetrics.density).toInt()))
        val hex = TextView(this)
        panel.addView(hex)
        fun redraw() {
            val color = android.graphics.Color.HSVToColor(alpha, hsv)
            sample.setBackgroundColor(color)
            hex.text = String.format(Locale.ROOT, "#%06X", color and 0xFFFFFF)
        }
        val labels = listOf(R.string.settings_accent_hue, R.string.settings_accent_saturation, R.string.settings_accent_brightness)
        for (i in labels.indices) {
            panel.addView(TextView(this).apply { setText(labels[i]) })
            panel.addView(android.widget.SeekBar(this).apply {
                max = if (i == 0) 359 else 100
                progress = (if (i == 0) hsv[i] else hsv[i] * 100).toInt()
                keyProgressIncrement = 1
                isFocusable = true
                contentDescription = getString(labels[i])
                setOnSeekBarChangeListener(object : android.widget.SeekBar.OnSeekBarChangeListener {
                    override fun onStartTrackingTouch(bar: android.widget.SeekBar?) = Unit
                    override fun onStopTrackingTouch(bar: android.widget.SeekBar?) = Unit
                    override fun onProgressChanged(bar: android.widget.SeekBar?, progress: Int, fromUser: Boolean) {
                        hsv[i] = if (i == 0) progress.toFloat() else progress / 100f
                        redraw()
                    }
                })
            }, android.widget.LinearLayout.LayoutParams(-1, -2))
        }
        redraw()
        com.luncher.launcher.ui.LuncherAlertDialogBuilder(this).setTitle(R.string.settings_icon_background).setView(panel)
            .setNegativeButton(android.R.string.cancel, null)
            .setNeutralButton(R.string.settings_icon_background_remove) { _, _ -> setDraft(draft.value.copy(iconBackgroundColor = null)) }
            .setPositiveButton(android.R.string.ok) { _, _ -> setDraft(draft.value.copy(iconBackgroundColor = android.graphics.Color.HSVToColor(alpha, hsv))) }
            .show()
    }

    /** A compact dialog with the actual tile preview above the remote-adjustable values. */
    private fun chooseLighting() {
        val image = draft.value
        val icon = image.useAppIcon && image.picture == null
        var selected = image.lighting
        val panel = android.widget.LinearLayout(this).apply { orientation = android.widget.LinearLayout.VERTICAL }
        val sample = TilePreviewView(this, null)
        sample.tag = "tile_lighting_preview"
        val previewHeight = minOf((190 * resources.displayMetrics.density).toInt(),
            (resources.displayMetrics.heightPixels * .31f).toInt()).coerceAtLeast(1)
        panel.addView(sample, android.widget.LinearLayout.LayoutParams(-1, previewHeight))
        sample.useLightingStage()
        sample.drawWith(graph.appBanners, graph.preparedTiles, graph.wallpaper, graph.jobs, intent.place())
        sample.style(settings.read())
        sample.show(app, image)
        sample.start()
        val fields = TileLightingControls(this)
        // Keep the shared preview above the five sliders. Smaller displays can scroll only the
        // controls in this same dialog, rather than opening a second parameter window.
        val fieldScroll = object : android.widget.ScrollView(this) {
            override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
                val cap = (resources.displayMetrics.heightPixels * .53f).toInt().coerceAtLeast(1)
                val available = if (View.MeasureSpec.getMode(heightMeasureSpec) == View.MeasureSpec.UNSPECIFIED)
                    cap else minOf(cap, View.MeasureSpec.getSize(heightMeasureSpec))
                super.onMeasure(widthMeasureSpec, View.MeasureSpec.makeMeasureSpec(available, View.MeasureSpec.AT_MOST))
            }
        }.apply { isFillViewport = false; addView(fields) }
        panel.addView(fieldScroll, android.widget.LinearLayout.LayoutParams(-1, -2))
        fields.show(selected, icon)
        fields.changed = {
            selected = it
            fields.show(selected, icon)
            sample.show(app, image.copy(lighting = selected))
        }
        com.luncher.launcher.ui.LuncherAlertDialogBuilder(this)
            .setTitle(R.string.settings_tile_lighting_title)
            .setView(panel)
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(android.R.string.ok) { _, _ -> setDraft(draft.value.copy(lighting = selected)) }
            .create().also { dialog ->
                dialog.setOnDismissListener { sample.stop() }
                dialog.show()
                // Only the lighting editor grows; ordinary popups retain their existing size.
                val metrics = resources.displayMetrics
                if (metrics.widthPixels > metrics.heightPixels) {
                    val desiredWidth = minOf((metrics.widthPixels * .65f).toInt(),
                        (720 * metrics.density).toInt())
                    dialog.window?.let { win ->
                        fun enlargeIfNeeded() {
                            if (dialog.isShowing && win.decorView.width in 1 until desiredWidth) {
                                win.setLayout(desiredWidth, android.view.ViewGroup.LayoutParams.WRAP_CONTENT)
                            }
                        }
                        if (win.decorView.width > 0) enlargeIfNeeded()
                        else win.decorView.addOnLayoutChangeListener(object : View.OnLayoutChangeListener {
                            override fun onLayoutChange(v: View, l: Int, t: Int, r: Int, b: Int,
                                oldL: Int, oldT: Int, oldR: Int, oldB: Int) {
                                v.removeOnLayoutChangeListener(this)
                                enlargeIfNeeded()
                            }
                        })
                    }
                }
            }
    }

    private fun setDraft(image: TileImage) {
        if (draft.set(image)) show()
    }

    /**
     * What filling a tile cuts from [picture], and whether it's see-through (known once its working
     * copy is made, which the library tells); unknown without a picture, or before the library is read.
     */
    private fun contextOf(picture: PictureId?): TileImageContext {
        val shown = library.pictures.firstOrNull { it.id == picture } ?: return TileImageContext.UNKNOWN
        return TileImageContext.of(shown.width, shown.height, shown.seeThrough == true)
    }

    /** The draft as the options, the preview and the check beside its picture show it; the app's name; Delete all dimmed without pictures. */
    private fun show() {
        options.show()
        findViewById<GraphicDimSlider>(R.id.settings_graphic_dim).show(draft.value.dim)
        iconCornerPanel.visibility = if (draft.value.useAppIcon && draft.value.picture == null) View.VISIBLE else View.GONE
        val background = draft.value.iconBackgroundColor
        iconBackgroundButton.text = if (background == null) getString(R.string.settings_icon_background_off) else getString(R.string.settings_icon_background_color, String.format(Locale.ROOT, "#%06X", background and 0xFFFFFF))
        iconScaleLabel.visibility = View.VISIBLE
        iconScaleSlider.visibility = View.VISIBLE
        val scale = if (background == null) draft.value.bareIconScale else draft.value.iconScale
        iconScaleSlider.progress = ((scale - 25 + 2) / 5).coerceIn(0, 35)
        iconScaleLabel.text = getString(if (background == null) R.string.settings_icon_bare_scale else R.string.settings_icon_scale, scale)
        val backgroundVisibility = if (background == null) View.GONE else View.VISIBLE
        backgroundOpacityLabel.visibility = backgroundVisibility
        backgroundOpacitySlider.visibility = backgroundVisibility
        val transparency = 100 - ((android.graphics.Color.alpha(background ?: -1) * 100 + 127) / 255)
        backgroundOpacitySlider.progress = transparency
        backgroundOpacityLabel.text = getString(R.string.settings_icon_background_opacity, transparency)
        backgroundCornerLabel.visibility = backgroundVisibility
        backgroundCornerSlider.visibility = backgroundVisibility
        backgroundCornerSlider.progress = draft.value.iconBackgroundCorner
        backgroundCornerLabel.text = getString(R.string.settings_icon_background_corner, draft.value.iconBackgroundCorner)
        lightingEntry.setText(if (draft.value.lighting.enabled) R.string.settings_tile_lighting_on else R.string.settings_tile_lighting_off)
        preview.show(app, draft.value)
        name.text = app.name
        val resolution = findViewById<TextView>(R.id.settings_tile_banner_resolution)
        val picture = library.pictures.firstOrNull { it.id == draft.value.picture }
        resolution.visibility = if (picture == null) View.GONE else View.VISIBLE
        findViewById<TextView>(R.id.settings_image_quality).apply {
            visibility = resolution.visibility
            showBannerQuality(draft.value.qualityOverride)
        }
        if (picture != null) {
            val size = homeTileSize(settings.read().tileGeometry, app.customization.placement)
            val drawing = com.luncher.domain.apps.TileDrawing(picture.id, draft.value.framing, draft.value.look.focus, size, draft.value.qualityOverride ?: settings.read().bannerQuality)
            val ready = graph.preparedTiles.whyPrepare(app.launchable, drawing) == null
            val pixels = graph.preparedTiles.actualSize(app.launchable, drawing) ?: drawing.renderSize
            resolution.text = getString(if (ready) R.string.settings_banner_pixels_ready else R.string.settings_banner_pixels_pending, picture.width, picture.height, pixels.width, pixels.height)
        }
        list.markChosen(draft.value.picture, draft.value.useAppIcon)
        val any = library.pictures.isNotEmpty()
        deleteAll.alpha = if (any) 1f else DIMMED
        deleteAll.isFocusable = any
        deleteAll.isFocusableInTouchMode = any
    }

    /**
     * The library as it is now, its pictures prepared first where they aren't; a draft's picture
     * deleted meanwhile is Original banner ([withoutDeleted]), and one still there has its shape
     * known now. The focus is placed once the draft shows, which decides what can take it.
     */
    private fun showLibrary() {
        // The tile's stored picture deleted takes it off the tile first: read as it is now.
        if (!readApp()) return
        val library = actions.read()
        val waiting = preparing.start(library.pictures)
        withoutDeleted { library.indexOf(it) < 0 }
        list.show(library, drawThumbnails = !waiting)
        show()
        list.placeFocus(draft.value.picture, draft.value.useAppIcon)
    }

    /**
     * Stores the draft for the app's tile, or closes at once if it's what's stored, as the picker
     * showed it (a stored position its picture doesn't offer showed as the middle, and draws the
     * same). Then the tile's picture, as stored, is prepared for the home screen's tiles, through
     * the process's [tileImages], which the home screen follows: while a window says so (half a
     * second at least), the picker closing once it's done, or can't be (the home screen tries
     * again). Where nothing is to be prepared (the tile is already, as for another backdrop; or
     * Original banner, which takes what was prepared away) it closes at once.
     */
    private fun save() {
        if (!draft.changed()) return finish()
        val arranged = arranged()
        val app = (arranged.shown + arranged.hidden).firstOrNull { it.launchable == launchable } ?: return finish()
        customizations.save(arranged.withImage(app, draft.value))
        // As stored, and as the home screen reads it.
        if (!readApp()) return
        val banner = bannerFor(this.app) as? Banner.Picture
        if (banner == null) {
            tileImages.forget(launchable)
            return finish()
        }
        val drawing = banner.drawing(homeTileSize(settings.read().tileGeometry, this.app.customization.placement), settings.read().bannerQuality)
        val waits = tileImages.save(launchable, drawing) { saving?.close { if (!isDestroyed) finish() } }
        if (!waits) return finish()
        val saving = saving ?: WorkingDialog(this, theme.roles).also { saving = it }
        saving.show(getString(R.string.settings_tile_banner_saving))
    }

    /**
     * After the pictures [ids] were deleted: the app as stored now (its tile's picture gone with
     * them), and the draft without its own.
     */
    private fun deleted(ids: Set<PictureId>) {
        if (!readApp()) return
        withoutDeleted { it in ids }
        show()
    }

    /**
     * The draft held again, its picture's shape as the library has it now ([PictureDraft.hold]),
     * without its picture if it's [gone]: Original banner, chosen as the list chooses it
     * ([choosing]), so if that was the tile's stored picture, deleted from the tile too, the draft
     * is what's stored now, its framing with it, and nothing is left to discard.
     */
    private fun withoutDeleted(gone: (PictureId) -> Boolean) {
        val picture = draft.value.picture
        draft.hold(if (picture != null && gone(picture)) draft.value.choosing(null, stored) else draft.value)
    }

    /** The draft in the instance state: its picture and framing, as every picture editor's, then its look. */
    private object TileImageState : DraftState<TileImage> {
        private const val BACKDROP = "draft_backdrop"
        private const val FOCUS = "draft_focus"

        override fun write(draft: TileImage, state: Bundle) {
            state.putChoice(draft)
            state.putString("draft_quality", draft.qualityOverride?.name)
            state.putBoolean("draft_app_icon", draft.useAppIcon)
            state.putInt("draft_dim", draft.dim)
            state.putInt("draft_icon_corner", draft.iconCorner)
            state.putString("draft_icon_package", draft.iconPackage)
            state.putString("draft_icon_drawable", draft.iconDrawable)
            draft.iconBackgroundColor?.let { state.putInt("draft_icon_background", it) }
            state.putInt("draft_icon_scale", draft.iconScale)
            state.putInt("draft_bare_icon_scale", draft.bareIconScale)
            state.putInt("draft_background_corner", draft.iconBackgroundCorner)
            state.putBoolean("draft_light_enabled", draft.lighting.enabled)
            state.putInt("draft_light_direction", draft.lighting.direction)
            state.putInt("draft_light_highlight", draft.lighting.highlight)
            state.putInt("draft_light_shadow", draft.lighting.shadow)
            state.putInt("draft_light_softness", draft.lighting.softness)
            state.putInt("draft_light_depth", draft.lighting.depth)
            state.putString(BACKDROP, draft.look.backdrop.name)
            state.putString(FOCUS, draft.look.focus.name)
        }

        override fun read(state: Bundle): TileImage? {
            val framing = state.choiceFraming() ?: return null
            val backdrop = enumIn<TileBackdrop>(state.getString(BACKDROP)) ?: return null
            val focus = enumIn<TileFocusShape>(state.getString(FOCUS)) ?: return null
            return TileImage(state.choicePicture(), framing, TileLook(backdrop, focus), state.getBoolean("draft_app_icon"), state.getInt("draft_dim").coerceIn(0, 100), state.getString("draft_icon_package"), state.getInt("draft_icon_corner", 16).coerceIn(0, 50), if (state.containsKey("draft_icon_background")) state.getInt("draft_icon_background") else null, state.getInt("draft_icon_scale", 80).coerceIn(25, 200), state.getInt("draft_background_corner", 16).coerceIn(0, 50), state.getString("draft_icon_drawable"), state.getInt("draft_bare_icon_scale", 100).coerceIn(25, 200), TileLighting.restored(state.getBoolean("draft_light_enabled"), state.getInt("draft_light_direction", TileLighting().direction), state.getInt("draft_light_highlight", TileLighting().highlight), state.getInt("draft_light_shadow", TileLighting().shadow), state.getInt("draft_light_softness", TileLighting().softness), state.getInt("draft_light_depth", TileLighting().depth)), qualityOverride = enumIn<com.luncher.domain.appearance.BannerQuality>(state.getString("draft_quality")))
        }
    }

    companion object {
        private const val EXTRA_PACKAGE = "com.luncher.launcher.settings.extra.TILE_PACKAGE"
        private const val EXTRA_ACTIVITY = "com.luncher.launcher.settings.extra.TILE_ACTIVITY"
        private const val EXTRA_PLACE = "com.luncher.launcher.settings.extra.TILE_PLACE"

        private const val DIMMED = 0.4f

        /**
         * Opens the picker for [app]'s tile, from another feature's screen (the home screen's tile
         * menu): the one way to start it, so which app it's for is passed as it expects; and where
         * the tile shows, [place], which its preview shows it at, or null where none is known (in
         * the screen's middle then).
         */
        fun intent(context: Context, app: LaunchableApp, place: TilePlace? = null): Intent =
            Intent(context, TileBannerActivity::class.java)
                .putExtra(EXTRA_PACKAGE, app.packageName)
                .putExtra(EXTRA_ACTIVITY, app.activityName)
                .apply { if (place != null) putExtra(EXTRA_PLACE, intArrayOf(place.x, place.y, place.screenWidth, place.screenHeight)) }

        private fun Intent.app(): LaunchableApp? {
            val packageName = getStringExtra(EXTRA_PACKAGE) ?: return null
            val activityName = getStringExtra(EXTRA_ACTIVITY) ?: return null
            return LaunchableApp(packageName, activityName)
        }

        private fun Intent.place(): TilePlace? {
            val place = getIntArrayExtra(EXTRA_PLACE)?.takeIf { it.size == 4 } ?: return null
            return TilePlace(place[0], place[1], place[2], place[3])
        }
    }
}
