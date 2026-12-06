package com.axolet.tandem.ui

import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TandemLayoutTest {
    @Test
    fun navigationMovesAtTheMediumWidthBoundary() {
        assertEquals(0.dp, TandemLayout(599.dp, 800.dp).railWidth)
        assertEquals(84.dp, TandemLayout(600.dp, 800.dp).railWidth)
    }

    @Test
    fun landscapePhoneKeepsCatalogCardsSmallerThanTabletCards() {
        val phone = TandemLayout(940.dp, 424.dp)
        val tablet = TandemLayout(940.dp, 620.dp)

        assertTrue(phone.wide)
        assertTrue(phone.short)
        assertFalse(phone.expanded)
        assertTrue(tablet.expanded)
        val phoneShelf = discoverShelves(800.dp, 260.dp, phone)
        val tabletShelf = discoverShelves(800.dp, 590.dp, tablet)
        assertTrue(phoneShelf.posterWidth < tabletShelf.posterWidth)
    }

    @Test
    fun wideShelfLeavesRoomForSixPostersAndTheNextEdge() {
        val width = 820.dp
        val shelves = discoverShelves(width, 382.dp, TandemLayout(940.dp, 424.dp))
        val usedBySix = shelves.gutter + shelves.posterWidth * 6 + shelves.posterGap * 5
        val fullSeventh = usedBySix + shelves.posterGap + shelves.posterWidth

        assertTrue(usedBySix + shelves.posterGap < width)
        assertTrue(fullSeventh > width)
    }

    @Test
    fun narrowDiscoverKeepsTheOriginalPosterWidth() {
        val layout = TandemLayout(380.dp, 830.dp)
        assertEquals(116.dp, discoverShelves(380.dp, 760.dp, layout).posterWidth)
    }

    @Test
    fun forcedPhoneUsesSingleColumnChromeAtTabletSize() {
        val layout = TandemLayout(1280.dp, 800.dp, LayoutMode.PHONE)

        assertFalse(layout.wide)
        assertFalse(layout.expanded)
        assertFalse(layout.supportsTwoPanes)
        assertEquals(0.dp, layout.railWidth)
        assertEquals(540.dp, layout.phoneContentLimit)
        assertEquals(SheetPlacement.Bottom, layout.sheetPlacement(modal = true))
    }

    @Test
    fun forcedTabletUsesCompactRailAndStacksPanelsOnNarrowWindows() {
        val layout = TandemLayout(360.dp, 800.dp, LayoutMode.TABLET)
        val shelves = discoverShelves(296.dp, 770.dp, layout)

        assertTrue(layout.wide)
        assertFalse(layout.supportsTwoPanes)
        assertEquals(64.dp, layout.railWidth)
        assertEquals(SheetPlacement.Bottom, layout.sheetPlacement(modal = true))
        assertTrue(shelves.posterWidth * 2 + shelves.posterGap + shelves.gutter * 2 < 296.dp)
    }

    @Test
    fun missingOrUnknownLayoutPreferenceIsAutomatic() {
        assertEquals(LayoutMode.AUTO, LayoutMode.fromStoredValue(null))
        assertEquals(LayoutMode.AUTO, LayoutMode.fromStoredValue("unknown"))
        assertEquals(LayoutMode.PHONE, LayoutMode.fromStoredValue("PHONE"))
        assertEquals(LayoutMode.TABLET, LayoutMode.fromStoredValue("TABLET"))
    }

    @Test
    fun landscapeWithPhoneProportionsUsesCompactHeightAtTheBoundary() {
        assertTrue(TandemLayout(1066.dp, 480.dp).short)
        assertFalse(TandemLayout(900.dp, 540.dp).short)
    }

    @Test
    fun sheetsFollowWindowShapeAndPlaybackKeepsPortraitSheetsAtTheBottom() {
        val phone = TandemLayout(390.dp, 840.dp)
        val tablet = TandemLayout(800.dp, 1280.dp)
        val landscape = TandemLayout(940.dp, 424.dp)

        assertEquals(SheetPlacement.Bottom, phone.sheetPlacement(modal = true))
        assertEquals(SheetPlacement.Center, tablet.sheetPlacement(modal = true))
        assertEquals(SheetPlacement.Bottom, tablet.sheetPlacement(modal = false))
        assertEquals(SheetPlacement.Trailing, landscape.sheetPlacement(modal = true))
        assertEquals(SheetPlacement.Trailing, landscape.sheetPlacement(modal = false))
    }
}
