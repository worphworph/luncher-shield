package com.luncher.launcher.settings

import android.content.Context
import android.widget.TextView
import com.luncher.domain.appearance.BannerQuality
import com.luncher.domain.appearance.WallpaperQuality
import com.luncher.launcher.ui.LuncherAlertDialogBuilder

internal fun Context.bannerQualityLabel(value: BannerQuality?): String =
    value?.let { "${it.percent}%" } ?: getString(R.string.settings_image_quality_default)
internal fun Context.wallpaperQualityLabel(value: WallpaperQuality?): String = getString(when (value) {
    null -> R.string.settings_image_quality_default
    WallpaperQuality.NATIVE -> R.string.settings_image_quality_native
    WallpaperQuality.QHD -> R.string.settings_image_quality_qhd
    WallpaperQuality.FULL_HD -> R.string.settings_image_quality_fhd
    WallpaperQuality.HD -> R.string.settings_image_quality_hd
    WallpaperQuality.SD -> R.string.settings_image_quality_sd
})
internal fun TextView.showBannerQuality(value: BannerQuality?) {
    text = context.getString(R.string.settings_image_quality_value, context.bannerQualityLabel(value))
}
internal fun TextView.showWallpaperQuality(value: WallpaperQuality?) {
    text = context.getString(R.string.settings_image_quality_value, context.wallpaperQualityLabel(value))
}
internal fun Context.pickBannerQuality(value: BannerQuality?, change: (BannerQuality?) -> Unit) {
    val options = listOf<BannerQuality?>(null) + BannerQuality.entries
    LuncherAlertDialogBuilder(this).setTitle(R.string.settings_image_quality_title)
        .setSingleChoiceItems(options.map { bannerQualityLabel(it) }.toTypedArray(), options.indexOf(value)) { dialog, index ->
            dialog.dismiss(); change(options[index])
        }.setNegativeButton(android.R.string.cancel, null).show()
}
internal fun Context.pickWallpaperQuality(value: WallpaperQuality?, change: (WallpaperQuality?) -> Unit) {
    val options = listOf(null, WallpaperQuality.NATIVE, WallpaperQuality.QHD,
        WallpaperQuality.FULL_HD, WallpaperQuality.HD, WallpaperQuality.SD)
    LuncherAlertDialogBuilder(this).setTitle(R.string.settings_image_quality_title)
        .setSingleChoiceItems(options.map { wallpaperQualityLabel(it) }.toTypedArray(), options.indexOf(value)) { dialog, index ->
            dialog.dismiss(); change(options[index])
        }.setNegativeButton(android.R.string.cancel, null).show()
}
