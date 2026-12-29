package com.luncher.launcher.home

import android.content.Context
import android.util.AttributeSet
import android.view.View
import android.view.ViewGroup
import android.widget.Scroller
import com.luncher.domain.appearance.TileGeometry
import com.luncher.domain.appearance.TileStyle
import com.luncher.domain.apps.TilePlacement
import com.luncher.domain.layout.CustomRowLayout
import com.luncher.domain.layout.customRows
import com.luncher.domain.layout.Direction
import com.luncher.domain.layout.TileFocus
import com.luncher.domain.layout.TileLayout
import com.luncher.domain.layout.TileLayouts
import com.luncher.domain.layout.TileMoves
import com.luncher.domain.layout.TilePlace
import com.luncher.launcher.ui.TileFrost
import com.luncher.launcher.ui.screenSize

/**
 * The home screen's app tiles, placed where a [TileLayout] says, scrolled so the focused tile stays
 * in view. The arrangement itself (grid, columns, alignment, placement) is the layout's decision,
 * made in :domain, where [TileLayouts] picks it for the [tileGeometry]. How each tile is drawn
 * ([tileStyle]) is in [paints], which all the tiles share.
 *
 * While names show, the focused tile, or every tile, draws its app's name below itself, in the
 * room the layout leaves below each row; this view doesn't clip its tiles (clipChildren, in home_activity.xml),
 * so the name and a zoomed or lifted tile's shadow show past a tile's bounds.
 *
 * D-pad focus goes where the layout's [TileFocus] says, a rule of :domain: Android's own search
 * would go to the nearest view that way anywhere, past the end of a row to another row or to the
 * top bar, and pick one of two tiles as near by itself. Only Up out of the first row is left to
 * Android's search, which finds the top bar. [requestChildFocus] then scrolls to the focused tile.
 * Padding is the TV's overscan margin, and leaves room for the focused tile's zoom.
 */
internal class AppTilesView(context: Context, attrs: AttributeSet?) : ViewGroup(context, attrs) {

    private val pixelsPerDp = resources.displayMetrics.density
    private val scroller = Scroller(context)
    private val rowScroller = Scroller(context)
    // A section switch is a viewport slide: independent from focus scrolling, even when both
    // sections happen to have identical scroll targets. It never snapshots a bitmap.
    private val sectionScroller = Scroller(context, android.view.animation.DecelerateInterpolator(1.5f))
    private var sectionDirection = 1
    private var previousSectionScroll = 0
    private var sectionTravel = 0
    private var sectionProgress = 1f
    private var rowOffsets = IntArray(0)
    private var scrollingRow = -1
    private var activeSection: IntRange? = null
    private var outgoingSection: IntRange? = null
    private var layoutGeneration = 0
    private var laidOutGeneration = -1
    private var hasStaticLighting = false

    /** What every tile draws with: give it to each new tile. */
    val paints = TilePaints(context)

    /**
     * Where the tiles go and how big they are, from the home screen's appearance. Its default is
     * the home screen without settings. Whether the tiles' names show is part of it: the rows
     * leave the names room ([TilePaints.nameHeight]), so it changes the layout.
     */
    var tileGeometry: TileGeometry = TileGeometry()
        set(value) {
            if (field == value) return
            field = value
            layouts = TileLayouts(value, pixelsPerDp, paints.nameHeight)
            paints.names = value.appName
            for (i in 0 until childCount) getChildAt(i).invalidate()
            requestLayout()
        }

    private var layouts = TileLayouts(tileGeometry, pixelsPerDp, paints.nameHeight)

    /** The focus's color, its frame's or its band's around a picture's shape: the theme's accent, as the home screen shows it. */
    var accent: Int = paints.painter.accent
        set(value) {
            if (field == value) return
            field = value
            paints.painter.accent = value
            for (i in 0 until childCount) (getChildAt(i) as? AppTileView)?.invalidateAccent()
        }

    /** Where this view is in the window, found as it's laid out: the views around it don't move it on the home screen otherwise. */
    private val placeInWindow = IntArray(2)

