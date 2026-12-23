package com.luncher.domain.arrange

import com.luncher.domain.apps.ArrangedApps
import com.luncher.domain.apps.AppCustomization
import com.luncher.domain.apps.LaunchableApp
import com.luncher.domain.apps.TilePlacement
import com.luncher.domain.layout.Direction

/** Explicit rows: a vertical move inserts the held tile, rather than exchanging tiles. */
class RowMoveSession(
    start: ArrangedApps,
    private val held: LaunchableApp,
    private val fit: Boolean,
    automatic: Map<LaunchableApp, TilePlacement> = emptyMap(),
) {
    var arranged = if (automatic.isEmpty()) start else start.withMovedTiles(start.shown, automatic)
        private set
    var moved = false
        private set
    val heldIndex get() = arranged.shown.indexOfFirst { it.launchable == held }

    init {
        require(heldIndex >= 0 && arranged.shown.all { it.customization.placement != null })
    }

    fun move(direction: Direction): Boolean {
        val rows = arranged.shown.groupBy { it.customization.placement!!.row }.toSortedMap()
            .values.map { it.toMutableList() }.toMutableList()
        val sourceIndex = rows.indexOfFirst { row -> row.any { it.launchable == held } }
        val source = rows[sourceIndex]
        val column = source.indexOfFirst { it.launchable == held }
        val app = source[column]
        if (direction == Direction.LEFT || direction == Direction.RIGHT) {
            val to = column + if (direction == Direction.LEFT) -1 else 1
            if (to !in source.indices) return false
            source.removeAt(column)
            source.add(to, app)
            arranged = arranged.withMovedTiles(rows.flatten(), emptyMap())
        } else {
            val destinationIndex = sourceIndex + if (direction == Direction.UP) -1 else 1
            if (destinationIndex < 0) return false
            val placement = app.customization.placement!!
            val changes = mutableMapOf<LaunchableApp, TilePlacement>()
            val styles = mutableMapOf<LaunchableApp, AppCustomization>()
            val target = rows.getOrNull(destinationIndex)
            if (target == null) {
                // A singleton at the bottom would just create another empty row on every press.
                if (source.size == 1) return false
                val nextRow = (arranged.moveCustomizations().values.mapNotNull { it.placement?.row }.maxOrNull() ?: placement.row) + 1
                if (nextRow > 99) return false
                source.removeAt(column)
                rows.add(mutableListOf(app))
                changes[held] = placement.copy(row = nextRow, centerSection = false)
            } else {
                val referenceApp = target[column.coerceAtMost(target.lastIndex)]
                val reference = referenceApp.customization.placement!!
                if (fit) {
                    // Prefer the same destination column, or its closest icon tile for icon styling.
                    val isIcon = app.customization.image?.let { it.useAppIcon && it.picture == null } == true
                    val style = if (isIcon) target.withIndex().filter { (_, tile) ->
                        tile.customization.image?.let { it.useAppIcon && it.picture == null } == true
                    }.minByOrNull { kotlin.math.abs(it.index - column) }?.value ?: referenceApp else referenceApp
                    styles[held] = style.customization
                }
                // When the start of a section disappears, its next remaining row inherits the marker.
                if (source.size == 1 && placement.centerSection) {
                    val next = rows.getOrNull(sourceIndex + 1)
                    val nextPlacement = next?.firstOrNull()?.customization?.placement
                    if (next != null && nextPlacement != null && !nextPlacement.centerSection) {
                        for (item in next) changes[item.launchable] = item.customization.placement!!.copy(
                            centerSection = true, sectionAlignment = placement.sectionAlignment)
                    }
                }
                val rowSettings = changes[target.first().launchable] ?: target.first().customization.placement!!
                source.removeAt(column)
                target.add(column.coerceAtMost(target.size), app)
                changes[held] = placement.copy(row = reference.row,
                    widthDp = if (fit) reference.widthDp else placement.widthDp,
                    heightDp = if (fit) reference.heightDp else placement.heightDp,
                    beforeDp = if (fit) reference.beforeDp else placement.beforeDp,
                    afterDp = if (fit) reference.afterDp else placement.afterDp,
                    rowHeightDp = rowSettings.rowHeightDp, rowTopDp = rowSettings.rowTopDp,
                    rowBottomDp = rowSettings.rowBottomDp, rowLeftDp = rowSettings.rowLeftDp,
                    rowAppName = rowSettings.rowAppName, centerSection = rowSettings.centerSection,
                    sectionAlignment = rowSettings.sectionAlignment)
            }
            arranged = arranged.withMovedTiles(rows.flatten(), changes, styles)
        }
        moved = true
        return true
    }
}
