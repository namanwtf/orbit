package org.orbitmaps.app.places

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.orbitmaps.app.geo.LngLat
import org.orbitmaps.app.guidance.CountryLocator
import java.time.ZoneId
import java.time.ZonedDateTime

/**
 * "Open now" is shown only for a place in the phone's time zone (report: a place
 * abroad was read in the phone's zone), and is read again at the next opening
 * or closing time while the card stays open (report: it never changed).
 */
class OpenNowTrustTest {
    @Test
    fun nearTheUserTheStatusIsShown() {
        assertTrue(OpenNowTrust.useDeviceZone(1_200.0, null, null))
        assertTrue(OpenNowTrust.useDeviceZone(OpenNowTrust.NEAR_M, "US", "IN"))
        assertFalse(OpenNowTrust.useDeviceZone(OpenNowTrust.NEAR_M + 1, null, null))
        assertFalse(OpenNowTrust.useDeviceZone(Double.NaN, null, null))
    }

    @Test
    fun farAwayOnlyInTheZonesOwnSingleZoneCountry() {
        // Position unknown or far, the place in the zone's country: shown.
        assertTrue(OpenNowTrust.useDeviceZone(null, "IN", "IN"))
        assertTrue(OpenNowTrust.useDeviceZone(900_000.0, "DE", "de"))
        // Abroad, or the country unknown: the hours as written, no status.
        assertFalse(OpenNowTrust.useDeviceZone(null, "JP", "IN"))
        assertFalse(OpenNowTrust.useDeviceZone(null, null, "IN"))
        assertFalse(OpenNowTrust.useDeviceZone(null, "IN", null))
        // A country with several zones says nothing about the place's.
        assertFalse(OpenNowTrust.useDeviceZone(3_900_000.0, "US", "US"))
        assertFalse(OpenNowTrust.useDeviceZone(null, "RU", "RU"))
    }

    @Test
    fun withTheCountryTable() {
        val delhi = CountryLocator.locate(LngLat(77.2090, 28.6139))
        val tokyo = CountryLocator.locate(LngLat(139.6917, 35.6895))
        assertTrue(OpenNowTrust.useDeviceZone(null, delhi, "IN"))
        assertFalse(OpenNowTrust.useDeviceZone(null, tokyo, "IN"))
    }

    @Test
    fun theCardWakesAtTheNextChangeAtMostHourly() {
        val zone = ZoneId.of("Asia/Kolkata")
        val now = ZonedDateTime.of(2024, 1, 3, 16, 40, 0, 0, zone).toInstant().toEpochMilli()
        val next = OpeningHours.nextChange("Mo-Fr 09:00-17:00", now, zone)!!.toInstant().toEpochMilli()
        // 20 minutes to closing: one wake-up just after it.
        assertEquals(20 * 60_000L + OpenNowTrust.SLACK_MS, OpenNowTrust.refreshDelayMs(next, now))
        // The next change is days away, or unknown: an hour.
        assertEquals(OpenNowTrust.MAX_WAIT_MS, OpenNowTrust.refreshDelayMs(now + 3 * 86_400_000L, now))
        assertEquals(OpenNowTrust.MAX_WAIT_MS, OpenNowTrust.refreshDelayMs(null, now))
        // A boundary already passed never makes it spin.
        assertEquals(OpenNowTrust.MIN_WAIT_MS, OpenNowTrust.refreshDelayMs(now - 60_000L, now))
    }
}
