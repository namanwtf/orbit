package org.orbitmaps.app.car

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.orbitmaps.app.nav.TravelMode

class CarTripsTest {
    @After
    fun reset() = CarTrips.end()

    @Test
    fun noCarTripMeansNoArrivalAndTheEngineMayShutDown() {
        CarTrips.end()
        assertFalse(CarTrips.arrived(0.0))
        assertFalse(CarTrips.keepsEngine())
    }

    @Test
    fun aCarTripArrivesWithinTheModesRadiusAndKeepsTheEngine() {
        CarTrips.begin(TravelMode.DRIVE)
        assertTrue(CarTrips.keepsEngine())
        assertFalse(CarTrips.arrived(500.0))
        assertTrue(CarTrips.arrived(TravelMode.DRIVE.arrivalRadiusM))
        assertTrue(CarTrips.arrived(0.0))
        CarTrips.end()
        assertFalse(CarTrips.keepsEngine())
    }

    @Test
    fun promptFocusIsHeldLongerForLongerTextUpToALimit() {
        val short = CarAudio.holdMs("Turn left")
        val long = CarAudio.holdMs("In four hundred metres, keep right, then take the exit towards the airport and follow the signs")
        assertTrue(short < long)
        assertTrue(short > 1_500)
        assertEquals(15_000L, CarAudio.holdMs("x".repeat(5_000)))
    }
}
