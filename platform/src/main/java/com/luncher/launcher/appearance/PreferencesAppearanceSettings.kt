package com.luncher.launcher.appearance

import android.content.Context
import com.luncher.domain.appearance.Appearance
import com.luncher.domain.appearance.AppearanceOption
import com.luncher.domain.appearance.AppearanceSettings
import com.luncher.domain.appearance.Background
import com.luncher.domain.appearance.Corners
import com.luncher.domain.appearance.WallpaperQuality
import com.luncher.domain.appearance.appearanceOptions
import com.luncher.domain.options.valueOrDefault
import com.luncher.domain.pictures.PictureId

/**
 * [AppearanceSettings] in SharedPreferences: one string per option of the catalog, under the key
 * [key] assigns it; a choice by its name, never its position, a number in digits (a corner radius
 * too, in dp, or "pill"). A stored value
 * that isn't one of the option's values (an older or newer version's, or of another type) reads
 * as that option's default, and changes nothing else. An option never written has no key. The
 * background's picture, which isn't an option, is its id under [PICTURE], or no key for none.
 *
 * Read from storage once per process, then kept; a write stores in the background (`apply`) and
 * tells the listeners at once. Every screen gets this one instance from AppGraph, so a write made
 * by one reaches the listeners of another.
 */
class PreferencesAppearanceSettings(context: Context) : AppearanceSettings {

    private val preferences = context.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    private val listeners = mutableListOf<() -> Unit>()

    private var current: Appearance? = null

    override fun read(): Appearance {
        current?.let { return it }
        val stored = preferences.all
        val picture = (stored[PICTURE] as? String)?.let(::PictureId)
        return appearanceOptions().all.fold(Appearance(background = Background(picture = picture, qualityOverride = WallpaperQuality.entries.firstOrNull { it.name == stored["background_quality_override"] }), wallpaperQuality = WallpaperQuality.entries.firstOrNull { it.name == stored[QUALITY] } ?: WallpaperQuality.FULL_HD)) { appearance, option -> readInto(appearance, option, stored) }
            .let { appearance ->
                val percent = (stored["background_dim"] as? String)?.toIntOrNull()?.takeIf { it in 0..100 }
                if (percent == null) appearance else appearance.copy(background = appearance.background.copy(dim = percent))
            }
            .let { appearance -> appearance.copy(bannerQuality = com.luncher.domain.appearance.BannerQuality.entries.firstOrNull { it.name == stored[BANNER_QUALITY] } ?: com.luncher.domain.appearance.BannerQuality.FULL) }
            .let { appearance -> appearance.copy(theme = appearance.theme.copy(customAccent = (stored[CUSTOM_ACCENT] as? String)?.toIntOrNull())) }
            .let { a -> a.copy(topBar = a.topBar.copy(
                logoPicture = (stored[LOGO] as? String)?.let(::PictureId),
                logoWidthDp = (stored[LOGO_WIDTH] as? String)?.toIntOrNull()?.coerceIn(32, 480) ?: 160,
                logoSide = com.luncher.domain.appearance.Side.entries.firstOrNull { it.name == stored[LOGO_SIDE] } ?: com.luncher.domain.appearance.Side.LEFT,
                logoDim = (stored["header_logo_dim"] as? String)?.toIntOrNull()?.coerceIn(0, 100) ?: 0,
                nowPlaying = com.luncher.domain.appearance.NowPlayingAppearance(
                    enabled = stored["now_playing_enabled"] == "true",
                    x = (stored["now_playing_x_quarters"] as? String)?.toIntOrNull() ?: (stored["now_playing_overlay_x"] as? String)?.toIntOrNull()?.times(4) ?: 26,
                    y = (stored["now_playing_y_quarters"] as? String)?.toIntOrNull() ?: (stored["now_playing_overlay_y"] as? String)?.toIntOrNull()?.times(4) ?: 102,
                    scale = (stored["now_playing_scale"] as? String)?.toIntOrNull() ?: 100,
                    width = (stored["now_playing_width"] as? String)?.toIntOrNull() ?: 100,
                    opacity = (stored["now_playing_outer_opacity"] as? String)?.toIntOrNull() ?: 100,
                    mainOpacity = (stored["now_playing_main_opacity"] as? String)?.toIntOrNull() ?: 100,
                    focusColor = (stored["now_playing_focus_color"] as? String)?.toIntOrNull() ?: 0xffb0b0b0.toInt(),
                    focusOpacity = (stored["now_playing_focus_opacity"] as? String)?.toIntOrNull() ?: 14,
                    cornerRadius = (stored["now_playing_corner_radius"] as? String)?.toIntOrNull() ?: 19,
                    visualizer = stored["now_playing_visualizer"] == "true",
                ).normalized(),
            )) }
            .also { current = it }
    }

