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
data class TilePaletteSource(val id: PictureId, val app: HomeApp, val banner: Banner,val width:Int,val height:Int) {
    fun prepare(context:Context,pictures:PictureImages<Bitmap>?,apps:AppImages<Bitmap>?,visible:Bitmap? = null,force:Boolean=false,stopped:()->Boolean):Boolean {
        if (!force && AdaptiveTheme.hasPalette(context,id)) return true
        if (visible != null && AdaptiveTheme.prepareVisible(context,id,visible,stopped,force)) return true
        if (banner is Banner.Picture) {
            return pictures?.let { AdaptiveTheme.prepare(context,banner.picture,it,stopped,width,height,id,
                com.luncher.domain.pictures.PictureStyle(framing=banner.framing),force) } ?: false
        }
        val own = banner as Banner.Own
        val art = own
        val factor=minOf(1.0,200.0/maxOf(width,height).coerceAtLeast(1))
        val w=(width*factor).toInt().coerceAtLeast(1)
        val h=(height*factor).toInt().coerceAtLeast(1)
        return apps?.let { images ->
            AdaptiveTheme.prepareSample(context,id,stopped,force) {
                images.render(app,art,w,h)
            }
        } ?: false
    }
}

fun tilePaletteSource(context:Context,app:HomeApp,width:Int=200,height:Int=200):TilePaletteSource {
    val banner = bannerFor(app)
    val id = when (banner) {
        is Banner.Picture -> AdaptiveTheme.pictureKey(AdaptiveTheme.Source.TILE,banner.picture,width,height,
            com.luncher.domain.pictures.PictureStyle(framing=banner.framing))
        is Banner.OtherIcon -> {
            // A saved icon is immutable under this name; update timestamp also invalidates
            // resources supplied directly by another installed package.
            val revision = runCatching { context.packageManager.getPackageInfo(banner.packageName,0).lastUpdateTime }.getOrDefault(0L)
            PictureId("tile-icon.v2:${banner.packageName}:${banner.drawable.orEmpty()}:$revision:${width}x$height")
        }
        is Banner.Own -> PictureId("tile-own.v2:${app.launchable.packageName}:${app.launchable.activityName}:${app.installed.updated}:$banner:${width}x$height")
    }
    return TilePaletteSource(id,app,banner,width,height)
}
