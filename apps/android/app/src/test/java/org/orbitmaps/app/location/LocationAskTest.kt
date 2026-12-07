package org.orbitmaps.app.location

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.orbitmaps.app.location.LocationAsk.Answer
import org.orbitmaps.app.location.LocationAsk.Then

class LocationAskTest {
    private val fine = "android.permission.ACCESS_FINE_LOCATION"
    private val coarse = "android.permission.ACCESS_COARSE_LOCATION"

    @Test
    fun secondAskWhileOneShowsJoinsIt() {
        // Cold start from the "Drive" shortcut: the first start's own question is on screen.
        val (startup, showFirst) = LocationAsk().ask(byUser = false)
        assertTrue(showFirst)
        assertTrue(startup.pending)
        assertFalse(startup.byUser)
        // Then free drive asks: no second question (Android would cancel it), but it is now the user's.
        val (joined, showSecond) = startup.copy(freeDriveAfter = true).ask(byUser = true)
        assertFalse(showSecond)
        assertTrue(joined.pending)
        assertTrue(joined.byUser)
        assertTrue(joined.freeDriveAfter)
        // The real answer: Allow starts the drive.
        val d = joined.decide(Answer.GRANTED, rationale = false, grantedNow = true)
        assertTrue(d.granted)
        assertFalse(d.blocked)
        assertEquals(Then.START_FREE_DRIVE, d.then)
    }

    @Test
    fun byUserIsKeptWhenTheStartupQuestionJoinsLater() {
        val (a, _) = LocationAsk().ask(byUser = true)
        val (b, show) = a.ask(byUser = false)
        assertFalse(show)
        assertTrue(b.byUser)
    }

    @Test
    fun emptyAnswerIsNoAnswerNotARefusal() {
        assertEquals(Answer.NO_ANSWER, LocationAsk.answer(emptyMap(), fine))
        assertEquals(Answer.GRANTED, LocationAsk.answer(mapOf(fine to true, coarse to true), fine))
        assertEquals(Answer.REFUSED, LocationAsk.answer(mapOf(fine to false, coarse to true), fine))
        assertEquals(Answer.REFUSED, LocationAsk.answer(mapOf(fine to false, coarse to false), fine))

        val waiting = LocationAsk(pending = true, byUser = true, navigationAfter = false)
        val d = waiting.decide(Answer.NO_ANSWER, rationale = false, grantedNow = false)
        // No "Location is off for Orbit" and no "Allow location to navigate.": the question was cancelled.
        assertFalse(d.blocked)
        assertFalse(d.granted)
        assertEquals(Then.NOTHING, d.then)
    }

    @Test
    fun cancelledButAllowedMeanwhileGoesOn() {
        val d = LocationAsk(pending = true, byUser = true, navigationAfter = true).decide(Answer.NO_ANSWER, rationale = false, grantedNow = true)
        assertTrue(d.granted)
        assertEquals(Then.START_NAVIGATION, d.then)
        assertTrue(d.simulate)
    }

    @Test
    fun refusedSaysWhyUnlessBlocked() {
        val drive = LocationAsk(pending = true, byUser = true, freeDriveAfter = true)
        // Refused, the system will ask again: free drive says "Allow location to drive."
        assertEquals(Then.FREE_DRIVE_REFUSED, drive.decide(Answer.REFUSED, rationale = true, grantedNow = false).then)
        // Refused for good: only where to turn it on.
        val blocked = drive.decide(Answer.REFUSED, rationale = false, grantedNow = false)
        assertTrue(blocked.blocked)
        assertEquals(Then.NOTHING, blocked.then)

        val nav = LocationAsk(pending = true, byUser = true, navigationAfter = false)
        val n = nav.decide(Answer.REFUSED, rationale = true, grantedNow = false)
        assertEquals(Then.NAVIGATION_REFUSED, n.then)
        assertFalse(n.simulate)
    }

    @Test
    fun startupQuestionRefusedIsQuiet() {
        val d = LocationAsk(pending = true).decide(Answer.REFUSED, rationale = false, grantedNow = false)
        assertFalse(d.blocked)
        assertEquals(Then.NOTHING, d.then)
    }

    @Test
    fun tapAnsweredWithApproximateExplains() {
        val d = LocationAsk(pending = true, byUser = true).decide(Answer.REFUSED, rationale = true, grantedNow = false)
        assertEquals(Then.ANSWERED, d.then)
    }

    @Test
    fun savedStateRoundTrip() {
        val states = listOf(
            LocationAsk(),
            LocationAsk(pending = true, byUser = true, freeDriveAfter = true),
            LocationAsk(pending = true, navigationAfter = true),
            LocationAsk(pending = true, byUser = true, navigationAfter = false),
        )
        for (s in states) assertEquals(s, LocationAsk.decode(s.encode()))
        assertEquals(LocationAsk(), LocationAsk.decode(null))
        assertEquals(LocationAsk(), LocationAsk.decode("garbage"))
    }
}
