package org.orbitmaps.app.features

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.orbitmaps.app.geo.LngLat
import org.orbitmaps.app.nav.RouteInfo
import org.orbitmaps.app.nav.TravelMode
import uniffi.ferrostar.BoundingBox
import uniffi.ferrostar.DrivingSide
import uniffi.ferrostar.GeographicCoordinate
import uniffi.ferrostar.ManeuverModifier
import uniffi.ferrostar.ManeuverType
import uniffi.ferrostar.Route
import uniffi.ferrostar.RouteStep
import uniffi.ferrostar.VisualInstruction
import uniffi.ferrostar.VisualInstructionContent

/** Highway mode: the motorway stretch the car is on, what lies ahead on it, and service-area reminders. */
class HighwayAheadTest {
    private fun f(kind: String, label: String = "", extra: String = "") = RoadFeature(kind, LngLat(0.0, 0.0), label, extra)

    // ---- Stretches -------------------------------------------------------

    @Test
    fun fastPiecesMakeAStretchAndShortSlowOnesAreBridged() {
        val pieces = listOf(
            SpeedPiece(0.0, 1_000.0, 40.0), // town and the on-ramp
            SpeedPiece(1_000.0, 20_000.0, 110.0),
            SpeedPiece(20_000.0, 20_600.0, 30.0), // a toll plaza on the main line
            SpeedPiece(20_600.0, 50_000.0, 100.0),
            SpeedPiece(50_000.0, 55_000.0, 50.0), // off the motorway
        )
        val p = HighwayProfile.build(pieces, exits = emptyList())
        assertEquals(listOf(RoadStretch(1_000.0, 50_000.0)), p.stretches)
        assertNull(p.at(500.0))
        assertEquals(RoadStretch(1_000.0, 50_000.0), p.at(20_300.0))
        assertNull(p.at(52_000.0))
    }

    @Test
    fun anExitEndsTheRoadEvenWhenTheNextRoadIsFastToo() {
        // A motorway-to-motorway interchange by a ramp: "this road" ends at the exit.
        val pieces = listOf(SpeedPiece(0.0, 30_000.0, 110.0), SpeedPiece(30_000.0, 30_800.0, 60.0), SpeedPiece(30_800.0, 60_000.0, 110.0))
        val p = HighwayProfile.build(pieces, exits = listOf(29_500.0))
        // The ramp after the exit (still fast here) and the next motorway are the next road.
        assertEquals(listOf(RoadStretch(0.0, 29_500.0), RoadStretch(29_500.0, 60_000.0)), p.stretches)
        assertEquals(RoadStretch(0.0, 29_500.0), p.at(29_499.0))
        assertEquals(RoadStretch(29_500.0, 60_000.0), p.at(29_500.0))
        // An exit inside a fast piece splits it.
        val q = HighwayProfile.build(listOf(SpeedPiece(0.0, 40_000.0, 120.0)), exits = listOf(15_000.0))
        assertEquals(listOf(RoadStretch(0.0, 15_000.0), RoadStretch(15_000.0, 40_000.0)), q.stretches)
    }

    @Test
    fun longSlowGapsAndShortFastBitsAreNotMotorway() {
        val pieces = listOf(
            SpeedPiece(0.0, 10_000.0, 100.0),
            SpeedPiece(10_000.0, 13_000.0, 40.0), // 3 km of town: not bridged
            SpeedPiece(13_000.0, 14_500.0, 80.0), // 1.5 km fast arterial: too short
            SpeedPiece(14_500.0, 16_000.0, 40.0),
        )
        assertEquals(listOf(RoadStretch(0.0, 10_000.0)), HighwayProfile.build(pieces, emptyList()).stretches)
        assertTrue(HighwayProfile.build(emptyList(), emptyList()).stretches.isEmpty())
    }

    // ---- Ahead on this road ----------------------------------------------

