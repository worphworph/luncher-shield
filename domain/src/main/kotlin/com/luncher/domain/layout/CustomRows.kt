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
    iconTiles: List<Boolean> = List(placements.size) { false },
): CustomRowLayout? {
    require(iconTiles.size == placements.size)
    if (placements.none { it != null } && iconTiles.none { it }) return null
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
    val automatic = placements.indices.filter { placements[it] == null }
    if (automatic.isNotEmpty()) {
        val columns = TileGrid.columnsFor(width, px(geometry.tileWidthDp), normal.gap)
        val size = normal.tileSize(width)
        val tile = CustomRowTile(size.width.coerceAtLeast(1), size.height.coerceAtLeast(1))
        val square = CustomRowTile(tile.height, tile.height)
        for (group in automatic.chunked(columns)) {
            rows += CustomRow(tile.height, group.map { if (iconTiles[it]) square else tile }, alignment = geometry.horizontalAlignment)
        }
    }
    return CustomRowLayout(rows, width.coerceAtLeast(0), normal.gap, normal.nameRoom)
}
