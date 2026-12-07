package org.orbitmaps.app.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TripsDiaryHintTest {
    @Test
    fun offShowsAboveAListToo() {
        // After an upgrade the diary may be off while old trips are still listed.
        val withTrips = tripsDiaryHint(enabled = false, empty = false)
        val noTrips = tripsDiaryHint(enabled = false, empty = true)
        assertTrue(withTrips!!.startsWith("The trip diary is off, so new trips are not kept."))
        assertEquals(withTrips, noTrips)
        assertTrue(withTrips.contains("Settings › Vehicle and trips"))
    }

    @Test
    fun onWithTripsNeedsNoLine() {
        assertNull(tripsDiaryHint(enabled = true, empty = false))
    }

    @Test
    fun onAndEmptyExplainsWhatAppears() {
        assertTrue(tripsDiaryHint(enabled = true, empty = true)!!.startsWith("Trips you drive"))
    }
}
