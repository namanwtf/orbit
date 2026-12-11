package org.orbitmaps.app.ui

import org.junit.Assert.assertEquals
import org.junit.Test

/** The pure helpers behind the rich satellite panel. */
class SpeedAndSatelliteTextTest {
    // ---- Satellite panel / summary text -------------------------------------

    @Test
    fun systemsLineJoinsPresentSystemsInOrder() {
        assertEquals(
            "NavIC · GPS · Galileo · BeiDou · GLONASS",
            Satellites.systemsLine(listOf("NavIC", "GPS", "Galileo", "BeiDou", "GLONASS")),
        )
        assertEquals("GPS", Satellites.systemsLine(listOf("GPS")))
        assertEquals("", Satellites.systemsLine(emptyList()))
    }

    @Test
    fun usingSummaryNamesNavicOnlyWhenItContributes() {
        // NavIC overhead and in the fix: the trust cue is appended.
        assertEquals("Using 17 of 24 satellites · 5 NavIC", Satellites.usingSummary(17, 24, 5))
        // No NavIC contributing: never implied (the honest-cue rule).
        assertEquals("Using 8 of 11 satellites", Satellites.usingSummary(8, 11, 0))
    }
}
