package com.luncher.domain.appearance

/**
 * How the home screen's top bar is arranged: changing it moves the bar's items, or shows or hides
 * them, not the tiles. [com.luncher.domain.layout.topBarLayout] decides from it where each item goes.
 */
data class TopBarAppearance(
    /** The side of the bar the time and the date are on; the settings entry is on the other. */
    val clockSide: Side = Side.LEFT,
    /** The side of the date the time is on. */
    val timeSide: Side = Side.LEFT,
    /** Whether the bar shows the time. */
    val showTime: Boolean = true,
    /** Whether the bar shows the date. */
    val showDate: Boolean = true,
    val timeScale: Int = 100,
    val dateScale: Int = 100,
    val iconScale: Int = 100,
    val datePlacement: DatePlacement = DatePlacement.INLINE,
    val logoPicture: com.luncher.domain.pictures.PictureId? = null,
    val logoWidthDp: Int = 160,
    val logoSide: Side = Side.LEFT,
    val clockFont: ClockFont = ClockFont.SANS,
    val clockWeight: ClockWeight = ClockWeight.MEDIUM,
    val dateFont: ClockFont = ClockFont.SANS,
    val dateWeight: ClockWeight = ClockWeight.REGULAR,
    val logoDim: Int = 0,
    val nowPlaying: NowPlayingAppearance = NowPlayingAppearance(),
)

/** Date relative to time; INLINE retains its separately selected horizontal order. */
enum class DatePlacement { INLINE, ABOVE, BELOW }

/** System font families; no downloaded font assets. */
enum class ClockFont { SANS, CONDENSED, SERIF, MONOSPACE }
enum class ClockWeight(val weight: Int) { LIGHT(300), REGULAR(400), MEDIUM(500), BOLD(700) }
