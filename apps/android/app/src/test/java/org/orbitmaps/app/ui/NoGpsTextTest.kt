package org.orbitmaps.app.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.orbitmaps.app.location.NetworkFix
import org.orbitmaps.app.location.NoGpsBar

/** The words of the "No GPS yet" bar and its setting: short, and nothing of the old message lost. */
class NoGpsTextTest {
    private val min = 60_000L

    @Test
    fun theAgeOfTheShownPosition() {
        assertNull(NoGpsText.age(59_000))
        assertEquals("1 min old", NoGpsText.age(min))
        assertEquals("59 min old", NoGpsText.age(59 * min + 59_000))
        assertEquals("2 h old", NoGpsText.age(125 * min))
        assertEquals("1 day old", NoGpsText.age(30 * 60 * min))
        assertEquals("3 days old", NoGpsText.age(3 * 24 * 60 * min))
    }

    @Test
    fun theAgeIsReadAgainAtTheNextWholeMinute() {
        assertEquals(60_000L, NoGpsText.msUntilNextMinute(0))
        assertEquals(1_000L, NoGpsText.msUntilNextMinute(119_000))
        assertEquals(60_000L, NoGpsText.msUntilNextMinute(120_000))
    }

    @Test
    fun theLineUnderTheTitle() {
        assertEquals("5 min old", NoGpsText.subline(NoGpsBar.Offer(0L), 5 * min))
        assertNull(NoGpsText.subline(NoGpsBar.Offer(null), null))
        assertEquals("Asking the network…", NoGpsText.subline(NoGpsBar.Asking(0L), 5 * min))
        assertEquals("5 min old · network on", NoGpsText.subline(NoGpsBar.Auto(0L), 5 * min))
        assertEquals("network on", NoGpsText.subline(NoGpsBar.Auto(null), null))
        assertNull(NoGpsText.subline(NoGpsBar.Rough(150f), null))
    }

    @Test
    fun theRoughPositionLabel() {
        assertEquals("Rough position ±150 m · network", NoGpsText.rough("150 m"))
        assertEquals("Rough position ±500 ft · network", NoGpsText.rough("500 ft"))
        assertEquals("Rough position · network", NoGpsText.rough(null))
        assertEquals("GPS still searching", NoGpsText.ROUGH_SUB)
    }

    @Test
    fun theNoteKeepsTheOldMessageAndSaysWhoGoesOnline() {
        // The waiting-for-GPS advice and the old note under the button are both behind the (i).
        assertTrue(NoGpsText.NOTE.contains("near a window or outside it is quicker"))
        assertTrue(NoGpsText.NOTE.contains(NetworkFix.NOTE))
        assertTrue(NoGpsText.NOTE.contains("Orbit sends nothing"))
        assertTrue(NoGpsText.NOTE.contains("at most once a minute"))
    }

    @Test
    fun theSetting() {
        assertEquals("Use Wi-Fi & mobile network when there is no GPS", NoGpsText.SETTING)
        assertTrue(NoGpsText.SETTING_MORE.contains("Orbit sends nothing itself"))
        assertTrue(NoGpsText.SETTING_MORE.contains("Wi-Fi and cell towers online"))
        assertTrue(NoGpsText.SETTING_MORE.contains("GPS has no fix"))
        assertEquals("Off in Private mode.", NoGpsText.SETTING_PRIVATE)
        // A short line under the switch (about 60 characters at most, ui/SettingsScreen.Hint).
        assertTrue(NoGpsText.SETTING_HINT.length <= 64)
    }

    @Test
    fun noNamesOfOtherAppsOnScreen() {
        val all = listOf(NoGpsText.NOTE, NoGpsText.SETTING_MORE, NoGpsText.SETTING, NoGpsText.TITLE, NoGpsText.ROUGH_SUB)
        for (t in all) for (name in listOf("Google", "Organic", "OsmAnd")) assertTrue(!t.contains(name))
    }
}
