package com.luncher.domain.layout

import com.luncher.domain.appearance.HorizontalAlignment
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CustomRowLayoutTest {
    @Test fun `a long row scrolls past the viewport without wrapping or scrolling a short row`() {
        val layout = CustomRowLayout(listOf(
            CustomRow(60, List(20) { CustomRowTile(100, 60) }),
            CustomRow(60, List(2) { CustomRowTile(100, 60) }),
        ), width = 300, gap = 10)
        assertEquals(1890, layout.maxRowScroll(0, 300))
        assertEquals(0, layout.maxRowScroll(1, 300))
        assertEquals(1890, layout.reveal(19, 0, 300))
        assertEquals(0, layout.reveal(0, 1890, 300))
        assertEquals(0, layout.reveal(20, 0, 300))
        val focus = TileFocus(layout, 22)
        assertEquals(19, focus.toward(19, Direction.RIGHT))
        assertEquals(0, focus.toward(0, Direction.LEFT))
    }

    @Test fun `explicit sized rows precede unassigned apps and default grid is unchanged`() {
        val geometry = com.luncher.domain.appearance.TileGeometry(gapDp = 10)
        val tile = com.luncher.domain.apps.TilePlacement(2, 120, 60, 90)
        assertNull(customRows(listOf(null, null), geometry, 1f, 300, 0))
        val layout = customRows(listOf(tile, null, null), geometry, 1f, 300, 0)!!
        assertEquals(120, layout.width(0))
        assertEquals(60, layout.height(0))
        assertEquals(100, layout.top(1))
        assertEquals(100, layout.top(2))
    }

    @Test fun `automatic icon tiles are square without changing adjacent banner dimensions`() {
        val geometry = com.luncher.domain.appearance.TileGeometry(gapDp = 10)
        val standard = TileLayouts(geometry, 1f, 0).tileSize(800)
        val layout = customRows(listOf(null, null), geometry, 1f, 800, 0, listOf(true, false))!!
        assertEquals(standard.height, layout.width(0))
        assertEquals(standard.height, layout.height(0))
        assertEquals(standard.width, layout.width(1))
        assertEquals(standard.height, layout.height(1))
    }

    @Test fun `explicit name modes reserve space only where names can show`() {
        val geometry = com.luncher.domain.appearance.TileGeometry(gapDp = 10, appName = com.luncher.domain.appearance.AppName.OFF)
        val first = com.luncher.domain.apps.TilePlacement(1, 120, 60, rowAppName = com.luncher.domain.appearance.AppName.ALWAYS)
        val second = com.luncher.domain.apps.TilePlacement(2, 120, 60, rowAppName = com.luncher.domain.appearance.AppName.OFF)
        val third = com.luncher.domain.apps.TilePlacement(3, 120, 60)
        val layout = customRows(listOf(first, second, third), geometry, 1f, 300, 20)!!
        assertEquals(90, layout.top(1))
        assertEquals(160, layout.top(2))
        assertEquals(220, layout.contentHeight)
        val global = customRows(listOf(first, second, third), geometry.copy(appName = com.luncher.domain.appearance.AppName.WHEN_FOCUSED), 1f, 300, 20)!!
        assertEquals(240, global.contentHeight)
    }

    @Test fun `centers the marked row and every following row as a section`() {
        val layout = CustomRowLayout(listOf(
            CustomRow(192, List(6) { CustomRowTile(320, 192) }),
            CustomRow(80, listOf(CustomRowTile(120,80)), paddingTop = 144, centerSection = true),
            CustomRow(80, listOf(CustomRowTile(120,80)))
        ), 800, 10)
        assertNull(layout.sectionStart(0))
        assertEquals(1, layout.sectionStart(6))
        assertEquals(1, layout.sectionStart(7))
        // Top is 192 + 10 + 144 = 346. Section height 170, centered in 400 leaves 115 above/below.
        assertEquals(231, layout.revealSection(6, 0, 400))
        assertEquals(231, layout.revealSection(7, 231, 400))
        assertEquals(346, layout.revealSection(6, 0, 100))
        assertEquals(416, layout.revealSection(7, 346, 100))
        val threeSections = CustomRowLayout(listOf(
            CustomRow(100, listOf(CustomRowTile(120,100))),
            CustomRow(60, listOf(CustomRowTile(120,60)), centerSection = true),
            CustomRow(60, listOf(CustomRowTile(120,60))),
            CustomRow(80, listOf(CustomRowTile(120,80)), centerSection = true)
        ), 800, 10)
        assertEquals(0..0, threeSections.sectionRows(0))
        assertEquals(1..2, threeSections.sectionRows(1))
        assertEquals(1..2, threeSections.sectionRows(2))
        assertEquals(3..3, threeSections.sectionRows(3))
        // First section unmodified, second (130 high) centered; third separately.
        assertEquals(0, threeSections.revealSection(0, 0, 300))
        assertEquals(25, threeSections.revealSection(1, 0, 300))
        assertEquals(140, threeSections.revealSection(3, 25, 300))
        val aligned = CustomRowLayout(listOf(
            CustomRow(100, listOf(CustomRowTile(120,100)), centerSection = true, sectionAlignment = com.luncher.domain.appearance.VerticalAlignment.TOP),
            CustomRow(100, listOf(CustomRowTile(120,100)), centerSection = true, sectionAlignment = com.luncher.domain.appearance.VerticalAlignment.BOTTOM)
        ),800,10)
        assertEquals(0, aligned.revealSection(0,0,300))
        assertEquals(-90, aligned.revealSection(1,0,300))
    }

    @Test fun `uses row and individual tile sizes and spacing`() {
        val layout = CustomRowLayout(listOf(
            CustomRow(100, listOf(CustomRowTile(80, 80, before = 10), CustomRowTile(160, 100)), paddingTop = 5),
            CustomRow(50, listOf(CustomRowTile(50, 50)), alignment = HorizontalAlignment.RIGHT),
        ), width = 200, gap = 10)
        assertEquals(10, layout.left(0))
        assertEquals(15, layout.top(0))
        assertEquals(80, layout.width(0))
        assertEquals(160, layout.width(1))
        assertEquals(260, layout.contentWidth)
        assertEquals(150, layout.left(2))
        assertEquals(115, layout.top(2))
        assertEquals(165, layout.contentHeight)
    }

    @Test fun `row margin and individual spacing are additive and included in scroll`() {
        val layout = CustomRowLayout(listOf(
            CustomRow(60, listOf(CustomRowTile(100, 60, before = 12, after = 8), CustomRowTile(100, 60, before = 5)), paddingTop = 6, paddingBottom = 14, paddingLeft = 20),
            CustomRow(40, listOf(CustomRowTile(50, 40))),
        ), width = 200, gap = 10)
        assertEquals(32, layout.left(0))
        assertEquals(155, layout.left(1))
        assertEquals(55, layout.maxRowScroll(0, 200))
        assertEquals(6, layout.top(0))
        assertEquals(90, layout.top(2))
        assertEquals(0, layout.left(2))
    }

    @Test fun `returning to a first row restores its large top gap`() {
        val layout = CustomRowLayout(listOf(
            CustomRow(180, listOf(CustomRowTile(300, 180)), paddingTop = 144),
            CustomRow(90, listOf(CustomRowTile(100, 90))),
            CustomRow(180, listOf(CustomRowTile(200, 180))),
        ), width = 480, gap = 10)
        val bottom = layout.revealVertically(2, 0, 360)
        assertEquals(0, layout.revealVertically(0, bottom, 360))
        assertEquals(144, layout.top(0))
    }

    @Test fun `row taller than viewport can still reveal focused tile`() {
        val layout = CustomRowLayout(listOf(
            CustomRow(100, listOf(CustomRowTile(200, 100)), paddingTop = 400),
            CustomRow(100, listOf(CustomRowTile(200, 100))),
        ), width = 480, gap = 10)
        val bottom = layout.revealVertically(1, 0, 180)
        assertEquals(400, layout.revealVertically(0, bottom, 180))
    }

    @Test fun `focus follows nearest centre across rows and skips empty rows`() {
        val layout = CustomRowLayout(listOf(
            CustomRow(50, listOf(CustomRowTile(50, 50), CustomRowTile(150, 50))),
            CustomRow(20, emptyList()),
            CustomRow(50, listOf(CustomRowTile(50, 50), CustomRowTile(50, 50)), alignment = HorizontalAlignment.RIGHT),
        ), width = 200, gap = 0)
        val focus = TileFocus(layout, 4)
        assertEquals(2, focus.toward(1, Direction.DOWN))
        assertEquals(1, focus.toward(2, Direction.UP))
        assertEquals(1, focus.toward(1, Direction.RIGHT))
        assertNull(focus.toward(0, Direction.UP))
    }
}
