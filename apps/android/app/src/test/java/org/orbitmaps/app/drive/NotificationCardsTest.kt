package org.orbitmaps.app.drive

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.orbitmaps.app.format.UnitSystem
import org.orbitmaps.app.format.Units
import org.orbitmaps.app.nav.SpeedLimit
import java.time.ZoneId

class NotificationCardsTest {
    private val units = Units(UnitSystem.METRIC, "NL", use24h = true)

    // 2026-12-05 12:00 UTC.
    private val noon = 1_796_472_000_000L

    private fun turn(toNext: Double = 400.0, remaining: Double = 12_000.0, total: Double = 20_000.0, type: String = "turn", target: String = "onto Main Street") =
        NotificationCards.turn(type, "Turn right", "icon", target, toNext, remaining, noon, total, units)

    @Test
    fun theTurnCardHasDistanceVerbRoadAndTrip() {
        val c = turn()
        assertEquals("400 m · Turn right", c.title)
        assertEquals("onto Main Street", c.text)
        assertTrue(c.subText!!.startsWith("12 km · Arrive "))
        assertEquals("400 m", c.shortCritical)
        assertEquals(40, c.progress)
    }

    @Test
    fun arrivingReplacesTheTitleAndDropsTheChip() {
        val c = turn(toNext = 12.0, type = "arrive", target = "Home")
        assertEquals("Arriving", c.title)
        assertNull(c.shortCritical)
        // Far from the arrival the destination still reads as a normal card.
        assertEquals("Arrive", NotificationCards.turn("arrive", "Arrive", "i", "Home", 500.0, 500.0, noon, 0.0, units).title.substringAfter("· "))
    }

    @Test
    fun theLockScreenCardNeverNamesTheDestination() {
        // A turn names a road: a locked phone shows the turn, the distance and the trip, not the road.
        val road = turn()
        val lockedRoad = road.lockScreen()
        assertEquals("", lockedRoad.text)
        assertEquals(road.title, lockedRoad.title)
        assertEquals(road.subText, lockedRoad.subText)
        assertEquals(road.shortCritical, lockedRoad.shortCritical)
        assertEquals(road.iconKey, lockedRoad.iconKey)
        assertFalse("Main Street" in lockedRoad.display)
        // The arrival names the destination: kept off the lock screen, the turn and trip stay.
        val arrival = turn(toNext = 12.0, type = "arrive", target = "Home")
        assertEquals("Home", arrival.text)
        val locked = arrival.lockScreen()
        assertEquals("", locked.text)
        assertEquals(arrival.title, locked.title)
        assertEquals(arrival.subText, locked.subText)
        assertFalse("Home" in locked.display)
        // The first card, before the first turn is known.
        val first = NotificationCards.starting("Navigating", "  Dr. Rao's clinic ")
        assertEquals("Dr. Rao's clinic", first.text)
        assertEquals(NotificationCard("Navigating", ""), first.lockScreen())
        // Nothing to hide: the same card.
        val none = NotificationCards.starting("Navigating", null)
        assertEquals(none, none.lockScreen())
        // Free drive: the road the car is on stays off a locked screen; the limit stays.
        val free = NotificationCards.freeDrive("Ring Road", SpeedLimit(50, "km/h"))
        val lockedFree = free.lockScreen()
        assertEquals("Free drive", lockedFree.title)
        assertEquals("Limit 50 km/h", lockedFree.text)
        assertNull(lockedFree.subText)
        assertEquals("50", lockedFree.shortCritical)
        assertFalse("Ring Road" in lockedFree.display)
        assertEquals(free.iconKey, lockedFree.iconKey)
        // No road known: nothing to hide.
        val unnamed = NotificationCards.freeDrive("", null)
        assertEquals(unnamed, unnamed.lockScreen())
        // A turn with no road names nothing either.
        val bare = turn(target = "")
        assertEquals(bare, bare.lockScreen())
        // The locked card is never part of what is posted again (only what the user reads counts).
        assertEquals(free.display, free.copy(locked = null).display)
    }

