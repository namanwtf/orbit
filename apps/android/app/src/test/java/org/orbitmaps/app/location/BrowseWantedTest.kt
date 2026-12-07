package org.orbitmaps.app.location

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The gate the browse location job (and so the first-run region fix) runs on.
 * Pure logic; no device needed.
 */
class BrowseWantedTest {
    private fun wanted(foreground: Boolean, navigating: Boolean, hasPermission: Boolean) =
        GpsLocationProvider.browseWanted(foreground, navigating, hasPermission)

    @Test
    fun permissionGrantedWhileVisibleStartsAFix() {
        // The onboarding overlay is up (foreground), not navigating, and the user just allowed
        // location: the browse job — the only thing that produces the fix — must start.
        assertTrue(wanted(foreground = true, navigating = false, hasPermission = true))
    }

    @Test
    fun noFixWithoutPermissionOrForegroundOrWhileNavigating() {
        // Permission not yet granted: no fix can be collected.
        assertFalse(wanted(foreground = true, navigating = false, hasPermission = false))
        // App not visible: browsing location is off (navigation has its own stream).
        assertFalse(wanted(foreground = false, navigating = false, hasPermission = true))
        // Navigating: the 1 s navigation stream owns the GPS instead.
        assertFalse(wanted(foreground = true, navigating = true, hasPermission = true))
    }

    private fun offMap(recording: Boolean, hasPosition: Boolean) =
        GpsLocationProvider.browseWanted(
            foreground = true, navigating = false, hasPermission = true,
            onMap = false, recording = recording, hasPosition = hasPosition,
        )

    @Test
    fun onTheMapTheStreamRunsWhateverElseHolds() {
        for (recording in listOf(false, true)) for (hasPosition in listOf(false, true)) {
            assertTrue(
                GpsLocationProvider.browseWanted(true, false, true, onMap = true, recording = recording, hasPosition = hasPosition),
            )
        }
    }

    @Test
    fun offTheMapTheStreamStopsOnceThereIsAPosition() {
        // Settings or Offline regions with a position known: nothing on screen follows it, so no GPS.
        assertFalse(offMap(recording = false, hasPosition = true))
        // No position yet: Offline regions orders "Near you" by it, so look for one first.
        assertTrue(offMap(recording = false, hasPosition = false))
        // A track is recording: it needs every fix, whatever the screen.
        assertTrue(offMap(recording = true, hasPosition = true))
    }

    @Test
    fun offTheMapNeverWithoutPermissionOrForegroundOrWhileNavigating() {
        assertFalse(GpsLocationProvider.browseWanted(false, false, true, onMap = false, recording = true, hasPosition = false))
        assertFalse(GpsLocationProvider.browseWanted(true, true, true, onMap = false, recording = true, hasPosition = false))
        assertFalse(GpsLocationProvider.browseWanted(true, false, false, onMap = false, recording = true, hasPosition = false))
    }
}
