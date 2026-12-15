package org.orbitmaps.app.location

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.orbitmaps.app.location.NetworkFix.Availability
import org.orbitmaps.app.location.NetworkFix.Outcome
import org.orbitmaps.app.location.PositionAge.Stamp

/** "Use Wi-Fi & mobile network" while the map waits for GPS: when it is offered, what the tap says, and which position wins. */
class NetworkFixTest {
    private val now = 1_700_000_000_000L
    private val hour = 60 * 60 * 1_000L

    @Test
    fun theButtonIsOfferedOnlyOnTheBrowseMapWithLocationOnAndANetworkLocation() {
        assertTrue(NetworkFix.offers(browsing = true, hasPermission = true, gpsOn = true, availability = Availability.READY))
        // Off: the tap says so (the user may turn it on); missing: a button that can never work is not offered.
        assertTrue(NetworkFix.offers(browsing = true, hasPermission = true, gpsOn = true, availability = Availability.OFF))
        assertFalse(NetworkFix.offers(browsing = true, hasPermission = true, gpsOn = true, availability = Availability.MISSING))
        // Never while navigating or in a free drive, never without location allowed or with location off.
        assertFalse(NetworkFix.offers(browsing = false, hasPermission = true, gpsOn = true, availability = Availability.READY))
        assertFalse(NetworkFix.offers(browsing = true, hasPermission = false, gpsOn = true, availability = Availability.READY))
        assertFalse(NetworkFix.offers(browsing = true, hasPermission = true, gpsOn = false, availability = Availability.READY))
    }

    @Test
    fun theOfferKeepsTheMessageAndAddsTheButtonAndTheNote() {
        val stale = LocateFeedback.stale(16 * hour, gpsOn = true)
        val note = NetworkFix.offer(stale)
        // The waiting-for-GPS text stays as it is; the button and the note come under it.
        assertEquals(stale, note.message)
        assertEquals("Use Wi-Fi & mobile network", note.action)
        assertTrue(note.note!!.contains("Orbit sends nothing"))
        assertTrue(note.note!!.contains("online"))
        // Up long enough to read and tap; a plain message keeps its 3.5 s.
        assertEquals(NetworkFix.WITH_ACTION_MS, note.holdMs)
        assertTrue(note.holdMs > NetworkFix.MESSAGE_MS)
    }

    @Test
    fun whatTheTapSaysWhenItCannotAsk() {
        assertEquals("This phone has no network location. Waiting for GPS.", NetworkFix.cannot(Availability.MISSING))
        assertEquals(
            "This phone's network location is off. Turn it on in the phone's location settings, or wait for GPS.",
            NetworkFix.cannot(Availability.OFF),
        )
        assertNull(NetworkFix.cannot(Availability.READY))
        // No button on these, and up a while.
        val off = NetworkFix.said(NetworkFix.OFF)
        assertNull(off.action)
        assertEquals(NetworkFix.RESULT_MS, off.holdMs)
    }

    @Test
    fun askingStaysUpUntilTheRequestEnds() {
        val asking = NetworkFix.said(NetworkFix.ASKING)
        assertNull(asking.action)
        assertTrue(asking.holdMs > NetworkFix.TIMEOUT_MS)
        assertEquals("The network gave no position within 15 s. Waiting for GPS.", NetworkFix.TIMED_OUT)
        assertEquals(15_000L, NetworkFix.TIMEOUT_MS)
    }

    @Test
    fun aFreshNetworkFixReplacesAnOldGpsFix() {
        // The owner's case: the GPS fix shown is 16 h old.
        val old = Stamp(now - 16 * hour, 5f, live = true)
        assertEquals(Outcome.SHOW, NetworkFix.outcome(old, Stamp(now - 500, 150f, live = false), now))
        // Just over a minute old is old too.
        val minute = Stamp(now - PositionAge.STALE_AFTER_MS - 1_000, 4f, live = true)
        assertEquals(Outcome.SHOW, NetworkFix.outcome(minute, Stamp(now, 150f, live = false), now))
        // Nothing shown yet.
        assertEquals(Outcome.SHOW, NetworkFix.outcome(null, Stamp(now, 150f, live = false), now))
    }

    @Test
    fun aGpsFixLessThanAMinuteOldStays() {
        val gps = Stamp(now - 59_000, 5f, live = true)
        assertEquals(Outcome.GPS_CURRENT, NetworkFix.outcome(gps, Stamp(now, 20f, live = false), now))
        // Whatever the candidate claims: the network's fix is never weighed as a GPS one.
        assertEquals(Outcome.GPS_CURRENT, NetworkFix.outcome(gps, Stamp(now, 1f, live = true), now))
        assertEquals("GPS has your position now.", NetworkFix.result(Outcome.GPS_CURRENT, "20 m"))
    }

    @Test
    fun aCurrentCachedPositionStaysUnlessTheNetworkIsAsCloseOrCloser() {
        val passive = Stamp(now - 20_000, 40f, live = false)
        assertEquals(Outcome.NOT_BETTER, NetworkFix.outcome(passive, Stamp(now, 150f, live = false), now))
        assertEquals(Outcome.SHOW, NetworkFix.outcome(passive, Stamp(now, 30f, live = false), now))
        // An older network fix than the one shown never replaces it, even when the shown one is old.
        val oldPassive = Stamp(now - 5 * 60_000, 40f, live = false)
        assertEquals(Outcome.NOT_BETTER, NetworkFix.outcome(oldPassive, Stamp(now - 6 * 60_000, 20f, live = false), now))
    }

