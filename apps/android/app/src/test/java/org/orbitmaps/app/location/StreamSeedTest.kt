package org.orbitmaps.app.location

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The cached fix that opens a live GPS stream must be recent. */
class StreamSeedTest {
    private val s = 1_000_000_000L
    private val now = 10_000 * s

    @Test
    fun aRecentFixOpensTheStream() {
        assertTrue(GpsLocationProvider.seedIsFresh(now, now))
        assertTrue(GpsLocationProvider.seedIsFresh(now - 5 * s, now))
        assertTrue(GpsLocationProvider.seedIsFresh(now - GpsLocationProvider.STREAM_SEED_MAX_AGE_MS * 1_000_000L, now))
    }

    @Test
    fun anOldFixDoesNot() {
        // Hours old: the trip would start from where the phone was then.
        assertFalse(GpsLocationProvider.seedIsFresh(now - 31 * s, now))
        assertFalse(GpsLocationProvider.seedIsFresh(now - 3 * 3600 * s, now))
    }

    @Test
    fun anUnknownOrFutureStampDoesNot() {
        assertFalse(GpsLocationProvider.seedIsFresh(0L, now))
        assertFalse(GpsLocationProvider.seedIsFresh(-1L, now))
        // From before a reboot (the elapsed clock restarted): newer than now.
        assertFalse(GpsLocationProvider.seedIsFresh(now + 5 * s, now))
    }

    @Test
    fun thePassiveListenerPassesOnOtherAppsFixesNotTheGpsOwn() {
        // The GPS stream already delivers the GPS's fixes; the passive listener adds what others obtained.
        assertFalse(GpsLocationProvider.passiveWanted("gps"))
        assertTrue(GpsLocationProvider.passiveWanted("fused"))
        assertTrue(GpsLocationProvider.passiveWanted("network"))
        assertTrue(GpsLocationProvider.passiveWanted(null))
    }
}
