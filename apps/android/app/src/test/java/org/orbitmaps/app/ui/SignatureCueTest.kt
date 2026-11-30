package org.orbitmaps.app.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.orbitmaps.app.ui.theme.OrbitMotion
import org.orbitmaps.app.ui.theme.ReduceMotion

/**
 * The signature arrival/reroute cues and the one shared motion token: both
 * fire once on an edge and settle, so their timing is checked here apart from
 * Compose. (The battery stance — no per-frame loop — rests on each cue being a
 * single tween; see NavigationOverlay and ArrivalSheet.)
 */
class SignatureCueTest {
    // ---- Arrival chime ------------------------------------------------------

    @Test
    fun arrivalChimesOnceWhenArrivedAndNotMuted() {
        // The one case it sounds: arrived, not yet handled, voice on.
        assertTrue(SignatureCue.arrivalChimes(arrived = true, alreadyHandled = false, muted = false))
    }

    @Test
    fun arrivalDoesNotChimeWhenMutedOrAlreadyHandledOrNotArrived() {
        assertFalse("muted", SignatureCue.arrivalChimes(arrived = true, alreadyHandled = false, muted = true))
        assertFalse("already handled", SignatureCue.arrivalChimes(arrived = true, alreadyHandled = true, muted = false))
        assertFalse("not arrived", SignatureCue.arrivalChimes(arrived = false, alreadyHandled = false, muted = false))
        // Belt and braces: handled + muted together.
        assertFalse(SignatureCue.arrivalChimes(arrived = true, alreadyHandled = true, muted = true))
    }

    // ---- Reroute cue --------------------------------------------------------

    @Test
    fun newRouteShowsOnlyWhenARerouteSettles() {
        // Rerouting just finished (was true, now false), still driving: show it.
        assertTrue(SignatureCue.showsNewRoute(wasRerouting = true, isRerouting = false, arrived = false))
    }

    @Test
    fun newRouteHiddenWhileReroutingStartingOrArrived() {
        assertFalse("still rerouting", SignatureCue.showsNewRoute(wasRerouting = true, isRerouting = true, arrived = false))
        assertFalse("reroute just starting", SignatureCue.showsNewRoute(wasRerouting = false, isRerouting = true, arrived = false))
        assertFalse("steady, no reroute", SignatureCue.showsNewRoute(wasRerouting = false, isRerouting = false, arrived = false))
        assertFalse("settled but arrived", SignatureCue.showsNewRoute(wasRerouting = true, isRerouting = false, arrived = true))
    }

    // ---- Shared motion token ------------------------------------------------

    @Test
    fun oneSharedDurationThatCollapsesWithReducedMotion() {
        assertTrue(OrbitMotion.DURATION_MS > 0)
        // The token runs for its full duration normally and instantly (a static state) when
        // the system removes animations — the same rule every other Orbit tween follows.
        assertEquals(OrbitMotion.DURATION_MS, ReduceMotion.tweenMs(OrbitMotion.DURATION_MS, reduced = false))
        assertEquals(0, ReduceMotion.tweenMs(OrbitMotion.DURATION_MS, reduced = true))
    }

    @Test
    fun oneSharedEasingThatIsARealDecelerateCurve() {
        // Pinned endpoints, and a genuine ease (a decelerate is ahead of linear at the midpoint),
        // so arrival and reroute share one curve rather than each inventing its own.
        assertEquals(0f, OrbitMotion.Easing.transform(0f), 1e-4f)
        assertEquals(1f, OrbitMotion.Easing.transform(1f), 1e-4f)
        assertTrue("decelerate is past the midpoint at t=0.5", OrbitMotion.Easing.transform(0.5f) > 0.5f)
    }

    @Test
    fun specCarriesTheSharedCurveAndDuration() {
        val full = OrbitMotion.spec<Float>(reduced = false)
        assertEquals(OrbitMotion.DURATION_MS, full.durationMillis)
        assertSame(OrbitMotion.Easing, full.easing)
        assertEquals(0, OrbitMotion.spec<Float>(reduced = true).durationMillis)
    }
}
