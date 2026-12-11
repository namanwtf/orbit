package org.orbitmaps.app.search.categories

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.orbitmaps.app.NavUi
import org.orbitmaps.app.nav.TravelMode

/** "Go there instead" while navigating: the same trip on to a new destination. */
class DestinationChangeTest {
    @Test
    fun tripStatsAndMuteCarryOver() {
        val before = NavUi(active = true, drivenM = 12_345.0, tripTimeS = 1_260.0, sound = org.orbitmaps.app.nav.SoundMode.ALERTS, speed = 13.0, accuracyM = 4.0, mode = TravelMode.DEFAULT)
        val fresh = NavUi(active = true, simulating = false, sound = org.orbitmaps.app.nav.SoundMode.VOICE, mode = TravelMode.DEFAULT)
        val next = DestinationChange.continueTrip(before, fresh)
        assertEquals(12_345.0, next.drivenM, 0.0)
        assertEquals(1_260.0, next.tripTimeS, 0.0)
        assertEquals(org.orbitmaps.app.nav.SoundMode.ALERTS, next.sound)
        // everything else is the new leg's: no HUD, speed or fix quality from the old route
        assertEquals(fresh.copy(drivenM = 12_345.0, tripTimeS = 1_260.0, sound = org.orbitmaps.app.nav.SoundMode.ALERTS), next)
    }

    @Test
    fun theUserIsToldTheDestinationChanged() {
        assertEquals("Destination changed: now going to Shell Amstel.", DestinationChange.changed("Shell Amstel"))
        assertEquals("New destination: Shell Amstel.", DestinationChange.spoken("Shell Amstel"))
        assertEquals(
            "No route to Shell Amstel. Destination not changed: still going to Dam.",
            DestinationChange.noRoute("Shell Amstel", "Dam"),
        )
        assertTrue(DestinationChange.noRoute("X", null).endsWith("still going to your destination."))
    }
}
