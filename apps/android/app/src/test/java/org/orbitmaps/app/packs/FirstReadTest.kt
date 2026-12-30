package org.orbitmaps.app.packs

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.orbitmaps.app.geo.LngLat

class FirstReadTest {
    private val amsterdam = LngLat(4.89, 52.37)
    private val noida = LngLat(77.39, 28.54)

    @Test
    fun aSharedPlaceBeforeTheRegionsAreReadIsUsedOnceTheyAre() {
        val first = FirstRead()
        assertFalse(first.ask(noida))
        assertEquals(noida, first.done())
    }

    @Test
    fun theNewestPositionWins() {
        val first = FirstRead()
        first.ask(amsterdam)
        first.ask(noida)
        assertEquals(noida, first.done())
    }

    @Test
    fun nothingAskedNothingKept() {
        assertNull(FirstRead().done())
    }

    @Test
    fun afterTheFirstReadPositionsAreUsedAtOnceAndNotKept() {
        val first = FirstRead()
        first.ask(amsterdam)
        first.done()
        assertTrue(first.ask(noida))
        assertNull(first.done())
    }
}
