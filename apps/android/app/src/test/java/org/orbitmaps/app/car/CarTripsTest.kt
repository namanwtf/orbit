package org.orbitmaps.app.car

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.orbitmaps.app.nav.TravelMode

class CarTripsTest {
    @After
    fun reset() {
        CarTrips.end()
        CarTrips.endFreeDrive()
    }

    @Test
    fun disconnectingEndsOnlyWhatTheCarStarted() {
        // Nothing from the car: a phone trip goes on.
        assertEquals(CarTrips.Leftovers(trip = false, freeDrive = false), CarTrips.onDisconnect())
        // A trip started from the car ends with the car.
        CarTrips.begin(TravelMode.DRIVE)
        assertEquals(CarTrips.Leftovers(trip = true, freeDrive = false), CarTrips.onDisconnect())
        CarTrips.end()
        // So does a free drive started from the car.
        CarTrips.beginFreeDrive()
        assertEquals(CarTrips.Leftovers(trip = false, freeDrive = true), CarTrips.onDisconnect())
        // Unless the phone took free drive over.
        CarTrips.endFreeDrive()
        assertEquals(CarTrips.Leftovers(trip = false, freeDrive = false), CarTrips.onDisconnect())
    }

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
