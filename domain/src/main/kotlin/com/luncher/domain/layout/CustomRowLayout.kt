package com.luncher.domain.layout

import com.luncher.domain.appearance.HorizontalAlignment

/** One explicit row, with its own height, padding and independently sized tiles (all in px). */
data class CustomRow(
    val height: Int,
    val tiles: List<CustomRowTile>,
    val paddingTop: Int = 0,
    val paddingBottom: Int = 0,
    val alignment: HorizontalAlignment = HorizontalAlignment.LEFT,
    val paddingLeft: Int = 0,
    /** Null uses the global row's name room, zero overrides it off. */
    val nameRoom: Int? = null,
    val centerSection: Boolean = false,
    val sectionAlignment: com.luncher.domain.appearance.VerticalAlignment = com.luncher.domain.appearance.VerticalAlignment.CENTER,
) {
    init {
        require(height > 0 && paddingTop >= 0 && paddingBottom >= 0 && paddingLeft >= 0 && (nameRoom == null || nameRoom >= 0))
    }
}

/** A square or rectangular tile, with extra space to either side. */
data class CustomRowTile(val width: Int, val height: Int, val before: Int = 0, val after: Int = 0) {
    init {
        require(width > 0 && height > 0 && before >= 0 && after >= 0)
    }
}

/**
 * An explicitly arranged set of rows. A row may extend beyond the viewport; the home view
 * scrolls the content to show the focused tile. Up/Down selects the nearest tile centre in the
 * next non-empty row. Empty rows still reserve their height, but cannot receive focus.
 */
