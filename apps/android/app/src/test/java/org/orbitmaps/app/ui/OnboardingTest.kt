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
        detectTimedOut: Boolean = false,
        failed: Boolean = false,
        resumable: Boolean = false,
    ) = Onboarding.step(hasPermission, haveFix, offer, downloading, installedHere, detectTimedOut, failed, resumable)

    @Test
    fun aFailedDownloadShowsWhyWithRetryNotStartingForever() {
        // The failed region is also half-written on disk (so it counts as stopped half-way): failed wins.
        assertEquals(Step.FAILED, step(haveFix = true, failed = true, resumable = true))
        assertEquals(Step.FAILED, step(haveFix = true, failed = true, downloading = false))
        // Retry queues it again: progress shows.
        assertEquals(Step.DOWNLOADING, step(haveFix = true, failed = false, downloading = true, resumable = true))
        // The way on from a failure is another area, from the list.
        assertTrue(Onboarding.opensRegionList(Step.FAILED))
    }

    @Test
    fun aDownloadStoppedHalfWayIsContinuedNotLost() {
        // The app was closed mid-download: no remembered target, the half-done region hides the
        // offer for the position, and no fix yet. Continue it rather than "could not tell".
        assertEquals(Step.CONTINUE, step(haveFix = true, offer = false, resumable = true))
        assertEquals(Step.CONTINUE, step(hasPermission = false, resumable = true))
        assertEquals(Step.CONTINUE, step(hasPermission = true, haveFix = false, detectTimedOut = true, resumable = true))
        // Once continued, its progress shows; once in, done.
        assertEquals(Step.DOWNLOADING, step(downloading = true, resumable = true))
        assertEquals(Step.DONE, step(installedHere = true, resumable = true))
        assertTrue(Onboarding.opensRegionList(Step.CONTINUE))
        assertFalse(Onboarding.opensRegionList(Step.OFFER))
        assertFalse(Onboarding.opensRegionList(Step.DOWNLOADING))
    }

    @Test
    fun theRegionToContinueIsTheOneStartedHereElseTheFirst() {
        assertEquals("goa", Onboarding.resumeTarget(listOf("delhi-ncr", "goa"), "goa"))
        assertEquals("delhi-ncr", Onboarding.resumeTarget(listOf("delhi-ncr", "goa"), null))
        assertEquals("delhi-ncr", Onboarding.resumeTarget(listOf("delhi-ncr"), "goa"))
        assertEquals(null, Onboarding.resumeTarget(emptyList(), "goa"))
    }

    @Test
    fun noOnlineMapTilesUntilTheOnboardingIsClosed() {
        val tiles = "https://tiles.example.org/planet"
        assertEquals(null, Onboarding.mapTiles(tiles, onboardingSeen = false))
        assertEquals(tiles, Onboarding.mapTiles(tiles, onboardingSeen = true))
        // Private mode (no tiles) stays off either way.
        assertEquals(null, Onboarding.mapTiles(null, onboardingSeen = true))
    }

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
    fun anImmediateLastKnownFixOffersStraightAwayWithoutDetecting() {
        // A cached last-known fix seeds the position the instant onboarding opens, so a covered
        // area goes straight to the one-tap offer rather than spinning on "Finding your area".
        assertEquals(Step.OFFER, step(hasPermission = true, haveFix = true, offer = true, detectTimedOut = false))
    }

    @Test
    fun detectingGivesWayToChooseAreaWhenNoFixArrivesInTime() {
        // While the detect window is open and no fix has arrived, the spinner shows.
        assertEquals(Step.DETECTING, step(hasPermission = true, haveFix = false, detectTimedOut = false))
        // Once the window closes with still no fix, the screen offers a manual pick instead of
        // hanging on "Finding your area" forever.
        assertEquals(Step.CHOOSE_AREA, step(hasPermission = true, haveFix = false, detectTimedOut = true))
    }

    @Test
    fun aFixThatArrivesAfterTheTimeoutStillWins() {
        // A late fix resolving to a region beats the timeout: the offer shows, not "pick your area".
        assertEquals(Step.OFFER, step(hasPermission = true, haveFix = true, offer = true, detectTimedOut = true))
        // A timeout without permission is still the allow step, never a dead "choose area".
        assertEquals(Step.NEED_LOCATION, step(hasPermission = false, haveFix = false, detectTimedOut = true))
    }

    @Test
    fun completionWinsOverEveryOtherState() {
        // installedHere (the download finished) is the strongest signal, downloading next, then the offer.
        assertEquals(Step.DONE, step(hasPermission = false, offer = true, downloading = true, installedHere = true))
        assertEquals(Step.DOWNLOADING, step(hasPermission = false, offer = true, downloading = true, installedHere = false))
        assertEquals(Step.OFFER, step(hasPermission = false, offer = true, downloading = false))
    }
}
