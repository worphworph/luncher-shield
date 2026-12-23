package com.luncher.launcher

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.os.Handler
import android.os.Looper
import com.luncher.domain.appearance.AppearanceSettings
import com.luncher.domain.apps.AppArrangements
import com.luncher.domain.apps.AppCustomizations
import com.luncher.domain.apps.AppInfoScreen
import com.luncher.domain.apps.AppImages
import com.luncher.domain.apps.InstalledApps
import com.luncher.domain.apps.LayoutProfiles
import com.luncher.launcher.apps.PreferencesLayoutProfiles
import com.luncher.domain.apps.VpnShortcut
import com.luncher.domain.apps.VpnStatus
import com.luncher.launcher.apps.PreferencesVpnShortcut
import com.luncher.launcher.apps.AndroidVpnStatus
import com.luncher.domain.apps.PreparedTileImages
import com.luncher.domain.apps.PreparedTiles
import com.luncher.domain.clock.Clock
import com.luncher.domain.jobs.Jobs
import com.luncher.domain.pictures.FolderPictures
import com.luncher.domain.pictures.PictureImages
import com.luncher.domain.pictures.PictureImport
import com.luncher.domain.pictures.Pictures
import com.luncher.domain.pictures.PreparedPictures
import com.luncher.domain.pictures.ReceivedPictures
import com.luncher.domain.wallpaper.Wallpaper
import com.luncher.domain.wallpaper.WallpaperFrost
import com.luncher.launcher.appearance.PreferencesAppearanceSettings
import com.luncher.launcher.apps.BannerImages
import com.luncher.launcher.apps.CachedBannerImages
import com.luncher.launcher.apps.FilePreparedTiles
import com.luncher.launcher.apps.PackageManagerAppInfoScreen
import com.luncher.launcher.apps.PackageManagerInstalledApps
import com.luncher.launcher.apps.PreferencesAppArrangements
import com.luncher.launcher.apps.PreferencesAppCustomizations
import com.luncher.launcher.clock.AndroidClock
import com.luncher.launcher.home.HomeGraph
import com.luncher.launcher.jobs.BackgroundThreadJobs
import com.luncher.launcher.outside.OutsideCalls
import com.luncher.launcher.pictures.CachedPictureImages
import com.luncher.launcher.pictures.FilePictureImages
import com.luncher.launcher.pictures.FilesPictures
import com.luncher.launcher.pictures.MediaFolderPictures
import com.luncher.launcher.pictures.WorkingCopyImages
import com.luncher.launcher.settings.SettingsGraph
import com.luncher.launcher.wallpaper.BlurredWallpaperFrost
import com.luncher.launcher.wallpaper.FileStoredWallpaper

/**
 * Composition root: the only place that creates adapters and decides which implementation
 * backs each domain port. It gives every feature the ports that feature declares it needs.
 * Everything is created on first use, so startup only pays for what the first screen needs. See
 * docs/ARCHITECTURE.md.
 *
 * Open so instrumented tests can replace single ports with fakes (`object : AppGraph(app) {
 * override … }`) and install the result as [LuncherApplication.graph]; see docs/TESTING.md.
 */
open class AppGraph(context: Context) : HomeGraph, SettingsGraph {

    protected val appContext: Context = context.applicationContext

    private val externalSources by lazy { com.luncher.launcher.pictures.ExternalOriginalSources(appContext, jobs, outsideCalls) }
    override val originalGraphicsFolder: com.luncher.domain.pictures.OriginalGraphicsFolder<Uri> get() = externalSources

    override val focusPictures: Pictures get() = pictures
    private val optimizedWallpapers by lazy { com.luncher.launcher.pictures.OptimizedWallpaperImages(appContext, externalSources) }
    override val focusImages: PictureImages<Bitmap> get() = optimizedWallpapers
    override val logoImages: PictureImages<Bitmap> by lazy { com.luncher.launcher.pictures.FilePictureImages(appContext, transparent = true, externalSources = externalSources) }
    override val wallpaperOptimizer: com.luncher.domain.pictures.WallpaperPreparation get() = optimizedWallpapers
    override val focusJobs: Jobs get() = jobs
    override val focusFrost: WallpaperFrost<Bitmap> by lazy { BlurredWallpaperFrost() }

    override val layoutProfiles: LayoutProfiles by lazy { PreferencesLayoutProfiles(appContext) }
    override val vpnShortcut: VpnShortcut by lazy { PreferencesVpnShortcut(appContext) }
    override val vpnStatus: VpnStatus by lazy { AndroidVpnStatus(appContext) }

    override val realDebrid: com.luncher.domain.accounts.RealDebridAccount by lazy { com.luncher.launcher.accounts.AndroidRealDebridAccount(appContext) }

    override val installedApps: InstalledApps by lazy { PackageManagerInstalledApps(appContext) }

    override val iconPacks: com.luncher.domain.apps.IconPacks<Bitmap> by lazy { com.luncher.launcher.apps.AndroidIconPacks(appContext) }

