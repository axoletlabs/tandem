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
        assertEquals(76.dp, TandemLayout(600.dp, 800.dp).railWidth)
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
}