    /**
     * Where the tiles' origin is in the window, this view's place less its scroll: a tile at
     * (left, top) shows that much further. Kept as this view is laid out and scrolled, so a Frosted
     * tile, drawn, knows where it is without asking Android up the views at each frame.
     */
    val origin = IntArray(2)

    /**
     * The Frosted tiles' backdrop, the wallpaper's frosted copy; none without a wallpaper, when
     * they're drawn as Light glass. A new one redraws them, and their outline's shadow.
     */
    var frost: TileFrost?
        get() = paints.painter.frost
        set(value) {
            if (value === paints.painter.frost) return
            paints.painter.frost = value
            for (i in 0 until childCount) (getChildAt(i) as AppTileView).frostChanged()
        }

    /**
     * How the tiles are drawn, from the home screen's appearance: a new one changes [paints] and
     * restyles the tiles, with the places and images they have.
     */
    var tileStyle: TileStyle = TileStyle()
        set(value) {
            if (field == value) return
            val iconCornersChanged = field.iconCornerPercent != value.iconCornerPercent
            field = value
            paints.corners = value.corners
            paints.iconCornerPercent = value.iconCornerPercent
            paints.framed = value.focusFrame
            paints.painter.frameThicknessDp = value.frameThicknessDp
            paints.painter.frameOpacity = value.frameOpacity
            paints.painter.fadeFrame = value.frameFade
            for (i in 0 until childCount) (getChildAt(i) as AppTileView).restyle(iconCornersChanged)
        }

    /**
     * Where the tiles go, kept while what it's made from stays the same: the width and height,
     * the number of tiles and [tileGeometry], each compared in [onMeasure] with the value the
     * layout was made from. Moving an app changes none of them, only which tile is where, so it
     * lays the tiles out again without allocating (docs/ARCHITECTURE.md, rule 5).
     * Anything a layout comes to depend on is compared there too.
     */
    private var tileLayout: TileLayout = layouts.tiles(childCount, width = 0, height = 0)
    private var layoutWidth = 0
    private var layoutHeight = 0
    private var layoutTileCount = 0
    private var layoutGeometry = tileGeometry
    private var layoutPlacements: List<TilePlacement?> = emptyList()
    private var layoutIcons: List<Boolean> = emptyList()

    /** Where the D-pad takes the focus among the tiles as [tileLayout] places them: made with it. */
    private var tileFocus: TileFocus = layouts.focus(childCount, width = 0)

    /**
     * Where [tile], one of these tiles, shows on the screen now, scrolled as it is, before its zoom:
     * its place in the window, which covers the screen, as the wallpaper and its frost do.
     */
    fun placeOf(tile: View): TilePlace {
        val screen = context.screenSize()
        return TilePlace(origin[0] + tile.left, origin[1] + tile.top, screen.width, screen.height)
    }

    /** How tiles move among [tileCount] of them, in the arrangement this view shows them in. */
    fun movesFor(tileCount: Int): TileMoves {
        val custom = tileLayout as? CustomRowLayout ?: return layouts.moves(tileCount, width - paddingLeft - paddingRight)
        if (layoutPlacements.none { it != null }) return custom
        // Row changes are explicit tile settings; Move keeps the order within each row.
        return object : TileMoves by custom {
            override fun indexToward(index: Int, direction: Direction): Int? =
                custom.indexToward(index, direction)?.takeIf { custom.row(it) == custom.row(index) }
        }
    }

    /** Moves the tile at [from] to [to], the others shifting to make room. Focus stays on it. */
    fun moveTile(from: Int, to: Int) {
        if (from == to) return
        val tile = getChildAt(from)
        // Detached, not removed: removing would take the focus away from it.
        detachViewFromParent(from)
        attachViewToParent(tile, to, tile.layoutParams)
        tileFocus.forget()   // the tile the focus came from may have moved
        requestLayout()
        invalidate()
    }

