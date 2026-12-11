package org.orbitmaps.app.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.orbitmaps.app.settings.OrbitSettings

class OnlineSwitchTextTest {
    @Test
    fun eachHintNamesTheHostAndWhatItGets() {
        val s = OrbitSettings()
        assertTrue(OnlineSwitchText.mapHint(s).contains("tiles.openfreemap.org"))
        assertTrue(OnlineSwitchText.searchHint(s).contains("photon.komoot.io"))
        assertTrue(OnlineSwitchText.searchHint(s).contains("what you type"))
        assertTrue(OnlineSwitchText.routingHint(s).contains("valhalla1.openstreetmap.de"))
        assertTrue(OnlineSwitchText.routingHint(s).contains("start and destination"))
        assertTrue(OnlineSwitchText.updatesHint(s).contains("github.com"))
        assertEquals("the server in Advanced (none set)", OnlineSwitchText.host(""))
    }

    @Test
    fun noCompetitorIsNamedOnScreen() {
        val all = listOf(
            OfflineFirstText.TITLE, OfflineFirstText.BODY, OfflineFirstText.KEEP, OfflineFirstText.DONE, Onboarding.OFFLINE_FIRST_LINE,
            OnlineSwitchText.MAP, OnlineSwitchText.SEARCH, OnlineSwitchText.ROUTING, OnlineSwitchText.UPDATES,
        ).joinToString(" ")
        for (name in listOf("Organic", "OsmAnd", "Google")) assertFalse(all.contains(name))
        assertEquals("Keep them on as before", OfflineFirstText.KEEP)
    }

    @Test
    fun theOnboardingLineKeepsTheWelcomeHeight() {
        // The welcome scrolls, so a longer line pushes "Skip for now" below the fold on a small
        // screen (the emulator run taps it): no longer than the switch text it replaced.
        val replaced = "Off: online map, search and directions where you have no region"
        assertTrue(Onboarding.OFFLINE_FIRST_LINE.length <= replaced.length)
        assertTrue(Onboarding.OFFLINE_FIRST_LINE.startsWith("Off: "))
    }
}
