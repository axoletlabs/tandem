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
        assertEquals(132.dp, TandemLayout(600.dp, 800.dp).railWidth)
    }

    @Test
    fun landscapePhoneKeepsCatalogCardsSmallerThanTabletCards() {
        val phone = TandemLayout(940.dp, 424.dp)
        val tablet = TandemLayout(940.dp, 620.dp)

        assertTrue(phone.wide)
        assertTrue(phone.short)
        assertFalse(phone.expanded)
        assertTrue(tablet.expanded)
        assertTrue(phone.catalogPosterWidth < tablet.catalogPosterWidth)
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
