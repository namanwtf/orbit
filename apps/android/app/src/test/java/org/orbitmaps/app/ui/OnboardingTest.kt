package org.orbitmaps.app.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.orbitmaps.app.ui.Onboarding.Step

class OnboardingTest {
    @Test
    fun theFirstRunGateShowsOnceThenNeverAgain() {
        // A fresh install has not seen it; once finished or skipped it never returns.
        assertTrue(Onboarding.shouldShow(seen = false))
        assertFalse(Onboarding.shouldShow(seen = true))
    }

    private fun step(
        hasPermission: Boolean = true,
        haveFix: Boolean = false,
        offer: Boolean = false,
        downloading: Boolean = false,
        installedHere: Boolean = false,
    ) = Onboarding.step(hasPermission, haveFix, offer, downloading, installedHere)

    @Test
    fun locationAllowedButNoFixYetIsDetecting() {
        assertEquals(Step.DETECTING, step(hasPermission = true, haveFix = false))
    }

    @Test
    fun aDetectedRegionIsOffered() {
        // A fix arrived and resolved to a downloadable region: the one-tap offer.
        assertEquals(Step.OFFER, step(haveFix = true, offer = true))
    }

    @Test
    fun withoutPermissionItOffersToAllowOrChooseByHand() {
        // No permission, so no fix can arrive: the allow/choose step, not a stuck "detecting".
        assertEquals(Step.NEED_LOCATION, step(hasPermission = false, haveFix = false))
        assertEquals(Step.NEED_LOCATION, step(hasPermission = false, haveFix = false, offer = false))
    }

    @Test
    fun aFixOverNoRegionFallsBackToChooseAnArea() {
        // Open sea or an uncovered spot: there is a fix but no region, so pick one by hand.
        assertEquals(Step.CHOOSE_AREA, step(hasPermission = true, haveFix = true, offer = false))
    }

    @Test
    fun theSkipPathNeedsNoRegionAndNoFix() {
        // Skip is available from every step (the screen never traps the user); the state it is
        // shown from is one of these, never a crash for missing inputs.
        assertEquals(Step.NEED_LOCATION, step(hasPermission = false))
        assertEquals(Step.DETECTING, step(hasPermission = true, haveFix = false))
    }

    @Test
    fun tappingDownloadMovesToProgressThenDone() {
        // Once the chosen region is downloading, its progress wins over a lingering offer.
        assertEquals(Step.DOWNLOADING, step(haveFix = true, offer = true, downloading = true))
        assertEquals(Step.DOWNLOADING, step(haveFix = true, offer = false, downloading = true))
        // When it has landed on the phone the onboarding is done (the caller then dismisses into the map).
        assertEquals(Step.DONE, step(haveFix = true, installedHere = true))
    }

    @Test
    fun completionWinsOverEveryOtherState() {
        // installedHere (the download finished) is the strongest signal, downloading next, then the offer.
        assertEquals(Step.DONE, step(hasPermission = false, offer = true, downloading = true, installedHere = true))
        assertEquals(Step.DOWNLOADING, step(hasPermission = false, offer = true, downloading = true, installedHere = false))
        assertEquals(Step.OFFER, step(hasPermission = false, offer = true, downloading = false))
    }
}