    private val profile = HighwayProfile(listOf(RoadStretch(0.0, 60_000.0)))
    private val helong = f("services", "Helong Service Area", "a=pfctr;fuel=Sinopec;ev=State Grid")
    private val ahead = listOf(
        RouteFeature(f("camera", extra = "maxspeed=100"), 1_500.0),
        RouteFeature(f("exit", "Exit 3", "3"), 2_000.0),
        RouteFeature(helong, 8_800.0),
        RouteFeature(f("rest_area", "Quiet Stop"), 30_000.0),
        RouteFeature(f("toll", "Main Line Toll"), 40_300.0),
        RouteFeature(f("services", "Just Past The Exit"), 60_200.0), // its slip road leaves before the exit
        RouteFeature(f("toll", "Exit Toll"), 61_500.0), // on the exit ramp
        RouteFeature(f("services", "Next Road Services"), 70_000.0),
        RouteFeature(f("toll", "Far Toll"), 80_000.0),
    )

    @Test
    fun servicesAndTollsUntilTheRouteLeavesTheRoad() {
        val h = HighwayAhead.of(profile, ahead, 1_000.0)!!
        assertEquals(listOf("Helong Service Area", "Quiet Stop", "Just Past The Exit"), h.services.map { it.feature.label })
        assertEquals(listOf("Main Line Toll", "Exit Toll"), h.tolls.map { it.feature.label })
        assertEquals(59_000.0, h.leftOnRoad(1_000.0), 1e-9)
        assertEquals("Helong Service Area", h.nextService(1_000.0)?.feature?.label)
        assertEquals("Main Line Toll", h.nextToll(1_000.0)?.feature?.label)
        assertEquals(listOf(Amenity.PARKING, Amenity.FUEL, Amenity.CHARGING, Amenity.TOILETS, Amenity.FOOD), h.nextService(1_000.0)!!.info.amenities)
        // In route order, services and tolls mixed.
        assertEquals(listOf(8_800.0, 30_000.0, 40_300.0, 60_200.0, 61_500.0), h.stops.map { it.at })
    }

    @Test
    fun passedStopsDropOffAndOffTheMotorwayThereIsNothing() {
        val h = HighwayAhead.of(profile, ahead, 9_000.0)!!
        assertEquals("Quiet Stop", h.nextService(9_000.0)?.feature?.label)
        // Between recomputes the list may hold a stop just passed: the next ones skip it.
        val stale = HighwayAhead.of(profile, ahead, 8_700.0)!!
        assertEquals("Quiet Stop", stale.nextService(8_850.0)?.feature?.label)
        assertEquals(4, stale.ahead(8_850.0).size)
        assertNull(HighwayAhead.of(profile, ahead, 65_000.0))
        assertNull(HighwayAhead.of(HighwayProfile.EMPTY, ahead, 1_000.0))
        // Near the end: only the exit toll is left, no services.
        val end = HighwayAhead.of(profile, ahead, 60_500.0)
        assertNull("past the stretch end", end)
        val last = HighwayAhead.of(profile, ahead, 59_990.0)!!
        assertNull(last.nextService(60_250.0))
        assertEquals("Exit Toll", last.nextToll(60_250.0)?.feature?.label)
    }

    // ---- Petrol and charging stations ----------------------------------------

    private fun at(kind: String, label: String, at: Double, extra: String = "", offset: Double = 20.0) =
        RouteFeature(f(kind, label, extra), at, offset)

    @Test
    fun petrolAndChargingStationsJoinTheListInRouteOrder() {
        val route = listOf(
            at("fuel", "Sinopec Qiaotou", 4_000.0, "Sinopec"),
            helongAt(8_800.0),
            at("charging", "State Grid Hub", 12_000.0, "4"),
            at("toll", "Main Line Toll", 40_300.0),
            at("fuel", "Past The Exit", 60_100.0), // the next road's
            at("charging", "Far Hub", 75_000.0),
        )
        val h = HighwayAhead.of(profile, route, 1_000.0)!!
        assertEquals(listOf("Sinopec Qiaotou", "Helong Service Area", "State Grid Hub", "Main Line Toll"), h.stops.map { it.feature.label })
        assertEquals("Sinopec Qiaotou", h.nextFuel(1_000.0)?.feature?.label)
        assertEquals("State Grid Hub", h.nextCharging(1_000.0)?.feature?.label)
        assertEquals("Sinopec Qiaotou", h.nextPetrol(1_000.0)?.feature?.label)
        assertEquals("State Grid Hub", h.nextPetrol(5_000.0)?.feature?.label)
        assertNull(h.nextFuel(5_000.0))
        // A station's own brand and amenity; a charging station has no operator.
        assertEquals(listOf(Amenity.FUEL), h.nextFuel(1_000.0)!!.info.amenities)
        assertEquals("Sinopec", h.nextFuel(1_000.0)!!.info.fuelBrand)
        assertNull(h.nextCharging(1_000.0)!!.info.chargingOperator)
        // Services and tolls are as before.
        assertEquals(listOf("Helong Service Area"), h.services.map { it.feature.label })
        assertEquals(listOf("Main Line Toll"), h.tolls.map { it.feature.label })
        assertTrue(h.nextFuel(1_000.0)!!.isFuel && !h.nextFuel(1_000.0)!!.isService)
    }

