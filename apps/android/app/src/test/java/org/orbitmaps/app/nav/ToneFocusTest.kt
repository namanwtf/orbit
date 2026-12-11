package org.orbitmaps.app.nav

import android.media.AudioManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Audio focus around a tone (nav/ToneFocus): asked only while it plays, never kept between alerts. */
class ToneFocusTest {
    private val events = ArrayList<String>()
    private var grant = true
    private var mode = AudioManager.MODE_NORMAL
    private val pending = ArrayList<Pair<Long, () -> Unit>>()
    private var held = 0

    private val focus = ToneFocus(
        request = {
            events += "request"
            if (grant) held++
            grant
        },
        abandon = {
            events += "abandon"
            held--
        },
        audioMode = { mode },
        later = { ms, run -> pending += ms to run },
    )

    private fun runLater() {
        val due = pending.toList()
        pending.clear()
        due.forEach { it.second() }
    }

    @Test
    fun focusIsAskedForTheToneAndGivenBackRightAfter() {
        assertTrue(focus.play(160) { events += "tone"; true })
        assertEquals(listOf("request", "tone"), events)
        assertEquals(1, held)
        assertEquals(160 + ToneFocus.RELEASE_MARGIN_MS, pending.single().first)
        runLater()
        assertEquals(listOf("request", "tone", "abandon"), events)
        assertEquals(0, held)
    }

    @Test
    fun noFocusIsHeldBetweenTones() {
        repeat(3) {
            focus.play(160) { true }
            runLater()
            assertEquals(0, held)
        }
        assertEquals(3, events.count { it == "request" })
        assertEquals(3, events.count { it == "abandon" })
    }

    @Test
    fun aToneThatDidNotStartGivesFocusBackAtOnce() {
        assertFalse(focus.play(160) { false })
        assertEquals(listOf("request", "abandon"), events)
        assertTrue(pending.isEmpty())
    }

    @Test
    fun noToneIntoACall() {
        grant = false
        mode = AudioManager.MODE_IN_CALL
        var played = false
        assertFalse(focus.play(160) { played = true; true })
        assertFalse(played)
        assertEquals(listOf("request"), events)
    }

    @Test
    fun refusedOutsideACallTheTonePlaysMixedIn() {
        grant = false
        var played = false
        assertTrue(focus.play(160) { played = true; true })
        assertTrue(played)
        // Nothing was granted, so nothing is given back.
        assertEquals(listOf("request"), events)
        assertTrue(pending.isEmpty())
    }
}
