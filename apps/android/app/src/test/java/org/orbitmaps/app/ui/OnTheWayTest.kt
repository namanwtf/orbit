package org.orbitmaps.app.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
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

/** The suggestions on the way as one system: the one ranking for the callout slot, car parks as suggestions, their words, the open list's room. */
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
        assertEquals(OnTheWay.PARKING_SHORT, OnTheWay.shortHeading(c))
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

    // ---- The open list's room in the slot ----

    private val layout = HudLayout(1f)
    private val compact = CalloutSize(200f) { 64f }

    private fun car(w: Float, h: Float, turnH: Float): Slot {
        val base = layout.frame(w, h, turnH, 64f, 0f, 0f, 48f, 106f)
        return if (layout.isLandscape(w, h)) layout.carKeepOut(base.free, w, h, 24f, 0f, 0f, 48f, true) else layout.carKeepOut(base.free, w, h, 24f, 48f, 0f, 0f, true)
    }

    private fun frame(w: Float, h: Float, turnH: Float, callout: CalloutSize, notes: List<Pair<Float, Float>> = emptyList()) =
        layout.frame(w, h, turnH, 64f, 72f, 173f, 48f, 106f, notes = notes, callout = callout, car = car(w, h, turnH))

    @Test
    fun theOpenListAlwaysGetsTheSlotItMeasuredItselfFor() {
        val screens = listOf(320f to 544f, 360f to 568f, 360f to 640f, 393f to 803f, 411f to 843f, 600f to 912f).flatMap { (w, h) -> listOf(w to h, h to w) }
        var checked = 0
        for ((w, h) in screens) for (turnH in listOf(80f, 132f, 170f)) for (notes in listOf(emptyList(), listOf(150f to 36f))) {
            val before = frame(w, h, turnH, compact, notes)
            if (before.callout == null) continue
            val room = OnTheWay.openRoomDp(before, 1f, layout.gap, OnTheWay.OPEN_MAX_DP, CalloutPlacement.MIN_BESIDE_DP)!!
            if (room < 1f) continue
            // As tall as it may be (it scrolls inside): still placed, clear of the speed pill, its notes and the car.
            val open = frame(w, h, turnH, CalloutSize(OnTheWay.OPEN_MAX_DP) { room }, notes)
            val s = open.callout
            assertNotNull("open list waits on ${w}x$h, turn $turnH, room $room", s)
            for (o in listOfNotNull(open.speed, open.car) + open.notes) assertFalse("$s meets $o on ${w}x$h", s!!.overlaps(o))
            checked++
        }
        assertTrue("checked $checked layouts", checked >= 20)
    }

    @Test
    fun noFrameYetMeansNoCap() {
        assertNull(OnTheWay.openRoomDp(null, 2f, 16f, 520f, 160f))
    }

    // ---- How the card fits a narrow slot ----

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

    @Test
    fun theListHeadingGetsTwoFullWidthLinesWithNoWordBrokenElseTheShortOne() {
        // "Parking near destination" on the 86 dp line of a 110 dp list beside the ring: "destination"
        // (its longest word, about 80 dp at 14 sp) fits, two lines, nothing cut: drawn in full.
        assertTrue(CalloutFit.headingFits(longestWord = 80f, lineWidth = CalloutFit.textDp(110f), cut = false))
        // The old row left it about 40 dp beside the sign and Close: "destination" would break mid-word.
        assertFalse(CalloutFit.headingFits(longestWord = 80f, lineWidth = 40f, cut = false))
        // Every word fits but they need a third line: cut, so the short heading.
        assertFalse(CalloutFit.headingFits(longestWord = 30f, lineWidth = 40f, cut = true))
        assertTrue(CalloutFit.headingFits(longestWord = 80f, lineWidth = 80f, cut = false))
        assertTrue(CalloutFit.headingFits(longestWord = 80f, lineWidth = Float.POSITIVE_INFINITY, cut = false))
        // Off a car park the heading is short already.
        val c = OnTheWay.rank(highway(stop("services", 5_000.0)), 1_000.0, emptyList(), hasNote = false)!!
        assertEquals(OnTheWay.HEADING, OnTheWay.heading(c))
        assertEquals(OnTheWay.HEADING, OnTheWay.shortHeading(c))
    }

    @Test
    fun theShortHeadingStaysUntilTheLineIsWiderThanWhereTheFullOneFailed() {
        assertFalse(CalloutFit.keepShort(null, 200))
        assertTrue(CalloutFit.keepShort(120, 120))
        assertTrue(CalloutFit.keepShort(120, 90))
        // Wider (the list lifted above the ring): the full heading is tried again.
        assertFalse(CalloutFit.keepShort(120, 121))
    }

    // ---- In place or as a sheet ----

    @Test
    fun theListStaysInPlaceOnlyWithRoomForItsHeadingAndTwoRows() {
        // CI frame 11-parking-list: the junction view and the full speed column left the slot about 80 dp,
        // the heading part alone; in place it showed no car park at all. Now: the sheet.
        assertFalse(OnTheWay.fitsInPlace(82f, 88f, listOf(66f, 66f, 66f)))
        // Room for the heading and two rows (the third scrolls): in place, as before.
        assertTrue(OnTheWay.fitsInPlace(220f, 88f, listOf(66f, 66f, 66f)))
        assertFalse(OnTheWay.fitsInPlace(219f, 88f, listOf(66f, 66f, 66f)))
        // Rounding between px and dp never sends it to the sheet.
        assertTrue(OnTheWay.fitsInPlace(219.6f, 88f, listOf(66f, 66f, 66f)))
        // A single suggestion: the heading and that one row.
        assertTrue(OnTheWay.fitsInPlace(154f, 88f, listOf(66f)))
        assertFalse(OnTheWay.fitsInPlace(150f, 88f, listOf(66f)))
        // A tall row (a two-line name, tags on two lines) counts as measured.
        assertFalse(OnTheWay.fitsInPlace(220f, 88f, listOf(100f, 66f)))
        // Before the first layout there is no cap.
        assertTrue(OnTheWay.fitsInPlace(null, 88f, listOf(66f, 66f)))
    }

    @Test
    fun aSheetStaysASheetUntilClosedAndOpeningTriesInPlaceFirst() {
        val (closed, inPlace, sheet) = Triple(OnTheWay.ListMode.CLOSED, OnTheWay.ListMode.IN_PLACE, OnTheWay.ListMode.SHEET)
        assertEquals(inPlace, OnTheWay.opened(closed))
        assertEquals(inPlace, OnTheWay.opened(inPlace))
        // "All places ahead" from a row of the sheet goes back to the sheet, not into the crowded slot.
        assertEquals(sheet, OnTheWay.opened(sheet))
        assertEquals(sheet, OnTheWay.afterLayout(inPlace, fits = false))
        assertEquals(inPlace, OnTheWay.afterLayout(inPlace, fits = true))
        // More room later does not pull an open sheet back into the slot.
        assertEquals(sheet, OnTheWay.afterLayout(sheet, fits = true))
        assertEquals(closed, OnTheWay.afterLayout(closed, fits = false))
    }

    @Test
    fun withTheJunctionViewAndTheFullSpeedColumnTheListOpensAsASheet() {
        val head = 88f
        val rows = listOf(66f, 66f, 66f)
        // A 411 x 891 dp phone, as in CI: the turn card with its junction view, and the speed column with the
        // limit, average speed and remaining distance.
        val (w, h) = 411f to 891f
        val crowdedTurn = 360f
        val crowded = layout.frame(w, h, crowdedTurn, 64f, 72f, 235f, 48f, 106f, callout = compact, car = car(w, h, crowdedTurn))
        val tight = OnTheWay.openRoomDp(crowded, 1f, layout.gap, OnTheWay.OPEN_MAX_DP, CalloutPlacement.MIN_BESIDE_DP)!!
        assertFalse("room $tight", OnTheWay.fitsInPlace(tight, head, rows))
        // A plain turn card and the compact speed pill: in place, as before.
        val calm = layout.frame(w, h, 132f, 64f, 72f, 120f, 48f, 106f, callout = compact, car = car(w, h, 132f))
        val roomy = OnTheWay.openRoomDp(calm, 1f, layout.gap, OnTheWay.OPEN_MAX_DP, CalloutPlacement.MIN_BESIDE_DP)!!
        assertTrue("room $roomy", OnTheWay.fitsInPlace(roomy, head, rows))
    }
}