    /** Make automatic rows explicit in their displayed order when individual row settings are requested. */
    fun automaticPlacements(apps: List<com.luncher.domain.apps.HomeApp>, selected: Int, name: com.luncher.domain.appearance.AppName?, centerSection: Boolean = false, sectionAlignment: com.luncher.domain.appearance.VerticalAlignment = com.luncher.domain.appearance.VerticalAlignment.CENTER): Map<com.luncher.domain.apps.LaunchableApp, com.luncher.domain.apps.TilePlacement>? {
        if (apps.size != childCount || selected !in apps.indices || apps[selected].customization.placement != null || layoutTileCount != childCount) return null
        val automatic = apps.indices.filter { apps[it].customization.placement == null }.groupBy { tileLayout.top(it) }.toSortedMap().values.toList()
        val start = apps.mapNotNull { it.customization.placement?.row }.maxOrNull() ?: 0
        if (start + automatic.size > 99) return null
        fun dp(px: Int) = (px / pixelsPerDp).toInt()
        return buildMap {
            automatic.forEachIndexed { row, indices ->
                val rowMode = if (selected in indices) name else null
                for (i in indices) put(apps[i].launchable, com.luncher.domain.apps.TilePlacement(start + row + 1,
                    dp(tileLayout.width(i)).coerceIn(48,800), dp(tileLayout.height(i)).coerceIn(32,450), rowAppName = rowMode, centerSection = centerSection && selected in indices, sectionAlignment = sectionAlignment))
            }
        }
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val width = MeasureSpec.getSize(widthMeasureSpec)
        val height = MeasureSpec.getSize(heightMeasureSpec)
        val tilesWidth = width - paddingLeft - paddingRight
        val tilesHeight = height - paddingTop - paddingBottom
        hasStaticLighting = (0 until childCount).any { i ->
            (getChildAt(i) as? AppTileView)?.app?.customization?.image?.lighting?.enabled == true
        }
        val iconTiles = (0 until childCount).map { i ->
            (getChildAt(i) as? AppTileView)?.app?.customization?.image?.let { it.useAppIcon && it.picture == null } == true
        }
        val placementsChanged = layoutIcons != iconTiles || layoutPlacements.size != childCount || (0 until childCount).any {
            layoutPlacements[it] != (getChildAt(it) as? AppTileView)?.app?.customization?.placement
        }
        if (tilesWidth != layoutWidth || tilesHeight != layoutHeight || childCount != layoutTileCount ||
            tileGeometry != layoutGeometry || placementsChanged
        ) {
            val placements = if (placementsChanged) (0 until childCount).map { (getChildAt(it) as? AppTileView)?.app?.customization?.placement } else layoutPlacements
            val custom = customRows(placements, tileGeometry, pixelsPerDp, tilesWidth, paints.nameHeight, iconTiles)
            tileLayout = custom ?: layouts.tiles(childCount, tilesWidth, tilesHeight)
            layoutGeneration++
            rowScroller.forceFinished(true)
            scrollingRow = -1
            if (custom == null) rowOffsets = IntArray(0)
            else if (placementsChanged || rowOffsets.size != custom.rowCount) rowOffsets = IntArray(custom.rowCount)
            for (row in rowOffsets.indices) rowOffsets[row] = rowOffsets[row].coerceIn(0, custom!!.maxRowScroll(row, tilesWidth))
            tileFocus = if (custom == null) layouts.focus(childCount, tilesWidth) else TileFocus(custom, childCount)
            layoutPlacements = placements
            layoutIcons = iconTiles
            layoutWidth = tilesWidth
            layoutHeight = tilesHeight
            layoutTileCount = childCount
            layoutGeometry = tileGeometry
        }
        for (i in 0 until childCount) {
            val tileWidth = MeasureSpec.makeMeasureSpec(tileLayout.width(i), MeasureSpec.EXACTLY)
            val tileHeight = MeasureSpec.makeMeasureSpec(tileLayout.height(i), MeasureSpec.EXACTLY)
            getChildAt(i).measure(tileWidth, tileHeight)
        }
        setMeasuredDimension(width, height)
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        // It may have moved in the window (the top bar's height changed, say), its tiles with it.
        getLocationInWindow(placeInWindow)
        origin[0] = placeInWindow[0] - scrollX
        origin[1] = placeInWindow[1] - scrollY
        if (changed) placesChanged()
        val custom = tileLayout as? CustomRowLayout
        rowScroller.forceFinished(true)
        scrollingRow = -1
        for (i in 0 until childCount) {
            val left = paddingLeft + tileLayout.left(i) - if (custom == null) 0 else rowOffsets[custom.row(i)]
            val top = paddingTop + tileLayout.top(i)
            getChildAt(i).layout(left, top, left + tileLayout.width(i), top + tileLayout.height(i))
        }
        val sameLayout = laidOutGeneration == layoutGeneration && !changed
        val hadLayout = laidOutGeneration >= 0
        laidOutGeneration = layoutGeneration
        val focused = focusedChild
        if (focused != null && custom != null) {
            val next = custom.sectionRows(indexOfChild(focused))
            val prior = activeSection
            val destination = targetScrollY(focused, if (scroller.isFinished) scrollY else scroller.finalY)
            // Focus can arrive while Android has requested a layout. Start the section effect here
            // as well, otherwise the first frame would jump straight to the new section.
            if (hadLayout && prior != null && next != null && prior != next) {
                revealRow(focused, animate = false)
                startSectionSlide(prior, next, destination)
                return
            }
            if (!sectionScroller.isFinished && prior == next && sameLayout) {
                postInvalidateOnAnimation()
                return
            }
            if (sameLayout && !scroller.isFinished && destination == scroller.finalY) {
                postInvalidateOnAnimation()
                return
            }
        }
        // Geometry really changed: keep focus visible without stale row indices.
        finishSectionSlide()
        scroller.forceFinished(true)
        updateSection(focused)
        if (focused != null) {
            if (custom != null) revealRow(focused, animate = false)
            scrollTo(if (custom == null) targetScrollX(focused, scrollX) else 0, targetScrollY(focused, scrollY))
        } else {
            scrollTo(scrollX.coerceIn(0, maxScrollX()), scrollY.coerceIn(0, maxScrollY()))
        }
    }

