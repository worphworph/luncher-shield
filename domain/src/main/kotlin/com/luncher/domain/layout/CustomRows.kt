package com.luncher.domain.layout

import com.luncher.domain.appearance.TileGeometry
import com.luncher.domain.apps.TilePlacement
import kotlin.math.roundToInt

/**
 * Explicit rows first, then the ordinary unassigned apps in automatic rows. The input order is
 * the displayed app order (explicit rows sorted, retaining the user's order inside each row).
 */
fun customRows(
    placements: List<TilePlacement?>,
    geometry: TileGeometry,
    pixelsPerDp: Float,
    width: Int,
    nameHeight: Int,
): CustomRowLayout? {
    if (placements.none { it != null }) return null
    fun px(dp: Int) = (dp * pixelsPerDp).roundToInt().coerceAtLeast(1)
    fun padding(dp: Int) = (dp * pixelsPerDp).roundToInt().coerceAtLeast(0)
    val normal = TileLayouts(geometry, pixelsPerDp, nameHeight)
    val rows = mutableListOf<CustomRow>()
    placements.filterNotNull().groupBy { it.row }.toSortedMap().values.forEach { row ->
        rows += CustomRow(px(row.maxOf { it.rowHeightDp }), row.map {
            CustomRowTile(px(it.widthDp), px(it.heightDp), padding(it.beforeDp), padding(it.afterDp))
        }, paddingTop = padding(row.maxOf { it.rowTopDp }), paddingBottom = padding(row.maxOf { it.rowBottomDp }),
            alignment = geometry.horizontalAlignment, paddingLeft = padding(row.maxOf { it.rowLeftDp }),
            nameRoom = if ((row.first().rowAppName ?: geometry.appName) == com.luncher.domain.appearance.AppName.OFF) 0 else nameHeight,
            centerSection = row.first().centerSection, sectionAlignment = row.first().sectionAlignment)
    }
    val automatic = placements.count { it == null }
    if (automatic > 0) {
        val columns = TileGrid.columnsFor(width, px(geometry.tileWidthDp), normal.gap)
        val size = normal.tileSize(width)
        val tile = CustomRowTile(size.width.coerceAtLeast(1), size.height.coerceAtLeast(1))
        var remaining = automatic
        while (remaining > 0) {
            val count = minOf(columns, remaining)
            rows += CustomRow(tile.height, List(count) { tile }, alignment = geometry.horizontalAlignment)
            remaining -= count
        }
    }
    return CustomRowLayout(rows, width.coerceAtLeast(0), normal.gap, normal.nameRoom)
}
