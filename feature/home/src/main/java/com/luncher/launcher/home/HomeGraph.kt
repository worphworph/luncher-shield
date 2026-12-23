package com.luncher.launcher.home

import android.app.Activity
import android.graphics.Bitmap
import com.luncher.domain.appearance.AppearanceSettings
import com.luncher.domain.apps.AppArrangements
import com.luncher.domain.apps.AppCustomizations
import com.luncher.domain.apps.AppImages
import com.luncher.domain.apps.AppInfoScreen
import com.luncher.domain.apps.InstalledApps
import com.luncher.domain.apps.VpnShortcut
import com.luncher.domain.apps.NoVpnShortcut
import com.luncher.domain.apps.VpnStatus
import com.luncher.domain.apps.NoVpnStatus
import com.luncher.domain.apps.PreparedTileImages
import com.luncher.domain.clock.Clock
import com.luncher.domain.wallpaper.Wallpaper
import com.luncher.domain.wallpaper.WallpaperFrost
import com.luncher.domain.pictures.Pictures
import com.luncher.domain.pictures.PictureImages
import com.luncher.domain.jobs.Jobs

/**
 * The ports the home screen needs. The app's composition root implements it with the adapters,
 * and tests with fakes; this module sees the ports only, never an adapter.
 */
interface HomeGraph {
    val focusPictures: Pictures? get() = null
    val focusImages: PictureImages<Bitmap>? get() = null
    val logoImages: PictureImages<Bitmap>? get() = null
    val focusJobs: Jobs? get() = null
    val focusFrost: WallpaperFrost<Bitmap>? get() = null
    val vpnStatus: VpnStatus get() = NoVpnStatus
    val vpnShortcut: VpnShortcut get() = NoVpnShortcut
    val installedApps: InstalledApps
    val appArrangements: AppArrangements

    /** What the user set for each app: the name the home screen shows it by. */
    val appCustomizations: AppCustomizations

    val appImages: AppImages<Bitmap>
    /** A small fresh sample; never replace the home tile's cached render. */
    val paletteAppImages: AppImages<Bitmap>? get() = null

    /** The pictures of the library the tiles show, prepared ahead and read: one for the process. */
    val preparedTileImages: PreparedTileImages<Bitmap>

    /** Whether a tile's menu can open the app's page in the device's settings. */
    val appInfoScreen: AppInfoScreen

    val clock: Clock
    val appearanceSettings: AppearanceSettings

    /** The wallpaper, kept drawn at the screen's size: one for the process. */
    val wallpaper: Wallpaper<Bitmap>

    /** Implemented by the Application, which holds the process's graph. */
    interface Owner {
        val homeGraph: HomeGraph
    }
}

/** The process's [HomeGraph], for the home screen: `val apps = graph.installedApps`. */
internal val Activity.graph: HomeGraph
    get() = (application as HomeGraph.Owner).homeGraph
