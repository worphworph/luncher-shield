package com.luncher.launcher.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ComposeShader
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.RectF
import android.graphics.Shader
import android.os.Build
import com.luncher.domain.apps.ShapeMasks
import com.luncher.domain.apps.TileBackdrop
import com.luncher.domain.apps.TileFocusShape
import com.luncher.domain.apps.TileLook
import com.luncher.domain.apps.TileLighting
import com.luncher.domain.apps.TileMask
import com.luncher.domain.appearance.ThemeAppearance
import com.luncher.domain.appearance.colorRoles
import kotlin.math.max

/**
 * Draws a tile: its image, and, for a see-through picture of the library, its look ([TileLook]):
 * the backdrop behind the picture, and a focus that follows the tile's shape or the picture's. One
 * per screen, shared by its tiles, which each keep their own [TileParts], made with each new image.
 * The home screen draws every tile with it, its apps' own images too, so a frame is drawn one way
 * only; the tile banner picker's preview draws with it as the home screen does.
 *
 * The focus style is the appearance's ([draw]'s `framed`), for every tile alike; a tile's look only
 * says what it follows:
 * - **Framed:** a frame in the accent ([accent]) inside the tile's edge, or, for a picture whose
 *   focus follows its shape, a band in the accent around the shape.
 * - **Lifted:** the view casts Android's shadow from the outline [outline] gives it, as strong as
 *   [outlineAlpha] says; where the focus follows the picture's shape, the picture casts
 *   its own soft shadow instead ([TileParts.castsOutlineShadow] false), drawn here under it.
 *
 * The backdrop, the band and the shadow follow the focus as its animation goes (`focus`, 0 to 1);
 * the frame shows while the tile has focus, at once, as it always did. A held tile (its app being
 * moved) has a white frame inside its edge, in place of the accent's frame or band.
 *
 * A see-through tile at rest is drawn in one pass, its glass composed under the picture in one
 * shader ([TileParts]); drawn as a pass of its own, the glass would cost a second fill of the
 * whole tile at every frame, for every see-through tile on the screen. Once the focus comes, the
 * glass is drawn on its own again: its strength follows the focus, and the band and the shape's
 * shadow go between it and the picture.
 *
 * A Frosted tile's backdrop is the wallpaper behind it, blurred: its part of the screen's [frost],
 * the wallpaper's frosted copy, its light tint composed in, then the picture over it, two passes,
 * at rest too (below API 28 a shader can't compose two bitmaps). [draw] takes where the tile is in
 * the frost's space and how much it's zoomed, so the part drawn is what's behind the tile as it
 * shows. Without a frost (no wallpaper), Frosted is drawn as Light glass.
 *
 * Drawing allocates nothing (docs/ARCHITECTURE.md, rule 5): the paints and the glasses' shaders
 * are made once, the frost's with it, a tile's shaders and its masks' matrices with its parts.
 */
class TilePainter(context: Context) {

    /** A focused tile's frame, in the theme's accent ([accent]). */
    val focusFrame = frame(colorRoles(ThemeAppearance()).homeAccent, context)

    /** A held tile's frame, while the user moves its app. */
    val heldFrame = frame(context.color(R.color.text_primary), context)

    /** The focus's color: the focus frame's, and the band's around a picture's shape. */
    var accent: Int
        get() = focusFrame.color
        set(value) {
            focusFrame.color = value
        }

    /** User-adjustable opacity and optional focus fade for the accent frame. */
    private val pixelsPerDp = context.resources.displayMetrics.density
    var frameThicknessDp: Int = 3
        set(value) {
            field = value.coerceIn(1, 10)
            focusFrame.strokeWidth = field * pixelsPerDp
        }
    var frameOpacity: Int = 100
    var fadeFrame: Boolean = false

    /** How far below the picture its shape's shadow falls, once focused. */
    private val shadowDrop = context.resources.getDimension(R.dimen.tile_shape_shadow_drop)