    @Test
    fun theSameFixHeardPassivelyFirstCountsAsShown() {
        // The network's answer also reaches the passive listener, which may show it a moment before.
        val heard = Stamp(now - 2_000, 150f, live = false)
        // Its time is read again from the monotonic clock: a few ms later is "newer" and as accurate, so shown again.
        assertEquals(Outcome.SHOW, NetworkFix.outcome(heard, Stamp(now - 2_000 + 3, 150f, live = false), now))
        // A few ms earlier is the same fix, already on the map.
        assertEquals(Outcome.ALREADY_SHOWN, NetworkFix.outcome(heard, Stamp(now - 2_000 - 3, 150f, live = false), now))
        assertEquals(NetworkFix.result(Outcome.SHOW, "150 m"), NetworkFix.result(Outcome.ALREADY_SHOWN, "150 m"))
    }

    @Test
    fun theShownPositionSaysHowRoughItIs() {
        assertEquals("About here (±150 m) from the network. Waiting for GPS to sharpen it.", NetworkFix.result(Outcome.SHOW, "150 m"))
        assertEquals("About here (±500 ft) from the network. Waiting for GPS to sharpen it.", NetworkFix.approx("500 ft"))
        assertEquals("About here, from the network. Waiting for GPS to sharpen it.", NetworkFix.approx(null))
        assertEquals(NetworkFix.NOT_BETTER, NetworkFix.result(Outcome.NOT_BETTER, "150 m"))
    }

    @Test
    fun aShownNetworkFixTurnsOldAfterAMinuteLikeAnyFix() {
        val shownAt = now
        assertFalse(PositionAge.stale(shownAt, now + PositionAge.STALE_AFTER_MS - 1))
        assertTrue(PositionAge.stale(shownAt, now + PositionAge.STALE_AFTER_MS))
        // Then a new tap may ask again: a fresh network fix beats it.
        val shown = Stamp(shownAt, 150f, live = false)
        assertEquals(Outcome.SHOW, NetworkFix.outcome(shown, Stamp(now + 61_000, 150f, live = false), now + 61_000))
    }

    @Test
    fun aFarNetworkFixRestartsThePositioningAndANearOneIsAlsoShown() {
        // ≥ 1 km from the old position: the jump rule restarts the positioning (as for any known fix);
        // the network's fix restarts it even nearer, so the stationary deadband never holds it at the old spot.
        assertTrue(PositionAge.restartsPositioning(1_500.0))
        val positioner = org.orbitmaps.app.location.fusion.PositioningProfile.BROWSE.positioner()
        val here = org.orbitmaps.app.geo.LngLat(77.29, 28.67)
        val near = org.orbitmaps.app.geo.LngLat(77.29002, 28.67003)
        positioner.update(org.orbitmaps.app.location.fusion.Fix(here, now - 16 * hour - 1_000, 5.0, 0.0, null))
        positioner.update(org.orbitmaps.app.location.fusion.Fix(here, now - 16 * hour, 5.0, 0.0, null))
        // Without the restart the deadband would hold it at the old spot (4 m away: within its 8 m browse creep).
        val kept = org.orbitmaps.app.location.fusion.PositioningProfile.BROWSE.positioner()
        kept.update(org.orbitmaps.app.location.fusion.Fix(here, now - 16 * hour - 1_000, 5.0, 0.0, null))
        kept.update(org.orbitmaps.app.location.fusion.Fix(here, now - 16 * hour, 5.0, 0.0, null))
        assertTrue(kept.update(org.orbitmaps.app.location.fusion.Fix(near, now, 150.0, null, null)).held)
        positioner.reset()
        val p = positioner.update(org.orbitmaps.app.location.fusion.Fix(near, now, 150.0, null, null))
        assertFalse(p.held)
        assertEquals(near.lat, p.position.lat, 1e-9)
        assertEquals(near.lon, p.position.lon, 1e-9)
    }

    @Test
    fun theMapGoesToTheShownPositionWithItsCircleOnScreen() {
        assertTrue(NetworkFix.focuses(Outcome.SHOW))
        assertTrue(NetworkFix.focuses(Outcome.ALREADY_SHOWN))
        // A GPS fix or a better position stays shown, and the map stays where it is.
        assertFalse(NetworkFix.focuses(Outcome.GPS_CURRENT))
        assertFalse(NetworkFix.focuses(Outcome.NOT_BETTER))
        assertEquals(16.0, NetworkFix.zoomFor(null), 0.0)
        assertEquals(16.0, NetworkFix.zoomFor(40.0), 0.0)
        assertEquals(15.0, NetworkFix.zoomFor(150.0), 0.0)
        assertEquals(14.0, NetworkFix.zoomFor(500.0), 0.0)
        assertEquals(13.0, NetworkFix.zoomFor(2_000.0), 0.0)
        // ±150 m at zoom 15 in Delhi is about 115 dp across the radius: the whole circle fits a phone's width.
        val dpPerMetre = 1.0 / (40_075_016.686 / 512.0 * kotlin.math.cos(Math.toRadians(28.67)) / 32_768.0)
        assertTrue(150.0 * dpPerMetre < 180.0)
    }
}
