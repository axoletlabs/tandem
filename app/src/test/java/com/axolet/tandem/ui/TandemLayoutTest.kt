package com.axolet.tandem.ui

import android.content.res.Configuration
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.axolet.tandem.isTvDevice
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
        val shelves = discoverShelves(288.dp, 770.dp, layout)

        assertTrue(layout.wide)
        assertFalse(layout.supportsTwoPanes)
        assertEquals(72.dp, layout.railWidth)
        assertEquals(SheetPlacement.Bottom, layout.sheetPlacement(modal = true))
        assertTrue(shelves.posterWidth * 2 + shelves.posterGap + shelves.gutter * 2 < 288.dp)
    }

    @Test
    fun missingOrUnknownLayoutPreferenceIsAutomatic() {
        assertEquals(LayoutMode.AUTO, LayoutMode.fromStoredValue(null))
        assertEquals(LayoutMode.AUTO, LayoutMode.fromStoredValue("unknown"))
        assertEquals(LayoutMode.PHONE, LayoutMode.fromStoredValue("PHONE"))
        assertEquals(LayoutMode.TABLET, LayoutMode.fromStoredValue("TABLET"))
        assertEquals(LayoutMode.TV, LayoutMode.fromStoredValue("TV"))
    }

    @Test
    fun tvDeviceAutomaticallyOpensInTvModeWithTenFootTokens() {
        val layout = TandemLayout(960.dp, 540.dp, LayoutMode.AUTO, isTvDevice = true)

        assertTrue(layout.tv)
        assertTrue(layout.wide)
        assertTrue(layout.expanded)
        assertTrue(layout.supportsTwoPanes)
        assertFalse(layout.short)
        assertEquals(168.dp, layout.railWidth)
        assertEquals(48.dp, layout.screenGutter)
        assertEquals(27.dp, layout.overscanVertical)
        assertEquals(68.dp, layout.minRowHeight)
        assertEquals(SheetPlacement.Center, layout.sheetPlacement(modal = true))
        assertEquals(SheetPlacement.Center, layout.sheetPlacement(modal = false))
    }

    @Test
    fun forcedTvLayoutEnablesTvModeOnNonTvHardware() {
        val layout = TandemLayout(960.dp, 540.dp, LayoutMode.TV, isTvDevice = false)

        assertTrue(layout.tv)
        assertTrue(layout.wide)
        assertEquals(168.dp, layout.railWidth)
        assertEquals(SheetPlacement.Center, layout.sheetPlacement(modal = true))
    }

    @Test
    fun tvDetectionChecksLeanbackFeatureAndTelevisionUiMode() {
        assertTrue(isTvDevice(hasLeanback = true, uiMode = Configuration.UI_MODE_TYPE_NORMAL))
        assertTrue(isTvDevice(hasLeanback = false, uiMode = Configuration.UI_MODE_TYPE_TELEVISION))
        assertFalse(isTvDevice(hasLeanback = false, uiMode = Configuration.UI_MODE_TYPE_NORMAL))
    }

    @Test
    fun tvTypographyEnforcesSixteenSpFloor() {
        assertTrue(tvTextStyle(WpType.Caption).fontSize >= 16.sp)
        assertTrue(tvTextStyle(WpType.Micro).fontSize >= 16.sp)
        assertEquals(18.sp, tvTextStyle(WpType.Sub).fontSize)
        assertEquals(20.sp, tvTextStyle(WpType.Body).fontSize)
        assertEquals(26.sp, tvTextStyle(WpType.RailTitle).fontSize)
        assertEquals(38.sp, tvTextStyle(WpType.LargeTitle).fontSize)
    }

    @Test
    fun tvDiscoverShelvesRenderLargePostersWithPeekAt1080pAnd720dp() {
        val tv1080 = TandemLayout(960.dp, 540.dp, LayoutMode.TV)
        val content1080 = tv1080.width - tv1080.railWidth
        val shelves1080 = discoverShelves(content1080, tv1080.height, tv1080)
        assertTrue(shelves1080.posterWidth >= 128.dp)
        assertTrue(shelves1080.posterWidth <= 164.dp)
        assertFalse(shelves1080.short)
        val usedFive = shelves1080.gutter + shelves1080.posterWidth * 5 + shelves1080.posterGap * 4
        assertTrue(usedFive + shelves1080.posterGap < content1080)
        assertTrue(usedFive + shelves1080.posterGap + shelves1080.posterWidth > content1080)

        val tvWide = TandemLayout(1280.dp, 720.dp, LayoutMode.TV)
        val shelvesWide = discoverShelves(tvWide.width - tvWide.railWidth, tvWide.height, tvWide)
        assertTrue(shelvesWide.posterWidth >= 140.dp)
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