    override val appArrangements: AppArrangements by lazy { PreferencesAppArrangements(appContext) }

    override val appCustomizations: AppCustomizations by lazy {
        PreferencesAppCustomizations(appContext).also { preferences ->
            // Upgrade: keep existing choices, including those on hidden apps, without copying entire packs.
            val existing = preferences.read().values.mapNotNull { value ->
                value.image?.takeIf { it.useAppIcon }?.let { image ->
                    val pkg = image.iconPackage
                    val name = image.iconDrawable
                    if (pkg != null && name != null) pkg to name else null
                }
            }.distinct()
            if (existing.isNotEmpty()) jobs.run(com.luncher.domain.jobs.JobPriority.PICTURE_SCREENS) {
                existing.forEach { (pkg, name) -> iconPacks.saveIcon(pkg, name) }
            }
        }
    }

    override val appInfoScreen: AppInfoScreen by lazy { PackageManagerAppInfoScreen(appContext) }

    /** The apps' own images on their tiles, kept for the next start; a picture of the library on a tile is prepared ([preparedTileImages]). */
    override val appImages: AppImages<Bitmap> by lazy { CachedBannerImages(appContext, BannerImages(appContext), jobs) }

    /** An app's own image, for the tile banner picker: drawn at its preview's size, never kept, so the tiles' kept images stay as they are. */
    override val appBanners: AppImages<Bitmap> by lazy { BannerImages(appContext) }
    override val paletteAppImages: AppImages<Bitmap> by lazy { BannerImages(appContext, sampleOnly = true) }

    /**
     * The tiles' pictures of the library, prepared ahead from their working copies and kept, so the
     * home screen only reads them: one for the process, so the preparing goes on when a screen
     * stops, and the tile banner picker's Save and the home screen prepare through the same.
     */
    override val preparedTileImages: PreparedTileImages<Bitmap> by lazy {
        PreparedTileImages(preparedPictures, preparedTiles, jobs) { Handler(Looper.getMainLooper()).post(it) }
    }

    /** The prepared tiles' files, which [preparedTileImages] keeps, and the tile banner picker's preview makes a draft's tile through. */
    override val preparedTiles: PreparedTiles<Bitmap> by lazy { FilePreparedTiles(appContext, externalSources = externalSources) }

    /** The background thread, for the adapters' and screens' jobs; open so a test can run them when it says. */
    override val jobs: Jobs by lazy { BackgroundThreadJobs() }

    /**
     * The threads for calls into another app that may never return: one for the process, so its
     * bound on them holds for every adapter that makes such calls. Protected for the instrumented
     * tests' graphs, which make those adapters on their own folders.
     */
    protected val outsideCalls: OutsideCalls by lazy { OutsideCalls() }

    override val clock: Clock by lazy { AndroidClock(appContext) }

    override val appearanceSettings: AppearanceSettings by lazy { PreferencesAppearanceSettings(appContext) }

    /** The picture library: both ports on the same files and index. */
    private val library by lazy { FilesPictures(appContext, jobs, outsideCalls, externalSources = externalSources) }

    override val pictures: Pictures by lazy { library }

    override val pictureImport: PictureImport<Uri> get() = library

    /** The shared pictures being added, through [pictureImport]: one for the process, which every window after a share shows. */
    override val receivedPictures: ReceivedPictures<Uri> by lazy { ReceivedPictures(pictureImport) }

    override val folderPictures: FolderPictures<Uri, Bitmap> by lazy { MediaFolderPictures(appContext, jobs, externalSources = externalSources) }

    /**
     * The working copies, on the library's files: what the screens draw pictures from. Each one made
     * tells the library whether its picture is see-through, which it keeps.
     */
    private val workingCopies by lazy { WorkingCopyImages(appContext, onMade = { picture, seeThrough -> library.made(picture, seeThrough) }, externalSources = externalSources) }

    override val pictureImages: PictureImages<Bitmap> by lazy { workingCopies }
    override val paletteImages: PictureImages<Bitmap> get() = logoImages

    /** Drawn from the working copies, a see-through picture's left clear, to show over the list's row. */
    override val thumbnails: PictureImages<Bitmap> by lazy { CachedPictureImages(appContext, workingCopies.keepingSeeThrough) }

    override val preparedPictures: PreparedPictures by lazy { workingCopies }

    /**
     * The wallpaper, kept in its own file at the screen's size and drawn from the original picture,
     * not its working copy, as it's stored for good: the thumbnails' cache keeps none of it. Its
     * frosted copy, for the Frosted tiles, is kept in the same file.
     */
    override val wallpaper: Wallpaper<Bitmap> by lazy {
        Wallpaper(FileStoredWallpaper(appContext), FilePictureImages(appContext, externalSources = externalSources), BlurredWallpaperFrost(), appearanceSettings, jobs) {
            Handler(Looper.getMainLooper()).post(it)
        }
    }
}
