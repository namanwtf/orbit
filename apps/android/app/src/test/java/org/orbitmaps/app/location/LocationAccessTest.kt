package org.orbitmaps.app.location

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class LocationAccessTest {
    private fun source(path: String): String =
        listOf(File("src/main/java/org/orbitmaps/app/$path"), File("app/src/main/java/org/orbitmaps/app/$path")).first { it.isFile }.readText()

    @Test
    fun accessFromTheTwoPermissions() {
        assertEquals(LocationAccess.PRECISE, LocationAccess.of(fine = true, coarse = true))
        assertEquals(LocationAccess.APPROXIMATE, LocationAccess.of(fine = false, coarse = true))
        assertEquals(LocationAccess.NONE, LocationAccess.of(fine = false, coarse = false))
    }

    @Test
    fun approximateOnlyIsSaidInPlainWords() {
        // Before: only the approximate location read as "not allowed" ("Allow location to navigate.",
        // "Location is off for Orbit"), though the user had allowed it.
        assertEquals("Precise location is off. Turn it on for turn-by-turn navigation.", LocationAccessText.navigate(LocationAccess.APPROXIMATE))
        assertEquals(LocationAccessText.ALLOW_TO_NAVIGATE, LocationAccessText.navigate(LocationAccess.NONE))
        assertNull(LocationAccessText.navigate(LocationAccess.PRECISE))
        assertEquals(LocationAccessText.PRECISE_OFF_DRIVE, LocationAccessText.drive(LocationAccess.APPROXIMATE))
        assertEquals(LocationAccessText.ALLOW_TO_DRIVE, LocationAccessText.drive(LocationAccess.NONE))
        assertNull(LocationAccessText.drive(LocationAccess.PRECISE))
        assertEquals(LocationAccessText.PRECISE_OFF_BLOCKED, LocationAccessText.blocked(LocationAccess.APPROXIMATE))
        assertEquals(LocateFeedback.BLOCKED, LocationAccessText.blocked(LocationAccess.NONE))
        assertEquals(LocationAccessText.PRECISE_OFF, LocationAccessText.answered(LocationAccess.APPROXIMATE))
        assertNull(LocationAccessText.answered(LocationAccess.NONE))
        assertNull(LocationAccessText.answered(LocationAccess.PRECISE))
        assertEquals(LocationAccessText.PRECISE_OFF, LocationAccessText.panel(LocationAccess.APPROXIMATE))
        assertTrue(LocationAccessText.panel(LocationAccess.NONE).startsWith("Allow location"))
    }

    @Test
    fun aRealTripOrDriveWithoutPreciseLocationAsksFirst() {
        assertTrue(LocationAccessText.askFirst(simulate = false, access = LocationAccess.NONE))
        assertTrue(LocationAccessText.askFirst(simulate = false, access = LocationAccess.APPROXIMATE))
        assertFalse(LocationAccessText.askFirst(simulate = false, access = LocationAccess.PRECISE))
        // The simulator needs no position.
        assertFalse(LocationAccessText.askFirst(simulate = true, access = LocationAccess.NONE))
    }

    @Test
    fun startWithoutLocationAsksForLocationFirstAndStartsOnceAllowed() {
        // Before: "Start" on a route without location went straight to the view model's refusal.
        val activity = source("MainActivity.kt")
        val start = activity.indexOf("private fun startNavigation(")
        assertTrue(start > 0)
        val body = activity.substring(start, activity.indexOf("\n    }", start))
        val ask = body.indexOf("askLocation(byUser = true)")
        assertTrue(ask > 0)
        assertTrue("location before the notification question", ask < body.indexOf("POST_NOTIFICATIONS"))
        assertTrue(body.contains("LocationAccessText.askFirst(simulate || vm.settings.value.simulate, access)"))
        // Allowed: guidance starts; refused: the view model says why (unless the system said where to turn it on).
        assertTrue(activity.contains("LocationAsk.Then.START_NAVIGATION -> startNavigation(d.simulate)"))
        assertTrue(activity.contains("LocationAsk.Then.NAVIGATION_REFUSED -> vm.startNavigation(d.simulate)"))
        assertTrue(body.contains("locationAsk = locationAsk.copy(navigationAfter = simulate)"))
    }

    @Test
    fun theViewModelRefusesWithTheAccessItHas() {
        val vm = source("AppViewModel.kt")
        assertTrue(vm.contains("!sim -> org.orbitmaps.app.location.LocationAccessText.navigate(gps.access())"))
        assertTrue(vm.contains("org.orbitmaps.app.location.LocationAccessText.drive(gps.access())"))
        assertTrue(vm.contains("org.orbitmaps.app.location.LocationAccessText.blocked(gps.access())"))
    }
}
