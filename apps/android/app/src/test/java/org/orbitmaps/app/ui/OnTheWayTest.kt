package org.orbitmaps.app.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.orbitmaps.app.features.HighwayAhead
import org.orbitmaps.app.features.HighwayStop
import org.orbitmaps.app.features.RoadFeature
import org.orbitmaps.app.features.RoadStretch
import org.orbitmaps.app.features.ServiceInfo
import org.orbitmaps.app.format.UnitSystem
import org.orbitmaps.app.format.Units
import org.orbitmaps.app.geo.LngLat
import org.orbitmaps.app.geo.cumulative

/** The suggestions on the way as one system: the one ranking for the callout slot, car parks as suggestions, their words, where the open list goes. */
class OnTheWayTest {
    private val metric = Units(UnitSystem.METRIC, "NL")

    private fun stop(kind: String, at: Double, label: String = "x", extra: String = "") =
        HighwayStop(RoadFeature(kind, LngLat(0.0, 0.0), label, extra), at, ServiceInfo.UNKNOWN)

    private fun park(label: String, extra: String, toDestination: Double, at: Double = 9_000.0) =
        HighwayStop(RoadFeature("parking", LngLat(4.88, 52.36), label, extra), at, ServiceInfo.UNKNOWN, toDestinationM = toDestination)

    private fun highway(vararg stops: HighwayStop) = HighwayAhead(RoadStretch(0.0, 100_000.0), stops.toList())

    // ---- The one ranking ----

    @Test
    fun onTheHighwayTheOrderIsAsBeforeAndTheRestIsBehindPlusN() {
        val service = stop("services", 5_000.0)
        val fuel = stop("fuel", 3_000.0)
        val toll = stop("toll", 8_000.0)
        val later = stop("services", 20_000.0)
        val c = OnTheWay.rank(highway(fuel, service, toll, later), 1_000.0, emptyList(), hasNote = false)!!
        // The next service area over the next toll gate; the petrol station and the later area in the list.
        assertEquals(listOf(service, toll), c.shown)
        assertEquals(listOf(fuel, later), c.more)
        assertFalse(c.noteShown)
        assertFalse(c.parkingFirst)
    }

    @Test
    fun withNoServiceAreaANearStationTakesItsPlace() {
        val fuel = stop("fuel", 3_000.0)
        assertEquals(listOf(fuel), OnTheWay.rank(highway(fuel), 1_000.0, emptyList(), hasNote = false)!!.shown)
        // Too far for the card: no card, as before.
        assertNull(OnTheWay.rank(highway(stop("fuel", 1_000.0 + HighwayAhead.CARD_PETROL_M + 1)), 1_000.0, emptyList(), hasNote = false))
        // Passed places are gone.
        assertNull(OnTheWay.rank(highway(stop("services", 500.0)), 1_000.0, emptyList(), hasNote = false))
        assertNull(OnTheWay.rank(null, 1_000.0, emptyList(), hasNote = false))
    }

    @Test
    fun theChargerNoteIsACardOnItsOwnOnAHighway() {
        val c = OnTheWay.rank(highway(), 0.0, emptyList(), hasNote = true)!!
        assertTrue(c.shown.isEmpty())
        assertTrue(c.noteShown)
        // Off a highway there was no card for it, and there is none now.
        assertNull(OnTheWay.rank(null, 0.0, emptyList(), hasNote = true))
    }

    @Test
    fun carParksRankFirstAndEverythingElseStaysReachable() {
        val service = stop("services", 5_000.0)
        val toll = stop("toll", 8_000.0)
        val p1 = park("Q-Park", "fee", 300.0)
        val p2 = park("", "", 450.0)
        val c = OnTheWay.rank(highway(service, toll), 1_000.0, listOf(p1, p2), hasNote = true)!!
        assertEquals(listOf(p1), c.shown)
        // The other car park, then what the card showed before, all behind "+N".
        assertEquals(listOf(p2, service, toll), c.more)
        assertTrue(c.parkingFirst)
        // The charger note moves to the list.
        assertFalse(c.noteShown)
        assertEquals(OnTheWay.PARKING_HEADING, OnTheWay.heading(c))
        assertEquals(listOf(p1, p2, service, toll), c.all)
    }