class CustomRowLayout(
    rows: List<CustomRow>,
    width: Int,
    gap: Int,
    nameHeight: Int = 0,
) : TileLayout, TileMoves {
    private data class Position(val row: Int, val left: Int, val top: Int, val width: Int, val height: Int)

    val rowCount: Int = rows.size
    private val rowWidths = IntArray(rowCount)
    private val rowStarts = IntArray(rowCount)
    private val rowEnds = IntArray(rowCount)
    private val namesByRow = IntArray(rowCount) { rows[it].nameRoom ?: nameHeight }
    private val sectionStarts = BooleanArray(rowCount) { rows[it].centerSection }
    private val sectionAlignment = rows.map { it.sectionAlignment }
    private val rowContentStarts = IntArray(rowCount)
    private val positions: List<Position>
    private val up: IntArray
    private val down: IntArray
    override val contentWidth: Int
    override val contentHeight: Int

    init {
        require(width >= 0 && gap >= 0 && nameHeight >= 0)
        val placements = mutableListOf<Position>()
        var maxWidth = width
        var top = 0
        rows.forEachIndexed { rowIndex, row ->
            rowStarts[rowIndex] = top
            rowContentStarts[rowIndex] = top + row.paddingTop
            val rowWidth = row.paddingLeft + row.tiles.sumOf { it.before + it.width + it.after } +
                gap * (row.tiles.size - 1).coerceAtLeast(0)
            rowWidths[rowIndex] = maxOf(width, rowWidth)
            val room = (width - rowWidth).coerceAtLeast(0)
            var left = row.paddingLeft + when (row.alignment) {
                HorizontalAlignment.LEFT -> 0
                HorizontalAlignment.CENTER -> room / 2
                HorizontalAlignment.RIGHT -> room
            }
            val rowHeight = maxOf(row.height, row.tiles.maxOfOrNull { it.height } ?: 0)
            for (tile in row.tiles) {
                left += tile.before
                placements += Position(rowIndex, left, top + row.paddingTop + (rowHeight - tile.height) / 2, tile.width, tile.height)
                left += tile.width + tile.after + gap
            }
            maxWidth = maxOf(maxWidth, rowWidth)
            top += row.paddingTop + rowHeight + row.paddingBottom + if (row.tiles.isEmpty()) 0 else namesByRow[rowIndex]
            rowEnds[rowIndex] = top
            if (rowIndex < rows.lastIndex) top += gap
        }
        positions = placements
        contentWidth = maxWidth
        contentHeight = top
        val nonEmptyRows = placements.indices.groupBy { positions[it].row }.values.toList()
        up = IntArray(placements.size) { -1 }
        down = IntArray(placements.size) { -1 }
        for (row in nonEmptyRows.indices) {
            for (index in nonEmptyRows[row]) {
                nonEmptyRows.getOrNull(row - 1)?.let { up[index] = nearest(it, index) }
                nonEmptyRows.getOrNull(row + 1)?.let { down[index] = nearest(it, index) }
            }
        }
    }

    override val tileWidth: Int get() = positions.firstOrNull()?.width ?: 0
    override val tileHeight: Int get() = positions.firstOrNull()?.height ?: 0
    override fun width(index: Int) = positions[index].width
    override fun height(index: Int) = positions[index].height
    override fun left(index: Int) = positions[index].left
    override fun top(index: Int) = positions[index].top
    override fun row(index: Int) = positions[index].row
    override fun slot(index: Int): Int = centreTwice(index)

    /** The horizontal offset is independent for each row; short rows never scroll. */
    fun maxRowScroll(row: Int, viewport: Int): Int = (rowWidths[row] - viewport.coerceAtLeast(0)).coerceAtLeast(0)

    /** Reveal a tile, keeping the row's existing offset where it already fits; never wrap. */
    fun reveal(index: Int, from: Int, viewport: Int): Int {
        val available = viewport.coerceAtLeast(0)
        val start = left(index)
        val end = start + width(index)
        val offset = when {
            start < from -> start
            end > from + available -> end - available
            else -> from
        }
        return offset.coerceIn(0, maxRowScroll(row(index), available))
    }

    /** Each marker begins a new viewport section; the default first section stays unchanged. */
    fun sectionRows(index: Int): IntRange? {
        if (sectionStarts.none { it }) return null
        val row = row(index)
        val start = (row downTo 0).firstOrNull { sectionStarts[it] } ?: 0
        val end = ((row + 1)..rowCount - 1).firstOrNull { sectionStarts[it] }?.minus(1) ?: (rowCount - 1)
        return start..end
    }

    fun sectionStart(index: Int): Int? = sectionRows(index)?.first?.takeIf { sectionStarts[it] }

    /** Center this whole section when it fits. Otherwise scroll only within its boundaries. */
    fun revealSection(index: Int, from: Int, viewport: Int): Int? {
        val section = sectionRows(index) ?: return null
        val marked = sectionStarts[section.first]
        val top = if (marked) rowContentStarts[section.first] else rowStarts[section.first]
        val end = rowEnds[section.last]
        val room = viewport.coerceAtLeast(0)
        val remaining = end - top
        if (remaining <= room) {
            val spare = room - remaining
            return if (!marked) top else top - when (sectionAlignment[section.first]) {
                com.luncher.domain.appearance.VerticalAlignment.TOP -> 0
                com.luncher.domain.appearance.VerticalAlignment.CENTER -> spare / 2
                com.luncher.domain.appearance.VerticalAlignment.BOTTOM -> spare
            }
        }
        if (marked && row(index) == section.first) return top
        return revealVertically(index, from, room).coerceIn(top, (end - room).coerceAtLeast(top))
    }

    /** Reveal a whole row (including its explicit spacing) when it fits. Returning to the
     * first row restores the top of the content, not just the first tile's top edge. For a row
     * taller than the viewport, the selected tile remains the fallback. */
    fun revealVertically(index: Int, from: Int, viewport: Int): Int {
        val available = viewport.coerceAtLeast(0)
        val row = row(index)
        val tileStart = top(index)
        val tileEnd = tileStart + height(index) + namesByRow[row]
        val rowStart = rowStarts[row]
        val rowEnd = rowEnds[row]
        val (start, end) = when {
            rowEnd - rowStart <= available -> rowStart to rowEnd
            tileEnd - rowStart <= available -> rowStart to tileEnd
            else -> tileStart to tileEnd
        }
        val target = when {
            row == 0 && end <= available -> 0
            start < from -> start
            end > from + available -> end - available
            else -> from
        }
        return target.coerceIn(0, (contentHeight - available).coerceAtLeast(0))
    }

    private fun centreTwice(index: Int): Int = 2 * left(index) + width(index)

    private fun nearest(candidates: List<Int>, index: Int): Int =
        candidates.minByOrNull { kotlin.math.abs(centreTwice(it) - centreTwice(index)) } ?: -1

    override fun indexToward(index: Int, direction: Direction): Int? = when (direction) {
        Direction.LEFT -> (index - 1).takeIf { it >= 0 }
        Direction.RIGHT -> (index + 1).takeIf { it < positions.size }
        Direction.UP -> up[index].takeIf { it >= 0 }
        Direction.DOWN -> down[index].takeIf { it >= 0 }
    }
}