    override fun write(appearance: Appearance) {
        current = appearance
        val editor = preferences.edit().putString(QUALITY, appearance.wallpaperQuality.name)
        if (appearance.bannerQuality == com.luncher.domain.appearance.BannerQuality.FULL) editor.remove(BANNER_QUALITY) else editor.putString(BANNER_QUALITY, appearance.bannerQuality.name)
        for (option in appearanceOptions().all) editor.putString(key(option), encode(option.get(appearance)))
        val custom = appearance.theme.customAccent
        if (custom == null) editor.remove(CUSTOM_ACCENT) else editor.putString(CUSTOM_ACCENT, custom.toString())
        val picture = appearance.background.picture
        appearance.background.qualityOverride?.takeIf { picture != null }?.let { editor.putString("background_quality_override", it.name) }
            ?: editor.remove("background_quality_override")
        if (picture == null) editor.remove(PICTURE) else editor.putString(PICTURE, picture.value)
        val bar = appearance.topBar
        bar.logoPicture?.let { editor.putString(LOGO, it.value) } ?: editor.remove(LOGO)
        if (bar.logoDim == 0) editor.remove("header_logo_dim") else editor.putString("header_logo_dim", bar.logoDim.toString())
        if (bar.logoWidthDp == 160) editor.remove(LOGO_WIDTH) else editor.putString(LOGO_WIDTH, bar.logoWidthDp.toString())
        if (bar.logoSide == com.luncher.domain.appearance.Side.LEFT) editor.remove(LOGO_SIDE) else editor.putString(LOGO_SIDE, bar.logoSide.name)
        val media = bar.nowPlaying.normalized()
        if (media.enabled) editor.putString("now_playing_enabled", "true") else editor.remove("now_playing_enabled")
        if (media.x != 26) editor.putString("now_playing_x_quarters", media.x.toString()) else { editor.remove("now_playing_x_quarters");editor.remove("now_playing_overlay_x") }
        if (media.y != 102) editor.putString("now_playing_y_quarters", media.y.toString()) else { editor.remove("now_playing_y_quarters");editor.remove("now_playing_overlay_y") }
        if (media.scale != 100) editor.putString("now_playing_scale", media.scale.toString()) else editor.remove("now_playing_scale")
        if (media.width != 100) editor.putString("now_playing_width", media.width.toString()) else editor.remove("now_playing_width")
        if (media.opacity != 100) editor.putString("now_playing_outer_opacity", media.opacity.toString()) else editor.remove("now_playing_outer_opacity")
        if (media.mainOpacity != 100) editor.putString("now_playing_main_opacity", media.mainOpacity.toString()) else editor.remove("now_playing_main_opacity")
        if (media.visualizer) editor.putString("now_playing_visualizer", "true") else editor.remove("now_playing_visualizer")
        if (media.focusColor != 0xffb0b0b0.toInt()) editor.putString("now_playing_focus_color", media.focusColor.toString()) else editor.remove("now_playing_focus_color")
        if (media.focusOpacity != 14) editor.putString("now_playing_focus_opacity", media.focusOpacity.toString()) else editor.remove("now_playing_focus_opacity")
        if (media.cornerRadius != 19) editor.putString("now_playing_corner_radius", media.cornerRadius.toString()) else editor.remove("now_playing_corner_radius")
        editor.apply()
        listeners.toList().forEach { it() }
    }

    override fun addListener(listener: () -> Unit) {
        listeners += listener
    }

    override fun removeListener(listener: () -> Unit) {
        listeners -= listener
    }

    private fun <T> readInto(appearance: Appearance, option: AppearanceOption<T>, stored: Map<String, *>): Appearance {
        val text = stored[key(option)] as? String
        val value = option.values.firstOrNull { encode(it) == text }
        return option.set(appearance, option.valueOrDefault(value))
    }

    private fun encode(value: Any?): String = when (value) {
        is Enum<*> -> value.name
        is Int, is Boolean -> value.toString()
        is Corners.Radius -> value.dp.toString()
        Corners.Pill -> "pill"
        else -> error("no stored form for $value")
    }

    /** Where each option is kept. A key, once released, is never given to another option. */
    private fun key(option: AppearanceOption<*>): String = when (option) {
        AppearanceOption.VerticalAlignment -> "tile_vertical_alignment"
        AppearanceOption.HorizontalAlignment -> "tile_horizontal_alignment"
        AppearanceOption.FullBottomRow -> "tile_full_bottom_row"
        AppearanceOption.CornerRadius -> "tile_corner_radius"
        AppearanceOption.IconCornerRadius -> "icon_corner_percent"
        AppearanceOption.FocusFrame -> "tile_focus_frame"
        AppearanceOption.FrameThickness -> "tile_frame_thickness_dp"
        AppearanceOption.FrameOpacity -> "tile_frame_opacity"
        AppearanceOption.FrameFade -> "tile_frame_fade"
        AppearanceOption.AppName -> "tile_app_name"
        AppearanceOption.ClockSide -> "clock_side"
        AppearanceOption.TimeSide -> "time_side"
        AppearanceOption.TimeScale -> "time_scale"
        AppearanceOption.ClockTypeface -> "clock_font"
        AppearanceOption.ClockThickness -> "clock_weight"
        AppearanceOption.DateScale -> "date_scale"
        AppearanceOption.DateTypeface -> "date_font"
        AppearanceOption.DateThickness -> "date_weight"
        AppearanceOption.DatePosition -> "date_position"
        AppearanceOption.IconScale -> "top_bar_icon_scale"
        AppearanceOption.ShowTime -> "show_time"
        AppearanceOption.ShowDate -> "show_date"
        AppearanceOption.AccentColor -> "theme_accent"
        AppearanceOption.ThemeMode -> "theme_mode"
        AppearanceOption.BackgroundFit -> "background_fit"
        AppearanceOption.BackgroundPosition -> "background_position"
        AppearanceOption.BackgroundDim -> "background_dim"
        AppearanceOption.BackgroundBlur -> "background_blur"
    }

    private companion object {
        const val FILE = "appearance"
        const val PICTURE = "background_picture"
        const val QUALITY = "wallpaper_quality"
        const val BANNER_QUALITY = "banner_quality"
        const val CUSTOM_ACCENT = "custom_accent"
        const val LOGO = "header_logo_picture"
        const val LOGO_WIDTH = "header_logo_width"
        const val LOGO_SIDE = "header_logo_side"
    }
}
