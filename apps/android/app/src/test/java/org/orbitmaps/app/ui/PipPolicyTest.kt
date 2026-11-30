package org.orbitmaps.app.ui

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PipPolicyTest {
    @Test
    fun entersOnlyWhileGuiding() {
        // Guiding and the user leaves the app: shrink into the mini-map window.
        assertTrue(PipPolicy.enterOnLeave(navigating = true))
        // Not guiding (browsing, route preview, arrived): leaving the app never enters the window.
        assertFalse(PipPolicy.enterOnLeave(navigating = false))
    }

    @Test
    fun autoEnterTracksGuiding() {
        // Armed on Android 12+ only while guiding, so the shrink is smooth; off otherwise.
        assertTrue(PipPolicy.autoEnter(navigating = true))
        assertFalse(PipPolicy.autoEnter(navigating = false))
    }

    @Test
    fun compactOnlyInsideTheWindowWhileGuiding() {
        // Inside the window and guiding: the compact mini-map, not the full UI.
        assertTrue(PipPolicy.compact(inPip = true, navigating = true))
        // Full screen: always the full UI, whatever the trip is doing.
        assertFalse(PipPolicy.compact(inPip = false, navigating = true))
        assertFalse(PipPolicy.compact(inPip = false, navigating = false))
        // Inside the window but the trip ended/arrived: not the compact layout (the window is leaving).
        assertFalse(PipPolicy.compact(inPip = true, navigating = false))
    }

    @Test
    fun leavesTheWindowWhenTheTripEnds() {
        // The trip ended or arrived while shrunk: go back to full screen so it is never stuck tiny.
        assertTrue(PipPolicy.exitPip(inPip = true, navigating = false))
        // Still guiding in the window: stay shrunk.
        assertFalse(PipPolicy.exitPip(inPip = true, navigating = true))
        // Already full screen: nothing to leave.
        assertFalse(PipPolicy.exitPip(inPip = false, navigating = false))
        assertFalse(PipPolicy.exitPip(inPip = false, navigating = true))
    }
}