    private fun helongAt(m: Double) = RouteFeature(helong, m, 40.0)

    @Test
    fun aStationInsideAServiceAreaOrMappedTwiceIsListedOnce() {
        val route = listOf(
            helongAt(8_800.0),
            at("fuel", "Sinopec (in the area)", 8_950.0, "Sinopec"), // part of the service area: its icons say so
            at("fuel", "Shell Kuiper", 20_000.0, "Shell", offset = 90.0),
            at("fuel", "Shell Kuiper", 20_400.0, "Shell", offset = 30.0), // the other carriageway's twin: the nearer one stays
            at("fuel", "", 30_000.0, "BP", offset = 70.0),
            at("fuel", "BP Highway", 30_060.0, "BP", offset = 40.0), // two nodes of one station
            at("charging", "Hub", 20_050.0), // another kind is not a twin
        )
        val h = HighwayAhead.of(profile, route, 0.0)!!
        assertEquals(listOf("Helong Service Area", "Hub", "Shell Kuiper", "BP Highway"), h.stops.map { it.feature.label.ifEmpty { "?" } })
        assertEquals(30.0, h.stops.first { it.feature.label == "Shell Kuiper" }.offset, 0.0)
    }

    @Test
    fun aFuelDenseStretchIsCappedButKeepsServiceAreasAndTolls() {
        val dense = (1..30).map { at("fuel", "Fuel $it", it * 500.0, "") } + (1..30).map { at("charging", "EV $it", it * 500.0 + 250.0) }
        val city = HighwayAhead.of(profile, dense, 0.0)!!
        assertEquals(HighwayAhead.MAX_STOPS, city.stops.size)
        // The nearest of each kind.
        assertEquals(listOf("Fuel 1", "Fuel 2", "Fuel 3", "Fuel 4"), city.stops.filter { it.isFuel }.map { it.feature.label })
        assertEquals(listOf("EV 1", "EV 2", "EV 3", "EV 4"), city.stops.filter { it.isCharging }.map { it.feature.label })
        assertEquals(city.stops.map { it.at }.sorted(), city.stops.map { it.at })
        // Service areas and tolls are never left out for stations, which keep two of each kind at least.
        val sparse = (1..6).map { at("services", "Area $it", 10_000.0 * it) } + (1..3).map { at("toll", "Toll $it", 5_000.0 * it + 100) }
        val full = HighwayAhead.of(profile, sparse + dense, 0.0)!!
        assertEquals(6, full.services.size)
        assertEquals(3, full.tolls.size)
        assertEquals(2, full.stops.count { it.isFuel })
        assertEquals(2, full.stops.count { it.isCharging })
        // As the car moves on, the next ones fill in.
        assertEquals("Fuel 10", HighwayAhead.of(profile, dense, 4_800.0)!!.nextFuel(4_800.0)?.feature?.label)
    }

