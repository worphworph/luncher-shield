package com.luncher.domain.arrange

import com.luncher.domain.apps.AppArrangement
import com.luncher.domain.apps.AppCustomization
import com.luncher.domain.apps.FakeInstalledApps.Companion.app
import com.luncher.domain.apps.TilePlacement
import com.luncher.domain.apps.homeApps
import com.luncher.domain.layout.Direction
import java.util.Locale
import org.junit.Assert.*
import org.junit.Test

class RowMoveSessionTest {
    private val a = app("a")
    private val b = app("b")
    private val c = app("c")
    private val d = app("d")
    private val small = TilePlacement(1, 160, 96, rowHeightDp = 112, beforeDp = 8, afterDp = 12, rowTopDp = 24, rowBottomDp = 32, rowLeftDp = 16, rowAppName = com.luncher.domain.appearance.AppName.OFF)
    private val large = TilePlacement(2, 320, 192, rowTopDp = 144)
    private fun session(fit: Boolean, withD: Boolean = false, held: String = "c"): RowMoveSession {
        val apps = if (withD) listOf(a,b,c,d) else listOf(a,b,c)
        val positions = apps.associate { it.launchable to AppCustomization(name = it.label, placement = when (it) {
            a,b -> small
            c -> large.copy(centerSection = withD)
            else -> large.copy(row = 3)
        }) }
        val start = homeApps(apps, "com.luncher.launcher", AppArrangement(order=apps.map { it.launchable }, hidden=emptyList()), positions, Locale.ENGLISH)
        return RowMoveSession(start, app(held).launchable, fit)
    }
    @Test fun `up inserts and removes empty row with fit`() {
        val move = session(true)
        assertTrue(move.move(Direction.UP))
        val positions = move.arranged.shown.map { it.customization.placement!! }
        assertEquals(listOf(1,1,1), positions.map { it.row })
        assertEquals(small, positions[move.heldIndex])
        assertEquals("c", move.arranged.shown[move.heldIndex].name.lowercase())
    }
    @Test fun `keep preserves independent dimensions but inherits row geometry`() {
        val move = session(false)
        assertTrue(move.move(Direction.UP))
        val position = move.arranged.shown[move.heldIndex].customization.placement!!
        assertEquals(320, position.widthDp)
        assertEquals(192, position.heightDp)
        assertEquals(small.rowTopDp, position.rowTopDp)
        assertEquals(small.rowHeightDp, position.rowHeightDp)
    }
    @Test fun `matching row copies icon style but retains moved tile artwork and identity`() {
        val reference = com.luncher.domain.apps.TileImage(null, useAppIcon = true, iconPackage = "ref", iconDrawable = "ref_icon",
            iconCorner = 20, iconBackgroundColor = 0x66334455, iconScale = 160, iconBackgroundCorner = 8, bareIconScale = 145)
        val heldImage = com.luncher.domain.apps.TileImage(null, useAppIcon = true, iconPackage = "held", iconDrawable = "held_icon")
        val positions = mapOf(a.launchable to AppCustomization(image = reference, placement = small),
            b.launchable to AppCustomization(image = reference, placement = small),
            c.launchable to AppCustomization(image = heldImage, placement = large))
        val apps = listOf(a,b,c)
        val start = homeApps(apps, "com.luncher.launcher", AppArrangement(order=apps.map { it.launchable }, hidden=emptyList()), positions, Locale.ENGLISH)
        val matched = RowMoveSession(start, c.launchable, true)
        assertTrue(matched.move(Direction.UP))
        val got = matched.arranged.shown[matched.heldIndex].customization
        assertEquals(reference.copy(iconPackage = heldImage.iconPackage, iconDrawable = heldImage.iconDrawable), got.image)
        assertEquals(small, got.placement)
        val kept = RowMoveSession(start, c.launchable, false)
        assertTrue(kept.move(Direction.UP))
        assertEquals(heldImage, kept.arranged.shown[kept.heldIndex].customization.image)
        assertEquals(large.heightDp, kept.arranged.shown[kept.heldIndex].customization.placement!!.heightDp)
    }

    @Test fun `down creates row only when it splits an existing row`() {
        val move = session(true)
        assertFalse(move.move(Direction.DOWN))
        assertTrue(move.move(Direction.UP))
        assertTrue(move.move(Direction.DOWN))
        assertEquals(2, move.arranged.shown.map { it.customization.placement!!.row }.distinct().size)
        val newPlacement = move.arranged.shown[move.heldIndex].customization.placement!!
        assertEquals(small.copy(row = newPlacement.row, centerSection = false), newPlacement)
        assertFalse(move.move(Direction.DOWN))
    }
    @Test fun `row section boundary stays with next remaining row`() {
        val move = session(true, withD = true)
        assertTrue(move.move(Direction.UP))
        assertTrue(move.arranged.shown.first { it.launchable == d.launchable }.customization.placement!!.centerSection)
        assertFalse(move.arranged.shown[move.heldIndex].customization.placement!!.centerSection)
    }
}