    override fun focusSearch(focused: View, direction: Int): View? {
        val arrow = when (direction) {
            FOCUS_LEFT -> Direction.LEFT
            FOCUS_RIGHT -> Direction.RIGHT
            FOCUS_UP -> Direction.UP
            FOCUS_DOWN -> Direction.DOWN
            else -> null
        }
        val index = indexOfChild(focused)
        // Until the next measure, tiles added or removed, or a new geometry, aren't in tileFocus yet.
        val current = childCount == layoutTileCount && tileGeometry == layoutGeometry && (tileLayout !is CustomRowLayout || !isLayoutRequested)
        if (arrow != null && index >= 0 && current) {
            // The focused tile itself where the focus stays, which moves nothing.
            tileFocus.toward(index, arrow)?.let { return getChildAt(it) }
        }
        return super.focusSearch(focused, direction)
    }

    override fun requestChildFocus(child: View, focused: View) {
        super.requestChildFocus(child, focused)
        if (isLayoutRequested) return   // positions aren't known yet; onLayout scrolls
        // From where a running scroll is heading, so fast key presses don't fall behind.
        val fromX = if (scroller.isFinished) scrollX else scroller.finalX
        val fromY = if (scroller.isFinished) scrollY else scroller.finalY
        val custom = tileLayout is CustomRowLayout
        if (custom) revealRow(child, animate = true)
        val next = (tileLayout as? CustomRowLayout)?.sectionRows(indexOfChild(child))
        val prior = activeSection
        val destination = targetScrollY(child, fromY)
        if (prior != null && next != null && prior != next) {
            startSectionSlide(prior, next, destination)
            return
        }
        if (!sectionScroller.isFinished && prior == next && destination == scrollY) return
        finishSectionSlide()
        updateSection(child)
        val dx = if (custom) -scrollX else targetScrollX(child, fromX) - scrollX
        val dy = destination - scrollY
        if (dx == 0 && dy == 0) { invalidate(); return }
        scroller.startScroll(scrollX, scrollY, dx, dy, SCROLL_DURATION_MS)
        postInvalidateOnAnimation()
    }