    /** Fills the tile's rounded shape with its image, through the tile's own shader. */
    private val imagePaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)

    /** The glass behind a see-through picture, in its color and strength at each draw. */
    private val glassPaint = Paint(Paint.ANTI_ALIAS_FLAG)

    /** The masks of a picture's shape, drawn twice their size, in the band's or the shadow's color. */
    private val maskPaint = Paint(Paint.FILTER_BITMAP_FLAG)

    /** The glasses at their resting strength, shared by the tiles that compose them under their picture. */
    private val lightGlass = glass(Color.WHITE, LIGHT_GLASS)
    private val darkGlass = glass(Color.BLACK, DARK_GLASS)

    /** Fills a Frosted tile's shape with its part of the frost, through the frost's shader. */
    private val frostPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)

    /**
     * The backdrop of the screen's Frosted tiles: its wallpaper's frosted copy; none without a
     * wallpaper, when they're drawn as Light glass. The screen sets it as its wallpaper comes and
     * goes, and draws its Frosted tiles again.
     */
    var frost: TileFrost? = null

    private val bounds = RectF()
    private val frameBounds = RectF()
    private val frostBounds = RectF()

    /**
     * What [draw] draws a tile with: [image], at the tile's size; whether it's [seeThrough], so its
     * [look] applies; and, where the look's focus follows the picture's shape, the shape's masks.
     * Allocates (shaders, the masks' matrices): made with each new image, never as it's drawn.
     */
    fun parts(
        image: Bitmap,
        seeThrough: Boolean = false,
        shape: ShapeMasks<Bitmap>? = null,
        look: TileLook = TileLook(),
        displayWidth: Int = image.width,
        displayHeight: Int = image.height,
        dim: Int = 0,
        iconCorner: Int? = null,
        iconBackgroundColor: Int? = null,
        iconScale: Int = 80,
        iconBackgroundCorner: Int = 16,
        bareIconScale: Int = 100,
        lighting: TileLighting = TileLighting(),
        lightingRadius: Float = 0f,
    ): TileParts {
        // Frosted is drawn as light glass at rest while the screen has no frost.
        val glass = when {
            !seeThrough -> null
            look.backdrop == TileBackdrop.DARK_GLASS -> darkGlass
            look.backdrop == TileBackdrop.NONE -> null
            else -> lightGlass
        }
        return TileParts(image, seeThrough, if (seeThrough && look.focus == TileFocusShape.SHAPE) shape else null, look.backdrop, glass, displayWidth, displayHeight, dim, iconCorner, iconBackgroundColor, iconScale, iconBackgroundCorner, bareIconScale, lighting, lightingRadius)
    }

    /** Draw the static cast shadow before all neighboring tile artwork. */
    fun drawStaticShadow(canvas: Canvas, parts: TileParts) {
        parts.lightingDecoration?.drawShadow(canvas)
    }

    /**
     * How strong the shadow of [parts]' outline is on this screen, lifted: as the parts say
     * ([TileParts.outlineAlpha]), but whole under a Frosted tile while the screen has a frost. The
     * frost is opaque, so the shadow can't show through it as it would through glass, and the tile
     * rises as an opaque one does. Without a frost it's drawn as Light glass, and lighter with it.
     */
    fun outlineAlpha(parts: TileParts): Float =
        if (parts.frosted && parts.castsOutlineShadow && frost != null) 1f else parts.outlineAlpha

    /**
     * Sets [outline] to the one a lifted tile of [width] x [height] px casts its shadow from, its
     * corners [radius] px round: the tile's rounded shape, [SHADOW_INSET] inside its edge, as
     * strong as [outlineAlpha] says for its [parts] (whole without parts yet, as an opaque tile's).
     * Every screen that lifts a tile gives its view's outline through this, so the shadow is the
     * same everywhere.
     */
    fun outline(outline: Outline, width: Int, height: Int, radius: Float, parts: TileParts?) {
        val icon = parts?.iconBounds
        if (icon != null) {
            outline.setRoundRect(icon.left.toInt(), icon.top.toInt(), icon.right.toInt(), icon.bottom.toInt(), parts.iconRadius)
            outline.alpha = outlineAlpha(parts)
            return
        }
        outline.setRoundRect(
            SHADOW_INSET,
            SHADOW_INSET,
            width - SHADOW_INSET,
            height - SHADOW_INSET,
            max(radius - SHADOW_INSET, 0f),
        )
        outline.alpha = parts?.let(::outlineAlpha) ?: 1f
    }

    /**
     * Draws the tile of [parts] at (0, 0), its corners [radius] px round (0, square), as focused as
     * [focus] says (0 at rest to 1, as its animation goes), with the frame while [focused], the
     * appearance's frame if [framed], else as lifted; [held]: its app being moved. Its zoom and
     * its lift are the view's. A Frosted tile ([TileParts.frosted]) needs where its top left corner
     * is in [frost]'s space, ([x], [y]) px, before its zoom, and the [zoom] around its middle.
     */
    fun draw(
        canvas: Canvas,
        parts: TileParts,
        radius: Float,
        focus: Float,
        focused: Boolean,
        framed: Boolean,
        held: Boolean,
        x: Float = 0f,
        y: Float = 0f,
        zoom: Float = 1f,
        pulse: Float = 1f,
    ) {
        val image = parts.image
        bounds.set(0f, 0f, parts.displayWidth.toFloat(), parts.displayHeight.toFloat())
        val icon = parts.iconBounds
        if (icon != null) {
            val background = parts.iconBackgroundColor
            if (background != null) {
                glassPaint.color = background
                canvas.drawRoundRect(icon, parts.iconRadius, parts.iconRadius, glassPaint)
                canvas.save()
                parts.backgroundClip?.let { canvas.clipPath(it) }
                val scale = parts.iconScale.coerceIn(25, 200) / 100f
                canvas.scale(scale, scale, icon.centerX(), icon.centerY())
            } else if (parts.bareScale != 1f) {
                canvas.save()
                canvas.scale(parts.bareScale, parts.bareScale, icon.centerX(), icon.centerY())
            }
            imagePaint.colorFilter = parts.dimFilter
            imagePaint.shader = parts.shader
            val graphic = parts.graphicBounds ?: icon
            canvas.drawRoundRect(graphic, parts.graphicRadius, parts.graphicRadius, imagePaint)
            imagePaint.shader = null
            imagePaint.colorFilter = null
            if (background != null || parts.bareScale != 1f) canvas.restore()
            parts.lightingDecoration?.drawSurface(canvas)
            drawFrame(canvas, icon, parts.iconRadius, focus, focused, framed, held, pulse)
            return
        }
        val band = parts.band
        val shadow = parts.shadow
        val frost = frost.takeIf { parts.frosted }
        // At rest nothing goes between the glass and the picture: one pass draws both.
        val resting = parts.restingWithGlass.takeIf { focus <= 0f && frost == null && parts.dimFilter == null }
        if (frost != null) {
            drawFrost(canvas, frost, radius, focus, x, y, zoom)
        } else if (parts.backdrop != null && resting == null) {
            drawBackdrop(canvas, parts.backdrop, radius, focus, lifted = !framed && parts.castsOutlineShadow)
        }
        if (shadow != null && !framed && focus > 0f) {
            // Darker and lower as the focus comes in.
            maskPaint.color = Color.BLACK
            maskPaint.alpha = (focus * SHAPE_SHADOW * OPAQUE).toInt()
            canvas.save()
            canvas.translate(0f, shadowDrop * (1 + focus) / 2)
            canvas.drawBitmap(shadow.image, shadow.matrix, maskPaint)
            canvas.restore()
        }
        if (band != null && framed && !held && focus > 0f) {
            maskPaint.color = accent
            maskPaint.alpha = (focus * OPAQUE * frameOpacity / 100f * if (focused) pulse else 1f).toInt().coerceIn(0,255)
            // The band is a blur's soft edge: laid on a few times, it's as clear as a frame.
            repeat(BAND_COATS) { canvas.drawBitmap(band.image, band.matrix, maskPaint) }
        }
        imagePaint.colorFilter = parts.dimFilter
        when {
            resting != null -> fill(canvas, resting, radius)
            radius == 0f && image.width == parts.displayWidth && image.height == parts.displayHeight -> canvas.drawBitmap(image, 0f, 0f, imagePaint)
            radius == 0f -> canvas.drawBitmap(image, null, bounds, imagePaint)
            else -> fill(canvas, parts.shader, radius)
        }
        imagePaint.colorFilter = null
        parts.lightingDecoration?.drawSurface(canvas)
        drawFrame(canvas, bounds, radius, focus, focused, framed && parts.castsOutlineShadow, held, pulse)
    }

    /** The same focus and move frame for icons and banners, following the graphic's bounds. */
    private fun drawFrame(canvas: Canvas, rect: RectF, radius: Float, focus: Float, focused: Boolean,
                          framed: Boolean, held: Boolean, pulse: Float) {
        val frame = when {
            held -> heldFrame
            (focused || (fadeFrame && focus > 0f)) && framed -> focusFrame
            else -> return
        }
        val inset = (frame.strokeWidth / 2).coerceAtMost(minOf(rect.width(), rect.height()) / 4)
        frameBounds.set(rect.left + inset, rect.top + inset, rect.right - inset, rect.bottom - inset)
        val frameRadius = (radius - inset).coerceAtLeast(0f)
        val previousAlpha = frame.alpha
        if (!held) frame.alpha = (previousAlpha * frameOpacity / 100f * (if (fadeFrame) { if (focused) pulse else focus } else 1f)).toInt().coerceIn(0,255)
        canvas.drawRoundRect(frameBounds, frameRadius, frameRadius, frame)
        frame.alpha = previousAlpha
    }

    /** Fills the tile's shape, its corners [radius] px round, through [shader]. */
    private fun fill(canvas: Canvas, shader: Shader, radius: Float) {
        imagePaint.shader = shader
        if (radius == 0f) canvas.drawRect(bounds, imagePaint) else canvas.drawRoundRect(bounds, radius, radius, imagePaint)
        imagePaint.shader = null
    }

    /**
     * The glass behind a see-through picture, stronger as the focus comes; Frosted is drawn as
     * light glass without a frost. Without one, a [lifted] tile gets a light card that comes with the
     * focus: Android's shadow of the tile would otherwise show through it, a dark box behind
     * nothing. At rest the glass is in the picture's pass instead ([TileParts.restingWithGlass]).
     */
    private fun drawBackdrop(canvas: Canvas, backdrop: TileBackdrop, radius: Float, focus: Float, lifted: Boolean) {
        val strength = when (backdrop) {
            TileBackdrop.NONE -> if (lifted) focus * LIFT_CARD else return
            TileBackdrop.LIGHT_GLASS, TileBackdrop.FROSTED -> LIGHT_GLASS + (LIGHT_GLASS_FOCUSED - LIGHT_GLASS) * focus
            TileBackdrop.DARK_GLASS -> DARK_GLASS + (DARK_GLASS_FOCUSED - DARK_GLASS) * focus
        }
        if (strength <= 0f) return
        glassPaint.color = if (backdrop == TileBackdrop.DARK_GLASS) Color.BLACK else Color.WHITE
        glassPaint.alpha = (strength * OPAQUE).toInt()
        canvas.drawRoundRect(bounds, radius, radius, glassPaint)
    }

    /**
     * A Frosted tile's backdrop: its part of [frost], tinted, then, as the focus comes, more tint.
     * The canvas is moved and scaled so its space is the frost's, the tile's zoom undone around
     * its middle, and the tile's shape drawn there, where the tile shows on the screen: the
     * frost's shader stays as it was made, as its matrix changed at each draw makes Android build
     * the shader again (from API 26 on), which made scrolling 2 to 3 times slower on API 36.
     */
    private fun drawFrost(canvas: Canvas, frost: TileFrost, radius: Float, focus: Float, x: Float, y: Float, zoom: Float) {
        val width = bounds.right
        val height = bounds.bottom
        val middleX = x + width / 2
        val middleY = y + height / 2
        canvas.save()
        canvas.translate(width / 2, height / 2)
        canvas.scale(1 / zoom, 1 / zoom)
        canvas.translate(-middleX, -middleY)
        canvas.scale(1 / frost.scaleX, 1 / frost.scaleY)
        // The tile as it shows on the screen, zoomed around its middle, in the frost's pixels.
        val halfWidth = width * zoom / 2
        val halfHeight = height * zoom / 2
        frostBounds.set(
            (middleX - halfWidth) * frost.scaleX, (middleY - halfHeight) * frost.scaleY,
            (middleX + halfWidth) * frost.scaleX, (middleY + halfHeight) * frost.scaleY,
        )
        frostPaint.shader = frost.shader
        if (radius == 0f) {
            canvas.drawRect(frostBounds, frostPaint)
        } else {
            canvas.drawRoundRect(frostBounds, radius * zoom * frost.scaleX, radius * zoom * frost.scaleY, frostPaint)
        }
        frostPaint.shader = null
        canvas.restore()
        if (focus <= 0f) return
        // White over the tint at rest, as much as brings it to the focused tint's strength.
        glassPaint.color = Color.WHITE
        glassPaint.alpha = ((FROST_TINT_FOCUSED - FROST_TINT) * focus / (1 - FROST_TINT) * OPAQUE).toInt()
        if (radius == 0f) canvas.drawRect(bounds, glassPaint) else canvas.drawRoundRect(bounds, radius, radius, glassPaint)
    }

    private fun frame(color: Int, context: Context) = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = context.resources.getDimension(R.dimen.tile_frame)
        this.color = color
    }

    /**
     * A glass of [color] at [strength], as [drawBackdrop] draws it at rest, as a shader: a gradient of
     * one color, since Android has no public shader of a color, and below API 28 composes a bitmap's
     * shader only with one of another kind.
     */
    private fun glass(color: Int, strength: Float): Shader {
        val glass = Color.argb((strength * OPAQUE).toInt(), Color.red(color), Color.green(color), Color.blue(color))
        return LinearGradient(0f, 0f, 1f, 0f, glass, glass, Shader.TileMode.CLAMP)
    }

    companion object {
        private const val OPAQUE = 255

        /** The glasses' strength at rest and focused: white, and black. */
        const val LIGHT_GLASS = 0.12f
        const val LIGHT_GLASS_FOCUSED = 0.26f
        const val DARK_GLASS = 0.30f
        const val DARK_GLASS_FOCUSED = 0.45f

        /** The white tint over a Frosted tile's frost, at rest and focused. */
        const val FROST_TINT = 0.10f
        const val FROST_TINT_FOCUSED = 0.20f

        /** The light card a lifted tile without a backdrop gets, focused. */
        const val LIFT_CARD = 0.22f

        /** How strong Android's shadow of a see-through tile is, lifted: lighter, behind glass. */
        const val SEE_THROUGH_OUTLINE = 0.3f

        /**
         * How far inside the tile's edge, in px, its outline is ([outline]), on every side, its
         * radius that much less. Android leaves out the shadow under a caster whose outline is
         * opaque (alpha exactly 1): on API 22 to 27 cut along the outline itself, on 28 to 36 a
         * rectangle with square corners whose bottom edge falls on the outline's. An outline
         * exactly the tile's left the pixels its anti-aliased edge only partly covers, along the
         * bottom and in the bottom corners, over unshadowed wallpaper: a bright sliver. A pixel
         * inside, what's left out falls under what the tile covers, at any density; the shadow is
         * a pixel smaller, which doesn't show. An alpha just under 1 would have kept the shadow
         * whole too, but drawn all of it, under the tile, through an app's own banner's clear parts.
         */
        const val SHADOW_INSET = 1

        /** How dark the shadow of a picture's shape is, focused. */
        const val SHAPE_SHADOW = 0.6f

        /** How many times the band around a picture's shape is laid on. */
        private const val BAND_COATS = 3
    }
}