    @Test
    fun carParksAreSuggestedOnlyOnTheFinalApproach() {
        val options = listOf(RoadFeature("parking", LngLat(0.0, 0.0), "", "") to 200.0)
        val line = listOf(LngLat(0.0, 0.0), LngLat(0.01, 0.0))
        val cum = cumulative(line)
        val fuel = stop("fuel", 300.0)
        for ((remaining, parkingWins) in listOf(RoadAhead.PARKING_APPROACH_M + 1 to false, RoadAhead.PARKING_APPROACH_M - 1 to true)) {
            val parked = OnTheWay.parkingStops(RoadAhead.parking(options, remaining, arrived = false), line, cum, 0.0)
            val c = OnTheWay.rank(highway(fuel), 0.0, parked, hasNote = false)!!
            assertEquals(parkingWins, c.parkingFirst)
            // The station is on the card or behind "+N", never gone.
            assertTrue(fuel in c.all)
        }
    }

    // ---- Car parks as suggestions ----

    @Test
    fun aCarParkIsASuggestionWithItsDistanceToTheDestination() {
        val line = listOf(LngLat(4.880, 52.362), LngLat(4.890, 52.362))
        val cum = cumulative(line)
        val a = Ahead(RoadFeature("parking", LngLat(4.885, 52.3621), "Garage", "fee,underground"), 250.0)
        val s = OnTheWay.parkingStops(listOf(a), line, cum, 0.0).single()
        assertTrue(s.isParking)
        assertTrue(HighwayText.canStop(s))
        assertEquals("Garage", HighwayText.placeName(s))
        assertEquals(250.0, s.toDestinationM!!, 0.0)
        assertTrue(s.offset < 20.0)
        // What it shows is the distance to the destination, not along the route.
        assertEquals(250.0, OnTheWay.distanceM(s, 100.0), 0.0)
        assertEquals(400.0, OnTheWay.distanceM(stop("fuel", 500.0), 100.0), 0.0)
    }

    @Test
    fun aCarParkIsPlacedAlongTheRestOfTheRouteOnly() {
        // East along one street, then back west a block south: the car park is next to the first street.
        val line = listOf(LngLat(4.880, 52.362), LngLat(4.890, 52.362), LngLat(4.890, 52.361), LngLat(4.880, 52.361))
        val cum = cumulative(line)
        val p = LngLat(4.885, 52.3619)
        val (offEarly, atEarly) = OnTheWay.along(line, cum, p, 0.0)
        assertTrue(atEarly < cum[1])
        assertTrue(offEarly < 20.0)
        // Once the car has left that street, never behind the car.
        val (offLate, atLate) = OnTheWay.along(line, cum, p, cum[1] + 10)
        assertTrue(atLate > cum[2])
        assertTrue(offLate > 50.0)
        assertEquals(0.0 to 0.0, OnTheWay.along(listOf(LngLat(0.0, 0.0)), doubleArrayOf(0.0), p, 0.0))
    }

    // ---- Words ----

    @Test
    fun eachSuggestionReadsAsOneTalkBackItemByKind() {
        assertEquals("Q-Park, 300 metres from the destination, Paid · Underground", OnTheWay.said(park("Q-Park", "fee,underground", 300.0), 0.0, metric))
        assertEquals("Car park, 500 metres from the destination", OnTheWay.said(park("", "surface,capacity=40", 500.0), 0.0, metric))
        assertEquals(HighwayText.stationCard(stop("fuel", 5_000.0, "Shell"), 4_000.0, metric), OnTheWay.said(stop("fuel", 5_000.0, "Shell"), 1_000.0, metric))
        assertEquals(HighwayText.tollCard(stop("toll", 5_000.0), 4_000.0, metric), OnTheWay.said(stop("toll", 5_000.0), 1_000.0, metric))
    }

    @Test
    fun theCardReadsAsBeforeOnTheHighwayAndLeadsWithParkingNearTheDestination() {
        val service = stop("services", 11_500.0, "Helong", "a=pt")
        val highwayCard = OnTheWay.rank(highway(service), 1_000.0, emptyList(), hasNote = true)!!
        assertEquals(
            "Last charger. " + HighwayText.hudCard(service, null, 1_000.0, metric),
            OnTheWay.cardSaid(highwayCard, 1_000.0, metric, "Last charger"),
        )
        val parked = OnTheWay.rank(highway(service), 1_000.0, listOf(park("Q-Park", "fee", 300.0), park("", "", 450.0)), hasNote = false)!!
        assertEquals(
            "Parking near destination: Q-Park, 300 metres from the destination, Paid. 2 more suggestions",
            OnTheWay.cardSaid(parked, 1_000.0, metric, null),
        )
        assertEquals("+2", OnTheWay.moreText(2))
        assertNull(OnTheWay.moreText(0))
        assertEquals("Show 1 more suggestion", OnTheWay.moreSaid(1))
        assertEquals("Show 3 more suggestions", OnTheWay.moreSaid(3))
    }

    // ---- How the card fits a narrow slot ----

    private val layout = HudLayout(1f)

