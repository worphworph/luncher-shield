package com.luncher.launcher.ui

import android.content.Context
import android.graphics.Bitmap
import com.luncher.domain.apps.AppImages
import com.luncher.domain.apps.Banner
import com.luncher.domain.apps.HomeApp
import com.luncher.domain.apps.bannerFor
import com.luncher.domain.pictures.PictureId
import com.luncher.domain.pictures.PictureImages

/** The selected graphic, not its wallpaper, card tint, user backdrop, focus frame or tile size. */
data class TilePaletteSource(val id: PictureId, val app: HomeApp, val banner: Banner) {
    fun prepare(context:Context,pictures:PictureImages<Bitmap>?,apps:AppImages<Bitmap>?,sourceSize:Pair<Int,Int>? = null,stopped:()->Boolean):Boolean {
        if (AdaptiveTheme.hasPalette(context,id)) return true
        if (banner is Banner.Picture) {
            return pictures?.let { AdaptiveTheme.prepare(context,id,it,stopped,sourceSize?.first ?: 200,sourceSize?.second ?: 200) } ?: false
        }
        val own = banner as Banner.Own
        // A plain card's color and baked label are not the app's artwork.
        val art = if (own == Banner.AppIcon) Banner.IconOnly else own
        return apps?.let { images ->
            AdaptiveTheme.prepareSample(context,id,stopped) {
                images.render(app,art,200,if(art == Banner.AppBanner) 112 else 200)
            }
        } ?: false
    }
}

fun tilePaletteSource(context:Context,app:HomeApp):TilePaletteSource {
    val banner = bannerFor(app)
    val id = when (banner) {
        // Content IDs already identify the source and reuse any existing matching palette.
        is Banner.Picture -> banner.picture
        is Banner.OtherIcon -> {
            // A saved icon is immutable under this name; update timestamp also invalidates
            // resources supplied directly by another installed package.
            val revision = runCatching { context.packageManager.getPackageInfo(banner.packageName,0).lastUpdateTime }.getOrDefault(0L)
            PictureId("tile-icon.v1:${banner.packageName}:${banner.drawable.orEmpty()}:$revision")
        }
        is Banner.Own -> PictureId("tile-own.v1:${app.launchable.packageName}:${app.launchable.activityName}:${app.installed.updated}:$banner")
    }
    return TilePaletteSource(id,app,banner)
}
