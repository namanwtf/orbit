package org.orbitmaps.app.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.orbitmaps.app.ui.DisplayRate.Mode

class DisplayRateTest {
    // A 120 Hz phone at two resolutions (as Samsung lists them), each at 60 and 120 Hz.
    private val fhd60 = Mode(1, 1080, 2340, 60.000004f)
    private val fhd120 = Mode(2, 1080, 2340, 120.00001f)
    private val qhd60 = Mode(3, 1440, 3120, 60.000004f)
    private val qhd120 = Mode(4, 1440, 3120, 120.00001f)
    private val samsung = listOf(fhd60, fhd120, qhd60, qhd120)

    @Test
    fun wantedWhileDrivingAndInBatterySaver() {
        assertTrue(DisplayRate.wanted(navigating = true, freeDrive = false, saver = false))
        assertTrue(DisplayRate.wanted(navigating = false, freeDrive = true, saver = false))
        assertTrue(DisplayRate.wanted(navigating = false, freeDrive = false, saver = true))
        assertFalse(DisplayRate.wanted(navigating = false, freeDrive = false, saver = false))
    }

    @Test
    fun sixtyHertzAtTheSameResolution() {
        assertEquals(fhd60.id, DisplayRate.modeId(true, samsung, fhd120))
        assertEquals(qhd60.id, DisplayRate.modeId(true, samsung, qhd120))
        // Already at 60 (the system's choice): the same mode is asked for, so it stays there while driving.
        assertEquals(fhd60.id, DisplayRate.modeId(true, samsung, fhd60))
    }

    @Test
    fun noPreferenceWhenNotWanted() {
        assertEquals(0, DisplayRate.modeId(false, samsung, fhd120))
    }

    @Test
    fun noPreferenceWhenNothingFasterToLeave() {
        // A 60 Hz phone, or one whose settings hold the screen at 60 Hz (only that mode listed).
        assertEquals(0, DisplayRate.modeId(true, listOf(Mode(1, 1080, 2400, 60f)), Mode(1, 1080, 2400, 60f)))
        assertEquals(0, DisplayRate.modeId(true, listOf(Mode(1, 1080, 2400, 59.94f), Mode(2, 1080, 2400, 60f)), Mode(2, 1080, 2400, 60f)))
        assertEquals(0, DisplayRate.modeId(true, emptyList(), null))
        assertEquals(0, DisplayRate.modeId(true, samsung, null))
    }

    @Test
    fun neverBelowSixty() {
        // LTPO-style lists with slow modes: the slowest at or above 60 Hz, never 24, 30 or 48.
        val modes = listOf(Mode(1, 1080, 2400, 24f), Mode(2, 1080, 2400, 30f), Mode(3, 1080, 2400, 48f), Mode(4, 1080, 2400, 60f), Mode(5, 1080, 2400, 120f))
        assertEquals(4, DisplayRate.modeId(true, modes, modes[4]))
        // 90 Hz phone with no 60 Hz mode at that resolution apart from 90: nothing to ask.
        val ninety = listOf(Mode(1, 1080, 2400, 90f), Mode(2, 1080, 2400, 50f))
        assertEquals(0, DisplayRate.modeId(true, ninety, ninety[0]))
        // 144 Hz phone with 60, 90, 120 and 144: 60.
        val gaming = listOf(60f, 90f, 120f, 144f).mapIndexed { i, hz -> Mode(i + 1, 1080, 2400, hz) }
        assertEquals(1, DisplayRate.modeId(true, gaming, gaming[3]))
    }

    @Test
    fun otherResolutionsAreNeverPicked() {
        // Only the QHD list has a 60 Hz mode: at FHD nothing is asked rather than a resolution switch.
        val modes = listOf(fhd120, qhd60, qhd120)
        assertEquals(0, DisplayRate.modeId(true, modes, fhd120))
    }
}