    private fun car(w: Float, h: Float, turnH: Float): Slot {
        val base = layout.frame(w, h, turnH, 64f, 0f, 0f, 48f, 106f)
        return if (layout.isLandscape(w, h)) layout.carKeepOut(base.free, w, h, 24f, 0f, 0f, 48f, true) else layout.carKeepOut(base.free, w, h, 24f, 48f, 0f, 0f, true)
    }

    @Test
    fun aDistanceIsScaledToFitNeverBroken() {
        assertEquals(1f, CalloutFit.scale(60f, 73f), 0f)
        assertEquals(1f, CalloutFit.scale(73f, 73f), 0f)
        // "10.5 km" at 26 sp wider than the card: drawn smaller on its one line.
        assertEquals(73f / 80f, CalloutFit.scale(80f, 73f), 1e-6f)
        assertEquals(1f, CalloutFit.scale(80f, Float.POSITIVE_INFINITY), 0f)
        assertEquals(0f, CalloutFit.scale(80f, 0f), 0f)
    }

    @Test
    fun theNameGetsTwoFullWidthLines() {
        assertEquals(2, CalloutFit.NAME_MAX_LINES)
        // The 110 dp slot beside the ring on a 411 dp phone: 86 dp for the name and the distance, the "+N" on the sign's line.
        assertEquals(86f, CalloutFit.textDp(110f), 0f)
        assertEquals(CalloutPlacement.MIN_BESIDE_DP - 24f, CalloutFit.MIN_TEXT_DP, 0f)
        assertEquals(0f, CalloutFit.textDp(10f), 0f)
    }

    @Test
    fun besideTheRingTheCardTakesAllTheRoomLeftOfItAndNeverLess() {
        var narrowed = 0
        for ((w, h) in listOf(360f to 568f, 360f to 640f, 393f to 803f, 411f to 843f, 411f to 891f, 480f to 800f)) for (turnH in listOf(80f, 132f, 170f)) for (natural in listOf(150f, 220f)) {
            val car = car(w, h, turnH)
            val f = layout.frame(w, h, turnH, 64f, 72f, 173f, 48f, 106f, callout = CalloutSize(natural) { 120f }, car = car)
            val s = f.callout ?: continue
            assertTrue("text room ${CalloutFit.textDp(s.w)} on ${w}x$h", CalloutFit.textDp(s.w) >= CalloutFit.MIN_TEXT_DP)
            val keep = car.grow(layout.gap)
            if (s.w < natural - 0.5f && keep.x - s.x < natural && s.bottom > keep.y) {
                // Narrowed: to the ring's keep-out exactly, not to some fixed narrower width.
                assertEquals("${w}x$h", keep.x - s.x, s.w, 0.5f)
                narrowed++
            }
        }
        assertTrue("narrowed $narrowed", narrowed > 0)
    }

    // ---- Where the open list goes ----

    @Test
    fun everyOpeningOfTheListOpensItsOwnPanel() {
        val (closed, sheet) = OnTheWay.ListMode.CLOSED to OnTheWay.ListMode.SHEET
        // "+N", a tap on the card without a highway sheet, "All places ahead": the panel, never the callout slot.
        assertEquals(sheet, OnTheWay.opened(closed))
        // Already open (e.g. "All places ahead" from one of its rows): it stays open.
        assertEquals(sheet, OnTheWay.opened(sheet))
        assertEquals(listOf(closed, sheet), OnTheWay.ListMode.entries.toList())
    }

    @Test
    fun theOpenListHasEveryPlaceInTheCardsOrderUnderItsHeading() {
        val service = stop("services", 5_000.0, "Hollandse Brug")
        val toll = stop("toll", 8_000.0)
        val p1 = park("Q-Park", "fee", 300.0)
        val p2 = park("", "", 450.0)
        val parked = OnTheWay.rank(highway(service, toll), 1_000.0, listOf(p1, p2), hasNote = true)!!
        // The panel lists the card's place and every one behind "+N", in the card's order, under the car-park heading.
        assertEquals(listOf(p1, p2, service, toll), parked.all)
        assertEquals(OnTheWay.PARKING_HEADING, OnTheWay.heading(parked))
        val plain = OnTheWay.rank(highway(service, toll), 1_000.0, emptyList(), hasNote = false)!!
        assertEquals(OnTheWay.HEADING, OnTheWay.heading(plain))
        assertEquals("Close the list", OnTheWay.CLOSE)
    }

    @Test
    fun theAddHintReadsAddAndSaysAddAsStop() {
        // The small trailing cue on every suggestion row: a short visible word, a plain TalkBack phrase.
        assertEquals("Add", OnTheWay.ADD_HINT)
        assertEquals("Add as stop", OnTheWay.ADD_SAID)
    }
}
