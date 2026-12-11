package org.orbitmaps.app.nav

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.orbitmaps.app.nav.VoiceLifecycle.AfterAlert
import org.orbitmaps.app.nav.VoiceLifecycle.Change

/** When the speech engine is bound in each sound mode (nav/VoiceLifecycle): Alerts only keeps none while idle. */
class VoiceLifecycleTest {
    @Test
    fun onlyVoiceBindsAheadOfATrip() {
        assertTrue(VoiceLifecycle.bindAhead(SoundMode.VOICE))
        assertFalse(VoiceLifecycle.bindAhead(SoundMode.ALERTS))
        assertFalse(VoiceLifecycle.bindAhead(SoundMode.MUTE))
    }

    @Test
    fun leavingVoiceFreesTheEngineTheTripBound() {
        assertEquals(Change.FREE, VoiceLifecycle.onModeChange(SoundMode.VOICE, SoundMode.ALERTS, routeActive = true, bound = true))
        assertEquals(Change.FREE, VoiceLifecycle.onModeChange(SoundMode.VOICE, SoundMode.MUTE, routeActive = true, bound = true))
        // An engine an alert bound goes too when the alerts are muted.
        assertEquals(Change.FREE, VoiceLifecycle.onModeChange(SoundMode.ALERTS, SoundMode.MUTE, routeActive = true, bound = true))
        // Nothing bound: nothing to free.
        assertEquals(Change.NONE, VoiceLifecycle.onModeChange(SoundMode.VOICE, SoundMode.ALERTS, routeActive = true, bound = false))
    }

    @Test
    fun backToVoiceMidTripBindsForTheNextTurn() {
        assertEquals(Change.BIND, VoiceLifecycle.onModeChange(SoundMode.MUTE, SoundMode.VOICE, routeActive = true, bound = false))
        assertEquals(Change.BIND, VoiceLifecycle.onModeChange(SoundMode.ALERTS, SoundMode.VOICE, routeActive = true, bound = false))
        // Already bound (an alert was being said): kept.
        assertEquals(Change.NONE, VoiceLifecycle.onModeChange(SoundMode.ALERTS, SoundMode.VOICE, routeActive = true, bound = true))
        // No route: no turn to say, so nothing is bound (the next trip binds ahead of its start).
        assertEquals(Change.NONE, VoiceLifecycle.onModeChange(SoundMode.MUTE, SoundMode.VOICE, routeActive = false, bound = false))
        // The same mode: nothing.
        for (m in SoundMode.entries) assertEquals(Change.NONE, VoiceLifecycle.onModeChange(m, m, routeActive = true, bound = true))
    }

    @Test
    fun anEngineBoundForAnAlertIsFreedOnceIdle() {
        assertEquals(AfterAlert.FREE, VoiceLifecycle.afterAlert(SoundMode.ALERTS, routeActive = true, speaking = false))
        assertEquals(AfterAlert.FREE, VoiceLifecycle.afterAlert(SoundMode.MUTE, routeActive = false, speaking = false))
        // Still saying something: another linger.
        assertEquals(AfterAlert.WAIT, VoiceLifecycle.afterAlert(SoundMode.ALERTS, routeActive = true, speaking = true))
        // Voice with no route (a free drive's camera, the car's arrival): freed too.
        assertEquals(AfterAlert.FREE, VoiceLifecycle.afterAlert(SoundMode.VOICE, routeActive = false, speaking = false))
        // Voice while a route is guided: the trip keeps it for its turns.
        assertEquals(AfterAlert.KEEP, VoiceLifecycle.afterAlert(SoundMode.VOICE, routeActive = true, speaking = false))
        assertEquals(AfterAlert.KEEP, VoiceLifecycle.afterAlert(SoundMode.VOICE, routeActive = true, speaking = true))
        assertTrue(VoiceLifecycle.ALERT_LINGER_MS in 5_000L..60_000L)
    }
}