    private fun startSectionSlide(prior: IntRange, next: IntRange, destination: Int) {
        finishSectionSlide()
        scroller.forceFinished(true)
        previousSectionScroll = scrollY
        sectionDirection = if (next.first > prior.first) 1 else -1
        sectionTravel = height.coerceAtLeast(1)
        sectionProgress = 0f
        outgoingSection = prior
        activeSection = next
        scrollTo(0, destination)
        sectionScroller.startScroll(0, 0, SECTION_PROGRESS, 0, SECTION_SCROLL_DURATION_MS)
        postInvalidateOnAnimation()
    }

    private fun finishSectionSlide() {
        sectionScroller.forceFinished(true)
        sectionProgress = 1f
        outgoingSection = null
    }

    override fun onScrollChanged(l: Int, t: Int, oldl: Int, oldt: Int) {
        super.onScrollChanged(l, t, oldl, oldt)
        origin[0] = placeInWindow[0] - l
        origin[1] = placeInWindow[1] - t
        // Scrolling moves the tiles without drawing them again.
        placesChanged()
    }

    /** Tells every tile it moved on the screen: the Frosted ones draw again. */
    private fun placesChanged() {
        for (i in 0 until childCount) (getChildAt(i) as AppTileView).placeChanged()
    }

    override fun computeScroll() {
        if (scrollingRow >= 0 && rowScroller.computeScrollOffset()) {
            applyRowOffset(scrollingRow, rowScroller.currX)
            postInvalidateOnAnimation()
        }
        if (scroller.computeScrollOffset()) {
            scrollTo(scroller.currX, scroller.currY)
            postInvalidateOnAnimation()
        }
        if (sectionScroller.computeScrollOffset()) {
            sectionProgress = sectionScroller.currX.toFloat() / SECTION_PROGRESS
            postInvalidateOnAnimation()
        }
        if (sectionScroller.isFinished && outgoingSection != null) {
            finishSectionSlide()
            invalidate()
        }
    }

    /** Move just the focused row sideways, leaving every other row at its own offset. */
    private fun revealRow(child: View, animate: Boolean) {
        val custom = tileLayout as? CustomRowLayout ?: return
        val index = indexOfChild(child)
        if (index !in 0 until childCount) return
        val row = custom.row(index)
        if (scrollingRow >= 0 && scrollingRow != row && !rowScroller.isFinished) {
            applyRowOffset(scrollingRow, rowScroller.finalX)
            rowScroller.forceFinished(true)
        }
        val current = rowOffsets[row]
        val from = if (scrollingRow == row && !rowScroller.isFinished) rowScroller.finalX else current
        val target = custom.reveal(index, from, width - paddingLeft - paddingRight)
        scrollingRow = row
        if (target == current || !animate) {
            rowScroller.forceFinished(true)
            applyRowOffset(row, target)
        } else {
            rowScroller.startScroll(current, 0, target - current, 0, SCROLL_DURATION_MS)
            postInvalidateOnAnimation()
        }
    }

    private fun applyRowOffset(row: Int, offset: Int) {
        val custom = tileLayout as? CustomRowLayout ?: return
        if (row !in rowOffsets.indices) return
        val delta = rowOffsets[row] - offset
        if (delta == 0) return
        rowOffsets[row] = offset
        for (index in 0 until childCount) {
            if (custom.row(index) != row) continue
            val tile = getChildAt(index) as AppTileView
            tile.offsetLeftAndRight(delta)
            tile.placeChanged()
        }
    }

    private fun targetScrollX(child: View, from: Int) =
        scrollToShow(child.left - paddingLeft, child.right + paddingRight, from, width, maxScrollX())

    private fun updateSection(child: View?) {
        val custom = tileLayout as? CustomRowLayout
        val index = indexOfChild(child)
        val next = if (custom != null && index in 0 until childCount) custom.sectionRows(index) else null
        if (activeSection != next) {
            activeSection = next
            invalidate()
        }
    }

