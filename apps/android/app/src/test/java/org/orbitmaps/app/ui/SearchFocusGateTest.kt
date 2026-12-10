package org.orbitmaps.app.ui

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SearchFocusGateTest {
    private val outOfTouchMode = false
    private val inTouchMode = true
    private val PIE = 28
    private val OREO_MR1 = 27

    /** A link opened on the bare map: read, shown, then the screen reports it is no longer bare. */
    private fun linkOnScreen() = SearchFocusGate().apply {
        browsing(true)
        linkOpening()
        linkShown()
        browsing(false)
    }

    @Test
    fun withoutALinkTheSearchBoxMayTakeTheFocus() {
        val gate = SearchFocusGate()
        assertTrue(gate.open.value)
        assertTrue(gate.mayFocus(outOfTouchMode, PIE))
        assertTrue(gate.mayFocus(inTouchMode, PIE))
    }

    @Test
    fun aLinkBeingReadDoesNotLetTheSearchBoxTakeTheDefaultFocus() {
        // The window's first focus comes before the link is read: it must not land on the box.
        val gate = SearchFocusGate()
        gate.linkOpening()
        assertFalse(gate.open.value)
        assertFalse(gate.mayFocus(outOfTouchMode, PIE))
    }

    @Test
    fun aLinkOpenStateDoesNotRequestSearchFocusOutOfTouchMode() {
        val gate = linkOnScreen()
        assertFalse(gate.open.value)
        assertFalse(gate.mayFocus(outOfTouchMode, PIE))
        // Any number of focus clears and refocuses while the card is up: still not the box.
        gate.browsing(false)
        assertFalse(gate.mayFocus(outOfTouchMode, PIE))
    }

    @Test
    fun aTapStillFocusesTheBoxWhileTheLinksCardIsUp() {
        // A tap puts the screen in touch mode before it reaches the box.
        assertTrue(linkOnScreen().mayFocus(inTouchMode, PIE))
    }

    @Test
    fun beforeAndroid9TouchModeIsNoPassBecauseTheWindowStillRefocusesThere() {
        // Android 8 gives the first focus and gives a cleared focus back in touch mode too.
        val gate = linkOnScreen()
        assertFalse(gate.mayFocus(inTouchMode, OREO_MR1))
        gate.searchAsked()
        assertTrue(gate.mayFocus(inTouchMode, OREO_MR1))
    }

    @Test
    fun aPressASearchKeyOrTheShortcutOpensTheBox() {
        val gate = linkOnScreen()
        gate.searchAsked()
        assertTrue(gate.open.value)
        assertTrue(gate.mayFocus(outOfTouchMode, PIE))
        // Also while the link is still being read.
        val reading = SearchFocusGate().apply { linkOpening() }
        reading.searchAsked()
        assertTrue(reading.mayFocus(outOfTouchMode, PIE))
    }

    @Test
    fun backToTheBareMapOpensTheBoxAgain() {
        val gate = linkOnScreen()
        gate.browsing(true)
        assertTrue(gate.open.value)
    }

    @Test
    fun theBareMapBeforeTheCardShowsDoesNotOpenTheBox() {
        // The screen still reports the bare map between "shown" and the next frame.
        val gate = SearchFocusGate()
        gate.browsing(true)
        gate.linkOpening()
        gate.browsing(true)
        assertFalse(gate.open.value)
        gate.linkShown()
        gate.browsing(true)
        assertFalse(gate.open.value)
        gate.browsing(false)
        assertFalse(gate.open.value)
        gate.browsing(true)
        assertTrue(gate.open.value)
    }

    @Test
    fun aLinkOverAnOpenCardIsOnScreenAtOnce() {
        // Another card was up: the screen never goes bare in between, so closing the link's card opens the box.
        val gate = SearchFocusGate()
        gate.browsing(false)
        gate.linkOpening()
        gate.linkShown()
        assertFalse(gate.open.value)
        gate.browsing(true)
        assertTrue(gate.open.value)
    }

    @Test
    fun aLinkThatShowsNothingOpensTheBoxAtOnce() {
        val gate = SearchFocusGate()
        gate.linkOpening()
        gate.linkShowedNothing()
        assertTrue(gate.open.value)
        assertTrue(gate.mayFocus(outOfTouchMode, PIE))
    }

    @Test
    fun aSecondLinkWhileTheFirstIsShownClosesTheBoxAgain() {
        val gate = linkOnScreen()
        gate.searchAsked()
        gate.linkOpening()
        assertFalse(gate.mayFocus(outOfTouchMode, PIE))
    }
}
