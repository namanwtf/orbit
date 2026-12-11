package org.orbitmaps.app.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** While rerouting the turn card shows the reroute alone, never the old route's maneuver. */
class TurnCardModeTest {
    @Test
    fun guidingShowsTheManeuver() {
        val m = TurnCardMode.of(hasHud = true, arrived = false, rerouting = false, rerouteFailed = false)
        assertEquals(TurnCardMode.GUIDING, m)
        assertFalse(m.rerouting)
    }

    @Test
    fun reroutingReplacesTheManeuver() {
        val m = TurnCardMode.of(hasHud = true, arrived = false, rerouting = true, rerouteFailed = false)
        assertEquals(TurnCardMode.REROUTING, m)
        assertTrue("no stale arrow, distance or instruction", m.rerouting)
        assertEquals("Rerouting…", RerouteCardText.line(m))
    }

    @Test
    fun aFailedRerouteSaysSoInsteadOfAnEndlessRerouting() {
        val m = TurnCardMode.of(hasHud = true, arrived = false, rerouting = true, rerouteFailed = true)
        assertEquals(TurnCardMode.REROUTE_FAILED, m)
        assertTrue(m.rerouting)
        assertEquals("Can't find a new route here", RerouteCardText.line(m))
    }

    @Test
    fun aFailureLeftOverFromEarlierIsNotShownOnceGuidingAgain() {
        // The failure flag only counts while rerouting: back on a route the card is the turn card at once.
        assertEquals(TurnCardMode.GUIDING, TurnCardMode.of(hasHud = true, arrived = false, rerouting = false, rerouteFailed = true))
    }

    @Test
    fun theNewRouteBringsTheTurnCardBackOnItsFirstFix() {
        val during = TurnCardMode.of(hasHud = true, arrived = false, rerouting = true, rerouteFailed = false)
        val after = TurnCardMode.of(hasHud = true, arrived = false, rerouting = false, rerouteFailed = false)
        assertTrue(during.rerouting)
        assertEquals(TurnCardMode.GUIDING, after)
    }

    @Test
    fun arrivalAndStartingComeFirst() {
        assertEquals(TurnCardMode.ARRIVED, TurnCardMode.of(hasHud = true, arrived = true, rerouting = true, rerouteFailed = false))
        assertEquals(TurnCardMode.STARTING, TurnCardMode.of(hasHud = false, arrived = false, rerouting = true, rerouteFailed = false))
        assertFalse(TurnCardMode.ARRIVED.rerouting)
        assertFalse(TurnCardMode.STARTING.rerouting)
    }

    @Test
    fun theQuietLineNamesWhereTheNewRouteGoes() {
        assertEquals("To Connaught Place", RerouteCardText.sub("  Connaught Place "))
        assertNull(RerouteCardText.sub(null))
        assertNull(RerouteCardText.sub("  "))
    }

    @Test
    fun talkBackReadsTheLineWithoutTheEllipsis() {
        assertEquals("Rerouting. To Home", RerouteCardText.description(TurnCardMode.REROUTING, "Home"))
        assertEquals("Rerouting", RerouteCardText.description(TurnCardMode.REROUTING, null))
        assertEquals("Can't find a new route here. To Home", RerouteCardText.description(TurnCardMode.REROUTE_FAILED, "Home"))
    }
}