    @Test
    fun stationsMatchOntoTheRouteFromThePack() {
        val line = listOf(LngLat(77.2, 28.6), LngLat(77.2, 28.609), LngLat(77.2, 28.618))
        val pack = RoadFeatures.parse(
            """{"v":1,"items":[
                ["fuel",77.2008,28.603,"Indian Oil","Indian Oil"],
                ["fuel",77.205,28.604,"Too far","BP"],
                ["charging",77.2004,28.612,"","4"]
            ]}""",
        )
        val m = pack.matchRoute(line).ahead
        assertEquals(listOf("fuel", "charging"), m.map { it.feature.kind })
        assertEquals("Indian Oil", m[0].feature.label)
    }

    @Test
    fun recomputeEveryFiftyMetres() {
        assertEquals(HighwayAhead.bucket(1_000.0), HighwayAhead.bucket(1_049.0))
        assertTrue(HighwayAhead.bucket(1_050.0) > HighwayAhead.bucket(1_049.0))
    }

    @Test
    fun oldPacksGiveServicesWithoutAmenities() {
        val old = listOf(RouteFeature(f("services", "Hackelaar", ""), 5_000.0), RouteFeature(f("toll"), 9_000.0))
        val h = HighwayAhead.of(profile, old, 0.0)!!
        assertEquals(ServiceInfo.UNKNOWN, h.nextService(0.0)!!.info)
        assertTrue(h.nextService(0.0)!!.info.amenities.isEmpty())
        assertNotNull(h.nextToll(0.0))
    }

    // ---- The route model --------------------------------------------------

    private fun ann(mps: Double, d: Double) = JSONObject().put("speed", mps).put("distance", d).put("duration", d / mps).toString()

    private fun step(from: GeographicCoordinate, to: GeographicCoordinate, distance: Double, mps: Double, type: ManeuverType) = RouteStep(
        geometry = listOf(from, to),
        distance = distance,
        duration = distance / mps,
        roadName = null,
        exits = emptyList(),
        instruction = "",
        visualInstructions = listOf(
            VisualInstruction(VisualInstructionContent("", type, ManeuverModifier.RIGHT, null, emptyList(), emptyList()), null, null, distance),
        ),
        spokenInstructions = emptyList(),
        annotations = (0 until 10).map { ann(mps, distance / 10) },
        incidents = emptyList(),
        drivingSide = DrivingSide.RIGHT,
        roundaboutExitNumber = null,
    )

    @Test
    fun routeInfoFindsTheMotorwayAndItsExit() {
        // 1 km of town, 20 km of motorway ending at an exit, 3 km of fast ramp road, 2 km of town.
        val pts = listOf(0.0, 0.009, 0.189, 0.216, 0.234).map { GeographicCoordinate(23.0 + it, 113.0) }
        val steps = listOf(
            step(pts[0], pts[1], 1_000.0, 11.0, ManeuverType.MERGE),
            step(pts[1], pts[2], 20_000.0, 30.0, ManeuverType.OFF_RAMP),
            step(pts[2], pts[3], 3_000.0, 25.0, ManeuverType.TURN),
            step(pts[3], pts[4], 2_000.0, 11.0, ManeuverType.ARRIVE),
        )
        val route = Route(pts, BoundingBox(pts.first(), pts.last()), 26_000.0, emptyList(), steps)
        val info = RouteInfo(route, 0)
        val stretches = info.highway.stretches
        assertEquals(2, stretches.size)
        assertEquals(info.toLineMetres(1_000.0), stretches[0].start, 1.0)
        assertEquals(info.toLineMetres(21_000.0), stretches[0].end, 1.0)
        // The 3 km fast road after the exit is a road of its own, cut again where the route turns off it.
        assertEquals(info.toLineMetres(24_000.0), stretches[1].end, 1.0)
        // On foot there is no highway mode.
        assertTrue(RouteInfo(route, 0, TravelMode.WALK).highway.stretches.isEmpty())
    }

    // ---- Twin service areas -------------------------------------------------

    @Test
    fun oneServiceAreaPerNamePairKeepsTheOneOnTheCarsSide() {
        val mine = RouteFeature(f("services", "De Watering"), 5_000.0, offset = 40.0)
        val across = RouteFeature(f("services", "De Watering"), 5_080.0, offset = 95.0)
        val other = RouteFeature(f("services", "Other"), 5_100.0, offset = 120.0)
        val later = RouteFeature(f("services", "De Watering"), 9_000.0, offset = 90.0)
        val toll = RouteFeature(f("toll"), 5_050.0)
        assertEquals(listOf(mine, toll, other, later), RoadFeatures.oneSidePerServiceArea(listOf(mine, toll, across, other, later)))
        assertEquals(listOf(mine), RoadFeatures.oneSidePerServiceArea(listOf(across.copy(at = 4_950.0), mine)))
    }

