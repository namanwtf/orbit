package org.orbitmaps.app.trip

import org.junit.Assert.assertEquals
import org.junit.Test

/** "Go" on the emergency card, whatever is on screen: mid-trip it replaces the destination, never nothing. */
class EmergencyGoTest {
    @Test
    fun midTripTheHelpBecomesTheDestination() {
        assertEquals(EmergencyGo.Way.NEW_DESTINATION, EmergencyGo.way(navigating = true, arrived = false, freeDrive = false))
    }

    @Test
    fun afterTheArrivalTheTripClosesFirst() {
        assertEquals(EmergencyGo.Way.FINISH_ARRIVAL, EmergencyGo.way(navigating = true, arrived = true, freeDrive = false))
    }

    @Test
    fun aFreeDriveEndsAndTheRouteIsShown() {
        assertEquals(EmergencyGo.Way.END_FREE_DRIVE, EmergencyGo.way(navigating = false, arrived = false, freeDrive = true))
    }

    @Test
    fun fromTheMapItIsTheRoutePreviewAsBefore() {
        assertEquals(EmergencyGo.Way.PREVIEW, EmergencyGo.way(navigating = false, arrived = false, freeDrive = false))
    }
}