/**
 * A tile's own parts, as [TilePainter.draw] draws it ([TilePainter.parts]): its [image], the shader
 * that fills its rounded shape with it, and what its look needs: the backdrop behind a
 * see-through picture (none for an opaque one), and the picture's shape where the focus follows it.
 */
class TileParts internal constructor(
    val image: Bitmap,
    seeThrough: Boolean,
    shape: ShapeMasks<Bitmap>?,
    backdrop: TileBackdrop,
    /** The see-through picture's glass at its resting strength, as a shader; none without glass. */
    restingGlass: Shader?,
    val displayWidth: Int = image.width,
    val displayHeight: Int = image.height,
    dim: Int = 0,
    iconCorner: Int? = null,
    internal val iconBackgroundColor: Int? = null,
    internal val iconScale: Int = 80,
    iconBackgroundCorner: Int = 16,
    bareIconScale: Int = 100,
    private var lighting: TileLighting = TileLighting(),
    lightingRadius: Float = 0f,
) {
    internal val dimFilter = graphicDim(dim)
    private val imageScaleX = displayWidth.toFloat() / image.width
    private val imageScaleY = displayHeight.toFloat() / image.height
    // Scan once per icon, not during rendering. Ignore transparent padding.
    internal val graphicBounds: RectF? = iconCorner?.let {
        val row = IntArray(image.width)
        var left = image.width
        var right = -1
        var top = image.height
        var bottom = -1
        for (y in 0 until image.height) {
            image.getPixels(row, 0, image.width, 0, y, image.width, 1)
            for (x in row.indices) if (Color.alpha(row[x]) > 24) {
                left = minOf(left, x); right = maxOf(right, x)
                top = minOf(top, y); bottom = maxOf(bottom, y)
            }
        }
        if (right < left || bottom < top) null else RectF(left * imageScaleX, top * imageScaleY,
            (right + 1) * imageScaleX, (bottom + 1) * imageScaleY)
    }
    internal val graphicRadius: Float = graphicBounds?.let {
        minOf(it.width(), it.height()) * (iconCorner ?: 0).coerceIn(0, 50) / 100f
    } ?: 0f
    /** Enlarge transparent artwork within its tile, without cropping opaque pixels. */
    internal val bareScale: Float = if (iconBackgroundColor != null) 1f else graphicBounds?.let {
        val room = minOf(2f * minOf(it.centerX(), displayWidth - it.centerX()) / it.width(),
            2f * minOf(it.centerY(), displayHeight - it.centerY()) / it.height()).coerceAtLeast(1f)
        minOf(bareIconScale.coerceIn(25, 200) / 100f, room)
    } ?: 1f
    internal val iconBounds: RectF? = if (iconBackgroundColor != null && iconCorner != null)
        RectF(0f, 0f, displayWidth.toFloat(), displayHeight.toFloat()) else graphicBounds?.let {
            val cx = it.centerX()
            val cy = it.centerY()
            RectF(cx + (it.left - cx) * bareScale, cy + (it.top - cy) * bareScale,
                cx + (it.right - cx) * bareScale, cy + (it.bottom - cy) * bareScale)
        }
    internal val iconRadius: Float = if (iconBackgroundColor != null) minOf(displayWidth, displayHeight) * iconBackgroundCorner.coerceIn(0, 50) / 100f else graphicRadius * bareScale
    internal val backgroundClip = iconBounds?.takeIf { iconBackgroundColor != null }?.let { rect ->
        android.graphics.Path().apply { addRoundRect(rect, iconRadius, iconRadius, android.graphics.Path.Direction.CW) }
    }
    internal val shader = BitmapShader(image, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).apply {
        // On API 36 a bitmap inside a ComposeShader is sampled without the paint's filtering; the
        // shader can be told itself from API 33. The same as the paint's for the picture alone.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) filterMode = BitmapShader.FILTER_MODE_LINEAR
        if (imageScaleX != 1f || imageScaleY != 1f) setLocalMatrix(Matrix().apply { setScale(imageScaleX, imageScaleY) })
    }

    /**
     * The picture over its glass at rest, in one shader: the tile drawn in one pass, as an opaque
     * one is. Not while the focus comes: the glass grows stronger with it, and the band and the
     * shape's shadow go between it and the picture.
     */
    internal val restingWithGlass: Shader? = restingGlass?.let { ComposeShader(it, shader, PorterDuff.Mode.SRC_OVER) }

    internal val backdrop: TileBackdrop? = if (seeThrough) backdrop else null

    // Separate cached static lighting; never changes with focus or the existing focus shadow.
    private var lightingCorner = -1f
    internal var lightingDecoration: TileLightingDecoration? = null
        private set

    val castsStaticShadow: Boolean get() = lightingDecoration?.castsShadow == true

    init { updateLightingRadius(lightingRadius) }

    /** Preview adjustments do not decode or scan the artwork again. */
    fun updateLighting(style: TileLighting, radius: Float) {
        if (lighting != style) {
            lighting = style
            lightingCorner = -1f
            lightingDecoration = null
        }
        updateLightingRadius(radius)
    }

    fun updateLightingRadius(radius: Float) {
        if (!lighting.enabled || displayWidth <= 0 || displayHeight <= 0) return
        val actualRadius = if (iconBounds != null) iconRadius else radius
        if (lightingCorner == actualRadius) return
        lightingCorner = actualRadius
        val rect = iconBounds ?: RectF(0f, 0f, displayWidth.toFloat(), displayHeight.toFloat())
        if (rect.width() <= 0f || rect.height() <= 0f) return
        val artworkOnly = (iconBounds != null && iconBackgroundColor == null) || (iconBounds == null && backdrop == TileBackdrop.NONE)
        lightingDecoration = TileLightingDecoration(lighting, RectF(rect), actualRadius, image, displayWidth,
            displayHeight, artworkOnly, if (iconBounds != null) bareScale else 1f)
    }

    /** The masks of the picture's shape, placed on the tile at its scale. */
    internal val band = shape?.band?.let { PlacedMask(it, imageScaleX, imageScaleY) }
    internal val shadow = shape?.shadow?.let { PlacedMask(it, imageScaleX, imageScaleY) }

    /**
     * Whether a lifted tile casts Android's shadow of its outline, and a framed one has the frame
     * inside its edge: not where the focus follows the picture's shape.
     */
    val castsOutlineShadow: Boolean = shape == null

    /**
     * How strong that shadow is: whole under an opaque image, lighter under a see-through picture,
     * whose glass it shows through, none where the picture casts its own. A Frosted tile's is whole
     * while the screen has a frost: [TilePainter.outlineAlpha] says.
     */
    val outlineAlpha: Float = when {
        !castsOutlineShadow -> 0f
        seeThrough -> TilePainter.SEE_THROUGH_OUTLINE
        else -> 1f
    }

    /** Whether the tile looks different as the focus comes and goes, besides its zoom and frame. */
    val followsFocus: Boolean = seeThrough

    /**
     * Whether its backdrop is Frosted: the wallpaper behind it, so it's drawn again whenever it
     * moves on the screen, or its zoom changes, which otherwise redraw nothing.
     */
    val frosted: Boolean = seeThrough && backdrop == TileBackdrop.FROSTED

}