    // ---- Reminders ---------------------------------------------------------

    @Test
    fun remindsTwoKilometresBeforeAndBeforeTheExitOnceEach() {
        val r = ServiceReminders()
        assertTrue(r.due(0.0, ahead).isEmpty())
        r.set(helong, true)
        assertTrue(r.isOn(helong))
        assertTrue(r.due(5_000.0, ahead).isEmpty()) // 3.8 km away
        val first = r.due(6_820.0, ahead)
        assertEquals(1, first.size)
        assertEquals(ServiceReminders.Stage.APPROACH, first[0].stage)
        assertEquals(1_980.0, first[0].distanceM, 1e-9)
        assertTrue("once", r.due(6_900.0, ahead).isEmpty())
        assertTrue(r.due(7_900.0, ahead).isEmpty()) // exit (8.5 km) still 600 m away
        val second = r.due(8_010.0, ahead)
        assertEquals(listOf(ServiceReminders.Stage.EXIT), second.map { it.stage })
        assertEquals(490.0, second[0].distanceM, 1e-9)
        assertTrue("once", r.due(8_100.0, ahead).isEmpty())
        assertTrue(r.due(9_000.0, ahead).isEmpty())
    }

    @Test
    fun aLateReminderSaysWhatIsStillAheadAndNothingOncePassed() {
        val late = ServiceReminders().apply { set(helong, true) }
        // Turned on 1.2 km before: the approach now, at its real distance.
        assertEquals(1_200.0, late.due(7_600.0, ahead).single().distanceM, 1e-9)
        // Turned on 600 m before: straight to the exit prompt.
        val close = ServiceReminders().apply { set(helong, true) }
        assertEquals(ServiceReminders.Stage.EXIT, close.due(8_200.0, ahead).single().stage)
        // A jump past the exit says nothing, and nothing later.
        val passed = ServiceReminders().apply { set(helong, true) }
        assertTrue(passed.due(8_700.0, ahead).isEmpty())
        assertTrue(passed.due(8_000.0, ahead).isEmpty())
    }

    @Test
    fun remindersFollowTheRouteAndCanBeTurnedOff() {
        val r = ServiceReminders()
        r.set(helong, true)
        // After a reroute that no longer passes it: it waits.
        assertTrue(r.due(7_000.0, emptyList()).isEmpty())
        // Back on a route past it (another position along the new route).
        val rerouted = listOf(RouteFeature(helong, 3_000.0))
        assertEquals(1, r.due(1_500.0, rerouted).size)
        r.set(helong, false)
        assertFalse(r.isOn(helong))
        assertTrue(r.due(2_600.0, rerouted).isEmpty())
        // On again: its prompts start afresh.
        r.set(helong, true)
        assertEquals(ServiceReminders.Stage.EXIT, r.due(2_300.0, rerouted).single().stage)
        r.clear()
        assertTrue(r.isEmpty)
    }

    @Test
    fun spokenReminders() {
        val p = ServiceReminders.Prompt(f("services", "Helong"), ServiceReminders.Stage.APPROACH, 2_000.0)
        assertEquals("Service area Helong in 2 kilometres", ServiceReminders.spoken(p, "2 kilometres"))
        assertEquals("Service area Helong, exit in 500 metres", ServiceReminders.spoken(p.copy(stage = ServiceReminders.Stage.EXIT), "500 metres"))
        assertEquals("Helong Service Area", ServiceReminders.name(helong))
        assertEquals("禾龙服务区", ServiceReminders.name(f("services", "禾龙服务区")))
        assertEquals("Service area", ServiceReminders.name(f("services")))
        assertEquals("Rest area Quiet Stop", ServiceReminders.name(f("rest_area", "Quiet Stop")))
    }
}