    /**
     * Static light casts shadows in a single underlay, behind every tile. A neighboring tile's
     * artwork therefore never gets darkened by a later sibling's shadow. The caster stays at
     * its row position (not the focused tile's transient zoom); geometry and focus are untouched.
     */
    override fun dispatchDraw(canvas: android.graphics.Canvas) {
        if (!hasStaticLighting) {
            super.dispatchDraw(canvas)
            return
        }
        val section = activeSection
        val custom = tileLayout as? CustomRowLayout
        val viewport = canvas.save()
        canvas.clipRect(scrollX, scrollY, scrollX + width, scrollY + height)
        for (index in 0 until childCount) {
            val tile = getChildAt(index) as? AppTileView ?: continue
            val parts = tile.parts ?: continue
            if (tile.visibility != View.VISIBLE || !parts.castsStaticShadow) continue
            var offset = 0f
            if (section != null && custom != null && index in 0 until layoutTileCount) {
                val row = custom.row(index)
                val incoming = row in section
                val outgoing = outgoingSection?.contains(row) == true
                if (!incoming && !outgoing) continue
                if (outgoingSection != null) offset = com.luncher.domain.layout.sectionSlideOffset(
                    incoming, sectionProgress, sectionTravel, sectionDirection, scrollY - previousSectionScroll)
            }
            val left = tile.x
            val top = tile.y + offset
            // Conservatively cull only off-screen casters, leaving room for their bounded blur.
            val room = minOf(tile.width, tile.height).toFloat()
            if (left + tile.width + room < scrollX || left - room > scrollX + width ||
                top + tile.height + room < scrollY || top - room > scrollY + height) continue
            val saved = canvas.save()
            canvas.translate(left, top)
            paints.painter.drawStaticShadow(canvas, parts)
            canvas.restoreToCount(saved)
        }
        canvas.restoreToCount(viewport)
        super.dispatchDraw(canvas)
    }

    // The incoming and outgoing sections move as two viewport pages; no offscreen bitmaps and no
    // changing the children or their focus. Other sections remain invisible.
    override fun drawChild(canvas: android.graphics.Canvas, child: View, drawingTime: Long): Boolean {
        val section = activeSection
        val custom = tileLayout as? CustomRowLayout
        val index = indexOfChild(child)
        if (section == null || custom == null || index !in 0 until layoutTileCount) return super.drawChild(canvas, child, drawingTime)
        val row = custom.row(index)
        val incoming = row in section
        val outgoing = outgoingSection?.contains(row) == true
        if (!incoming && !outgoing) return false
        if (outgoingSection == null) return super.drawChild(canvas, child, drawingTime)
        val progress = sectionProgress
        val offset = com.luncher.domain.layout.sectionSlideOffset(incoming, progress, sectionTravel,
            sectionDirection, scrollY - previousSectionScroll)
        val save = canvas.save()
        canvas.clipRect(scrollX, scrollY, scrollX + width, scrollY + height)
        canvas.translate(0f, offset)
        val result = super.drawChild(canvas, child, drawingTime)
        canvas.restoreToCount(save)
        return result
    }

    // The focused tile's name too, below it, while names show.
    private fun targetScrollY(child: View, from: Int): Int {
        val custom = tileLayout as? CustomRowLayout
        val index = indexOfChild(child)
        return if (custom != null && index in 0 until childCount)
            custom.revealSection(index, from, height - paddingTop - paddingBottom) ?: custom.revealVertically(index, from, height - paddingTop - paddingBottom)
        else scrollToShow(child.top - paddingTop, child.bottom + layouts.nameRoom + paddingBottom, from, height, maxScrollY())
    }

    /** The scroll position nearest to [from] that shows [start] to [end] within [size], if it fits. */
    private fun scrollToShow(start: Int, end: Int, from: Int, size: Int, max: Int): Int {
        val scroll = when {
            start < from -> start
            end > from + size -> end - size
            else -> from
        }
        return scroll.coerceIn(0, max)
    }

    private fun maxScrollX() = if (tileLayout is CustomRowLayout) 0 else (paddingLeft + tileLayout.contentWidth + paddingRight - width).coerceAtLeast(0)

    private fun maxScrollY() = (paddingTop + tileLayout.contentHeight + paddingBottom - height).coerceAtLeast(0)

    private companion object {
        const val SCROLL_DURATION_MS = 200
        const val SECTION_SCROLL_DURATION_MS = 460
        const val SECTION_PROGRESS = 1000
    }
}