/**
 * The backdrop of a screen's Frosted tiles ([TilePainter.frost]): [image], its wallpaper's frosted
 * copy, which covers a space of [width] x [height] px, the window the wallpaper fills; with its
 * shader, the light tint composed over it (a one-color gradient: a bitmap's shader composes only
 * with one of another kind below API 28), made once with it.
 */
class TileFrost(val image: Bitmap, width: Int, height: Int) {
    internal val scaleX = image.width.toFloat() / width
    internal val scaleY = image.height.toFloat() / height

    internal val shader: Shader = run {
        val frost = BitmapShader(image, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).apply {
            // On API 36 a bitmap inside a ComposeShader is sampled without the paint's filtering, blocky stretched.
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) filterMode = BitmapShader.FILTER_MODE_LINEAR
        }
        val tint = Color.argb((TilePainter.FROST_TINT * 255).toInt(), 255, 255, 255)
        ComposeShader(frost, LinearGradient(0f, 0f, 1f, 0f, tint, tint, Shader.TileMode.CLAMP), PorterDuff.Mode.SRC_OVER)
    }
}

/** A mask of a picture's shape, at half the tile's scale, and the [matrix] that draws it in place at the tile's. */
internal class PlacedMask(mask: TileMask<Bitmap>, scaleX: Float = 1f, scaleY: Float = 1f) {
    val image: Bitmap = mask.image
    val matrix = Matrix().apply {
        setScale(TileShapes.SCALE.toFloat(), TileShapes.SCALE.toFloat())
        postTranslate((mask.left * TileShapes.SCALE).toFloat(), (mask.top * TileShapes.SCALE).toFloat())
        postScale(scaleX, scaleY)
    }
}
