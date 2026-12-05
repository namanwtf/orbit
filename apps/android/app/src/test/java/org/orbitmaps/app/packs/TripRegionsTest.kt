package org.orbitmaps.app.packs

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.orbitmaps.app.geo.LngLat

class TripRegionsTest {
    private val netherlands = listOf(3.3, 50.7, 7.2, 53.6)
    private val belgium = listOf(2.5, 49.5, 6.4, 51.5)
    private val japan = listOf(129.0, 30.0, 146.0, 46.0)
    private val amsterdamToBrussels = listOf(LngLat(4.89, 52.37), LngLat(4.6, 51.9), LngLat(4.4, 51.2), LngLat(4.35, 50.85))

    @Test
    fun noTripNoBlock() {
        assertFalse(TripRegions.blocksDelete(netherlands, navigating = false, line = amsterdamToBrussels))
        assertFalse(TripRegions.blocksDelete(netherlands, navigating = false, line = emptyList()))
    }

    @Test
    fun aRegionTheRouteRunsThroughStaysUntilTheTripEnds() {
        assertTrue(TripRegions.blocksDelete(netherlands, navigating = true, line = amsterdamToBrussels))
        assertTrue(TripRegions.blocksDelete(belgium, navigating = true, line = amsterdamToBrussels))
    }

    @Test
    fun aRegionElsewhereCanGo() {
        assertFalse(TripRegions.blocksDelete(japan, navigating = true, line = amsterdamToBrussels))
    }

    @Test
    fun aTripWithoutAKnownLineHoldsEveryRegion() {
        assertTrue(TripRegions.blocksDelete(japan, navigating = true, line = emptyList()))
    }

    @Test
    fun theMessageNamesTheRegionAndWhatToDo() {
        val m = TripRegions.refusal("Netherlands")
        assertTrue(m, m.startsWith("Netherlands") && m.contains("End the trip"))
    }

    @Test
    fun theWeeklyMapUpdateCheckIsOptIn() {
        // Orbit makes no network request the user did not ask for: off until turned on in Settings.
        assertFalse(MapUpdatePrefs.DEFAULT_ENABLED)
        assertFalse(MapUpdateCheck.mayCheck(MapUpdatePrefs.DEFAULT_ENABLED, privateMode = false))
    }
}