    @Test
    fun noProgressWithoutALengthAndItStaysInRange() {
        assertNull(turn(total = 0.0).progress)
        assertEquals(0, turn(remaining = 25_000.0).progress)
        assertEquals(100, turn(remaining = 0.0).progress)
    }

    @Test
    fun freeDriveShowsTheRoadAndTheLimit() {
        val c = NotificationCards.freeDrive("Ring Road", SpeedLimit(50, "km/h"))
        assertEquals("Ring Road", c.title)
        assertEquals("Limit 50 km/h", c.text)
        assertEquals("50", c.shortCritical)
        assertNull(c.progress)
        assertEquals("Limit about 30 mph", NotificationCards.freeDrive("Elm St", SpeedLimit(30, "mph", inferred = true)).text)
    }

    @Test
    fun freeDriveWithoutARoadOrLimitSaysSo() {
        val c = NotificationCards.freeDrive("", null)
        assertEquals("Free drive", c.title)
        assertEquals("Driving without a destination", c.text)
        assertNull(c.shortCritical)
        assertEquals("No speed limit known", NotificationCards.freeDrive("Lane", null).text)
    }

    @Test
    fun theFirstCardAlwaysPostsAndAnUnchangedOneNever() {
        val t = NotificationThrottle()
        val c = turn()
        assertTrue(t.shouldPost(c, 1_000))
        assertFalse(t.shouldPost(c, 2_000))
        assertFalse(t.shouldPost(c.copy(), 60_000))
    }

    @Test
    fun aChangedCardWaitsForTheGapUnlessTheManeuverChanged() {
        val t = NotificationThrottle(minGapMs = 4_000)
        assertTrue(t.shouldPost(turn(toNext = 400.0), 0))
        // The distance ticks down: held back inside the gap, posted after it.
        assertFalse(t.shouldPost(turn(toNext = 350.0), 1_000))
        assertFalse(t.shouldPost(turn(toNext = 350.0), 3_999))
        assertTrue(t.shouldPost(turn(toNext = 350.0), 4_000))
        // A new maneuver (new icon, new text) posts at once.
        assertTrue(t.shouldPost(turn(toNext = 900.0).copy(iconKey = "other", title = "900 m · Turn left"), 4_500))
    }

    @Test
    fun freeDriveOnlyPostsWhenTheRoadOrLimitChanges() {
        val t = NotificationThrottle(minGapMs = 4_000)
        val a = NotificationCards.freeDrive("Ring Road", SpeedLimit(50, "km/h"))
        assertTrue(t.shouldPost(a, 0))
        repeat(30) { assertFalse(t.shouldPost(a, 1_000L + it * 1_000L)) }
        val b = NotificationCards.freeDrive("Ring Road", SpeedLimit(80, "km/h"))
        assertFalse(t.shouldPost(b, 3_000))
        assertTrue(t.shouldPost(b, 40_000))
    }

    @Test
    fun resetStartsOver() {
        val t = NotificationThrottle()
        val c = turn()
        t.shouldPost(c, 0)
        t.reset()
        assertTrue(t.shouldPost(c, 1))
    }

    @Test
    fun clockUsesTheDevicesZone() {
        // The arrival time is formatted by Units: the card does not depend on the test machine's zone.
        val u = Units(UnitSystem.METRIC, "NL", use24h = true)
        assertEquals("12:00", u.clock(noon, ZoneId.of("UTC")))
    }

    @Test
    fun whileReroutingTheCardHasNoTurnDistanceOrArrival() {
        val c = NotificationCards.rerouting("Rerouting…", " Home ")
        assertEquals("Rerouting…", c.title)
        assertEquals("Home", c.text)
        assertNull(c.subText)
        assertNull(c.shortCritical)
        assertNull(c.progress)
        // The destination is not on a locked screen.
        assertEquals("", c.lockScreen().text)
        assertEquals("Rerouting…", c.lockScreen().title)
        // Without a destination name there is nothing to hide.
        assertEquals(NotificationCards.rerouting("Rerouting…", null), NotificationCards.rerouting("Rerouting…", null).lockScreen())
    }

