package com.luncher.domain.apps

import com.luncher.domain.pictures.Framing
import com.luncher.domain.pictures.PictureChoice
import com.luncher.domain.pictures.PictureId
import com.luncher.domain.pictures.offeredIn

/**
 * A picture of the library the user chose for an app's tile, how it fills the tile, and how the
 * tile shows it if it's see-through ([look]), in place of the app's own banner ([bannerFor]).
 * What's stored for the app ([AppCustomization.image]) always has a [picture]
 * ([ArrangedApps.withImage] stores one without as none); without one it's a draft's "the app's own
 * banner", its framing and look kept for the next picture chosen.
 */
data class TileImage(
    override val picture: PictureId?,
    override val framing: Framing = Framing(),
    /** The tile's own, kept whichever picture is chosen; it changes only a see-through picture's tile ([lookApplies]). */
    val look: TileLook = TileLook(),
    /** Explicitly show the app icon instead of its TV banner. */
    val useAppIcon: Boolean = false,
    val dim: Int = 0,
    val iconPackage: String? = null,
    val iconCorner: Int = 16,
    val iconBackgroundColor: Int? = null,
    val iconScale: Int = 80,
    val iconBackgroundCorner: Int = 16,
    /** Stable resource name inside the chosen icon pack, not a numeric Android resource ID. */
    val iconDrawable: String? = null,
    /** Independent size without a background; 100 preserves the previous rendering. */
    val bareIconScale: Int = 100,
    /** Static lighting belongs to this tile, not its selected picture or source icon. */
    val lighting: TileLighting = TileLighting(),
    /** Null inherits the global banner quality; scoped to this picture assignment. */
    val qualityOverride: com.luncher.domain.appearance.BannerQuality? = null,
) : PictureChoice<TileImage> {

    override fun framed(framing: Framing): TileImage = copy(framing = framing)

    /** [picture] with [framing], the tile's [look] kept. */
    override fun starting(picture: PictureId?, framing: Framing): TileImage = TileImage(picture, framing, look, lighting = lighting)

    /** [stored]'s picture and framing, the tile's [look] as the draft has it. */
    override fun restoring(stored: TileImage): TileImage = stored.copy(look = look, lighting = lighting)

    /** This image with only a framing that changes anything in [context]'s tile ([offeredIn]); the look as it is. */
    fun offeredIn(context: TileImageContext): TileImage = offeredIn(context.cut)

    /** Whether the [look] changes anything in [context]: only for a picture that's see-through. */
    fun lookApplies(context: TileImageContext): Boolean = picture != null && context.seeThrough

    /**
     * This image as a picker's Save counts it, in [context]: what [offeredIn] offers, and the look
     * only where it changes anything ([lookApplies]), else the default. So a look changed for the
     * app's own banner, or an opaque picture, is no change, though a draft keeps it for the next
     * picture.
     */
    fun counted(context: TileImageContext): TileImage {
        val offered = offeredIn(context)
        return if (lookApplies(context)) offered else offered.copy(look = TileLook())
    }
}
