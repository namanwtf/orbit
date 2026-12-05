package org.orbitmaps.app.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test

class SheetLiveContentTest {
    private data class Shown(val key: String, val state: String)

    @Test
    fun theSameKeyDrawsTheLiveContentNotTheOneTheSwapStartedFrom() {
        val finding = Shown("route", "finding routes")
        val found = Shown("route", "3 routes")
        assertSame(found, BottomSlots.live(finding, found) { it.key })
    }

    @Test
    fun contentOnItsWayOutKeepsWhatItShowed() {
        val card = Shown("card-7", "Rijksmuseum")
        val route = Shown("route", "finding routes")
        assertSame(card, BottomSlots.live(card, route) { it.key })
        assertSame(card, BottomSlots.live(card, null) { it.key })
    }

    @Test
    fun startAndSimulateShowAsSoonAsThereAreRoutes() {
        assertEquals(RouteFooter.START, RouteFooter.of(hasRoutes = true, loading = false))
        assertEquals(RouteFooter.START, RouteFooter.of(hasRoutes = true, loading = true))
        assertEquals(RouteFooter.LOADING, RouteFooter.of(hasRoutes = false, loading = true))
        assertEquals(RouteFooter.DIRECTIONS, RouteFooter.of(hasRoutes = false, loading = false))
    }
}