    @Test
    fun theTurnCardCarriesTheRawDistanceForTheThrottleCadenceButNotTheDisplay() {
        val c = turn(toNext = 120.0)
        assertEquals(120.0, c.approachM!!, 0.0)
        // The raw distance is throttle-only: two cards with it differing but the same shown text
        // read as one display (no extra post from a sub-bucket wobble).
        assertEquals(turn(toNext = 120.0).display, turn(toNext = 124.0).display)
        // Off a turn there is no approach distance: the middle cadence is used.
        assertNull(NotificationCards.freeDrive("Ring Road", SpeedLimit(50, "km/h")).approachM)
        assertNull(NotificationCards.rerouting("Rerouting…", "Home").approachM)
        assertNull(NotificationCards.starting("Navigating", "Home").approachM)
    }

    @Test
    fun theCountdownPostsQuicklyOnTheFinalApproachToATurn() {
        val t = NotificationThrottle()
        // Near the turn (<= 150 m) the gap is ~1 s, not 4 s, so the close countdown stays accurate.
        assertTrue(t.shouldPost(turn(toNext = 140.0), 0))
        assertFalse(t.shouldPost(turn(toNext = 120.0), 500))
        assertTrue(t.shouldPost(turn(toNext = 120.0), 1_000))
        assertEquals(NotificationThrottle.NEAR_GAP_MS, t.gapFor(turn(toNext = 150.0)))
    }

    @Test
    fun theCountdownPostsLazilyFarFromAnyTurn() {
        val t = NotificationThrottle()
        // Far from the next turn (>= 2 km) the gap widens to ~8 s to spare the battery.
        assertTrue(t.shouldPost(turn(toNext = 5_000.0, remaining = 20_000.0), 0))
        assertFalse(t.shouldPost(turn(toNext = 4_500.0, remaining = 19_500.0), 4_000))
        assertTrue(t.shouldPost(turn(toNext = 4_500.0, remaining = 19_500.0), 8_000))
        assertEquals(NotificationThrottle.FAR_GAP_MS, t.gapFor(turn(toNext = 2_000.0)))
    }

    @Test
    fun theMiddleCadenceHoldsBetweenTheBandsAndOffATurn() {
        val t = NotificationThrottle()
        assertEquals(NotificationThrottle.MIN_GAP_MS, t.gapFor(turn(toNext = 800.0)))
        // Just inside each edge stays in the middle band.
        assertEquals(NotificationThrottle.MIN_GAP_MS, t.gapFor(turn(toNext = 151.0)))
        assertEquals(NotificationThrottle.MIN_GAP_MS, t.gapFor(turn(toNext = 1_999.0)))
        // A card off a turn (no approach distance) uses the middle gap.
        assertEquals(NotificationThrottle.MIN_GAP_MS, t.gapFor(NotificationCards.freeDrive("Lane", null)))
    }

    @Test
    fun aNewManeuverStillPostsAtOnceEvenWithinAGap() {
        val t = NotificationThrottle()
        assertTrue(t.shouldPost(turn(toNext = 5_000.0), 0))
        // A different turn (new icon and text) posts immediately, whatever the band's gap.
        assertTrue(t.shouldPost(turn(toNext = 300.0).copy(iconKey = "other", title = "300 m · Turn left"), 100))
    }

    @Test
    fun theRerouteCardPostsAtOnceAndSoDoesTheNewRoutesFirstTurn() {
        val t = NotificationThrottle(minGapMs = 4_000)
        assertTrue(t.shouldPost(turn(), 0))
        // A second later: the old turn's countdown waits for the gap, the reroute does not.
        assertFalse(t.shouldPost(turn(toNext = 380.0), 1_000))
        assertTrue(t.shouldPost(NotificationCards.rerouting("Rerouting…", "Home"), 1_500))
        // The new route's first turn replaces it at once.
        assertTrue(t.shouldPost(turn(toNext = 900.0), 2_000))
    }
}
