package org.orbitmaps.app.guidance

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.orbitmaps.app.features.RoadFeature
import org.orbitmaps.app.geo.LngLat
import org.orbitmaps.app.nav.Lane
import org.orbitmaps.guidance.DrivingSide as GDrivingSide
import org.orbitmaps.guidance.UnitSystem
import org.orbitmaps.guidance.lanes.LaneSource
import org.orbitmaps.guidance.lanes.LaneState
import org.orbitmaps.guidance.phrasing.ManeuverKind
import org.orbitmaps.guidance.speed.RoadClass
import uniffi.ferrostar.BoundingBox
import uniffi.ferrostar.DrivingSide
import uniffi.ferrostar.GeographicCoordinate
import uniffi.ferrostar.ManeuverModifier
import uniffi.ferrostar.ManeuverType
import uniffi.ferrostar.Route
import uniffi.ferrostar.RouteStep
import uniffi.ferrostar.VisualInstruction
import uniffi.ferrostar.VisualInstructionContent

class GuidanceTest {

    // ---- Country lookup ------------------------------------------------------

    @Test
    fun locatesTheTestRegionsAndTheirNeighbours() {
        val cases = mapOf(
            LngLat(4.8952, 52.3702) to "NL", // Amsterdam
            LngLat(77.209, 28.6139) to "IN", // New Delhi (inside Pakistan's and China's outer boxes)
            LngLat(77.03, 28.46) to "IN", // Gurugram
            LngLat(74.35, 31.55) to "PK", // Lahore
            LngLat(139.767, 35.681) to "JP", // Tokyo
            LngLat(36.817, -1.286) to "KE", // Nairobi
            LngLat(-46.633, -23.55) to "BR", // São Paulo
            LngLat(-99.133, 19.433) to "MX", // Mexico City
            LngLat(-95.37, 29.76) to "US", // Houston, inside Mexico's outer extent
            LngLat(-79.38, 43.65) to "CA", // Toronto, inside the US box
            LngLat(-123.12, 49.28) to "CA", // Vancouver
            LngLat(4.35, 50.85) to "BE", // Brussels
            LngLat(6.13, 49.61) to "LU",
            LngLat(-6.26, 53.35) to "IE", // Dublin
            LngLat(-5.93, 54.6) to "GB", // Belfast
            LngLat(-70.65, -33.45) to "CL", // Santiago
            LngLat(-68.83, -32.89) to "AR", // Mendoza
            LngLat(88.36, 22.57) to "IN", // Kolkata
            LngLat(90.41, 23.81) to "BD", // Dhaka
        )
        for ((p, cc) in cases) assertEquals("$p", cc, CountryLocator.locate(p))
        assertNull(CountryLocator.locate(LngLat(-30.0, 0.0))) // mid-Atlantic
    }

    @Test
    fun declaredCountryWins() {
        assertEquals("GB-WLS", CountryLocator.resolve("gb-wls", LngLat(4.9, 52.37)))
        assertEquals("NL", CountryLocator.resolve(null, LngLat(4.9, 52.37)))
        assertEquals("NL", CountryLocator.resolve("not a code", LngLat(4.9, 52.37)))
    }

    // ---- Speed limits ----------------------------------------------------------

    @Test
    fun parsesValhallaAnnotations() {
        val tagged = SegmentAnnotation.parse("""{"maxspeed":{"speed":50,"unit":"km/h"},"speed":12.5,"distance":30}""")
        assertEquals(50, tagged.maxspeed)
        assertFalse(tagged.needsInference)
        assertEquals(45.0, tagged.expectedKmh!!, 1e-9)
        val unknown = SegmentAnnotation.parse("""{"maxspeed":{"unknown":true},"speed":8.0}""")
        assertTrue(unknown.needsInference)
        val none = SegmentAnnotation.parse("""{"maxspeed":{"none":true},"speed":36.0}""")
        assertTrue(none.unlimited)
        assertFalse(none.needsInference)
        assertEquals("mph", SegmentAnnotation.parse("""{"maxspeed":{"speed":30,"unit":"mph"}}""").maxspeedUnit)
        assertEquals(SegmentAnnotation.NONE, SegmentAnnotation.parse("not json"))
    }

    @Test
    fun guessesTheRoadFromExpectedSpeed() {
        assertEquals(RoadClass.MOTORWAY, RoadContext.guessRoad(105.0, false)!!.roadClass)
        assertEquals(RoadClass.RESIDENTIAL, RoadContext.guessRoad(25.0, false)!!.roadClass)
        val ramp = RoadContext.guessRoad(40.0, true)!!
        assertEquals(RoadClass.PRIMARY, ramp.roadClass)
        assertEquals("primary_link", ramp.tags["highway"])
        assertNull(RoadContext.guessRoad(null, false))
        // Without a density grid, slow roads count as urban; motorways never do.
        assertTrue(RoadContext.isUrban(null, 30.0, RoadClass.RESIDENTIAL))
        assertFalse(RoadContext.isUrban(null, 40.0, RoadClass.MOTORWAY))
        assertFalse(RoadContext.isUrban(false, 30.0, RoadClass.RESIDENTIAL))
    }

    @Test
    fun anExpresswayThroughATownIsNotReadAsATrunkRoad() {
        // Valhalla gives an untagged motorway in a dense area 89 km/h (a rural trunk road gets 90):
        // in a town that is the motorway, not a trunk road with the city default.
        assertEquals(RoadClass.MOTORWAY, RoadContext.guessRoad(88.9, false, densityUrban = true)!!.roadClass)
        assertEquals(RoadClass.TRUNK, RoadContext.guessRoad(73.0, false, densityUrban = true)!!.roadClass)
        assertEquals(RoadClass.PRIMARY, RoadContext.guessRoad(57.0, false, densityUrban = true)!!.roadClass)
        assertEquals(RoadClass.SECONDARY, RoadContext.guessRoad(49.0, false, densityUrban = true)!!.roadClass)
        assertEquals(RoadClass.TERTIARY, RoadContext.guessRoad(40.0, false, densityUrban = true)!!.roadClass)
        assertEquals(RoadClass.RESIDENTIAL, RoadContext.guessRoad(30.0, false, densityUrban = true)!!.roadClass)
        // Outside towns Valhalla's rural speeds: 105 / 90 / 75 / 60 / 50.
        assertEquals(RoadClass.MOTORWAY, RoadContext.guessRoad(105.0, false, densityUrban = false)!!.roadClass)
        assertEquals(RoadClass.TRUNK, RoadContext.guessRoad(90.0, false, densityUrban = false)!!.roadClass)
        assertEquals(RoadClass.PRIMARY, RoadContext.guessRoad(75.0, false, densityUrban = false)!!.roadClass)
        assertEquals(RoadClass.SECONDARY, RoadContext.guessRoad(60.0, false, densityUrban = false)!!.roadClass)
        assertEquals(RoadClass.TERTIARY, RoadContext.guessRoad(50.0, false, densityUrban = false)!!.roadClass)
        // The Noida–Greater Noida Expressway case: untagged motorway in a dense area, India.
        val noida = RouteGuidance.inferLimit("IN", 88.9, onLink = false, densityUrban = true)!!
        assertEquals(80, noida.value)
        assertTrue(noida.inferred)
        assertEquals(100, RouteGuidance.inferLimit("IN", 105.0, false, false)!!.value)
    }

    @Test
    fun aMatchedRoadUsesItsOwnClass() {
        assertEquals(RoadClass.MOTORWAY, RoadContext.fromValhalla("motorway"))
        assertEquals(RoadClass.TRUNK, RoadContext.fromValhalla("trunk"))
        assertEquals(RoadClass.SERVICE, RoadContext.fromValhalla("service_other"))
        assertEquals(RoadClass.LIVING_STREET, RoadContext.fromValhalla("residential", "living_street"))
        assertNull(RoadContext.fromValhalla(null))
        assertNull(RoadContext.fromValhalla("track"))
        // Built-up or not from Valhalla's speed on the class: 89 on a motorway is its urban speed.
        assertEquals(true, RoadContext.urbanBySpeed(RoadClass.MOTORWAY, 89.0))
        assertEquals(false, RoadContext.urbanBySpeed(RoadClass.MOTORWAY, 105.0))
        assertEquals(true, RoadContext.urbanBySpeed(RoadClass.TRUNK, 73.0))
        assertEquals(false, RoadContext.urbanBySpeed(RoadClass.TRUNK, 90.0))
        assertNull(RoadContext.urbanBySpeed(RoadClass.TRUNK, null))
        // India: an expressway is never a 50; a national highway through a town 60.
        assertEquals(80, RouteGuidance.inferLimit("IN", RoadClass.MOTORWAY, 89.0, onLink = false)!!.value)
        assertEquals(100, RouteGuidance.inferLimit("IN", RoadClass.MOTORWAY, 105.0, onLink = false)!!.value)
        assertEquals(60, RouteGuidance.inferLimit("IN", RoadClass.TRUNK, 73.0, onLink = false)!!.value)
        assertEquals(50, RouteGuidance.inferLimit("IN", RoadClass.TERTIARY, 40.0, onLink = false)!!.value)
        // The service road beside it keeps its own, low, estimate.
        assertEquals(20, RouteGuidance.inferLimit("IN", RoadClass.SERVICE, 20.0, onLink = false)!!.value)
        // No class: guessed from the speed as before.
        assertEquals(RouteGuidance.inferLimit("NL", 100.0, false, null), RouteGuidance.inferLimit("NL", null, 100.0, onLink = false))
    }

    @Test
    fun aKondliSideStreetIsNeverEstimatedAtSeventy() {
        // East Delhi at night: a residential street, nothing tagged, the pack's place grid sparse
        // there (few mapped shops), so "not built-up". Valhalla's speed on it (30 urban, 35/40
        // rural) was read as a rural residential road and India's open-road 70 came out.
        for (kmh in listOf(30.0, 35.0, 40.0)) {
            val guessed = RouteGuidance.inferLimit("IN", kmh, onLink = false, densityUrban = false)!!
            assertEquals("guessed at $kmh", 30, guessed.value)
            assertTrue(guessed.inferred)
        }
        // A tertiary road read the same way: 50, never 70.
        assertEquals(50, RouteGuidance.inferLimit("IN", 50.0, onLink = false, densityUrban = false)!!.value)
        // The matched road's own class, rural by its speed: still the minor road's value.
        assertEquals(30, RouteGuidance.inferLimit("IN", RoadClass.RESIDENTIAL, 35.0, onLink = false)!!.value)
        assertEquals(40, RouteGuidance.inferLimit("IN", RoadClass.UNCLASSIFIED, 40.0, onLink = false)!!.value)
        assertEquals(50, RouteGuidance.inferLimit("IN", RoadClass.TERTIARY, 50.0, onLink = false)!!.value)
        // Built-up by Valhalla's road density: the city values.
        assertEquals(30, RouteGuidance.inferLimit("IN", RoadClass.UNCLASSIFIED, 40.0, onLink = false, urban = true)!!.value)
        assertEquals(50, RouteGuidance.inferLimit("IN", RoadClass.TERTIARY, 50.0, onLink = false, urban = true)!!.value)
        for (rc in listOf(RoadClass.RESIDENTIAL, RoadClass.UNCLASSIFIED, RoadClass.SERVICE, RoadClass.LIVING_STREET, RoadClass.TERTIARY)) {
            for (urban in listOf(true, false, null)) {
                for (kmh in listOf(20.0, 30.0, 40.0, 50.0, 60.0)) {
                    val v = RouteGuidance.inferLimit("IN", rc, kmh, onLink = false, urban = urban)?.value ?: continue
                    assertTrue("$rc urban=$urban $kmh: $v", v <= if (rc == RoadClass.TERTIARY) 50 else 40)
                }
            }
        }
        // A main road outside towns keeps the MoRTH 70; a highway through a town 60.
        assertEquals(70, RouteGuidance.inferLimit("IN", RoadClass.PRIMARY, 75.0, onLink = false)!!.value)
        assertEquals(60, RouteGuidance.inferLimit("IN", RoadClass.TRUNK, 90.0, onLink = false, urban = true)!!.value)
    }

    @Test
    fun builtUpIsEitherValhallasRoadDensityOrThePlaceGrid() {
        // Valhalla's own switch to its urban speeds: road density above 8.
        assertEquals(true, RoadContext.urbanByDensity(9))
        assertEquals(true, RoadContext.urbanByDensity(15))
        assertEquals(false, RoadContext.urbanByDensity(8))
        assertEquals(false, RoadContext.urbanByDensity(0))
        assertNull(RoadContext.urbanByDensity(null))
        assertNull(RoadContext.urbanByDensity(16))
        // Either source saying built-up is enough: a dense road network with few mapped shops
        // (an Indian suburb), or a village centre on a sparse network (a European village).
        assertEquals(true, RoadContext.builtUp(roads = true, places = false))
        assertEquals(true, RoadContext.builtUp(roads = false, places = true))
        assertEquals(true, RoadContext.builtUp(roads = null, places = true))
        assertEquals(false, RoadContext.builtUp(roads = false, places = false))
        assertEquals(false, RoadContext.builtUp(roads = null, places = false))
        assertNull(RoadContext.builtUp(null, null))
        // Outside India the known class and the built-up flag give the country's usual values.
        assertEquals(50, RouteGuidance.inferLimit("NL", RoadClass.RESIDENTIAL, 35.0, onLink = false, urban = true)!!.value)
        assertEquals(80, RouteGuidance.inferLimit("NL", RoadClass.RESIDENTIAL, 35.0, onLink = false, urban = false)!!.value)
        // Without a flag the speed decides, as before.
        assertEquals(RouteGuidance.inferLimit("NL", RoadClass.RESIDENTIAL, 35.0, onLink = false), RouteGuidance.inferLimit("NL", RoadClass.RESIDENTIAL, 35.0, onLink = false, urban = false))
    }

    @Test
    fun onARouteTheEstimateReadsTheRoadUnderTheCarFromTheTrace() {
        // The place grid knows shops only far away: "not built-up" where the car is.
        val sparse = org.orbitmaps.app.search.PlaceDensity.Builder().apply { add("shop", 77.3, 28.6) }.build()
        val g = RouteGuidance.build(route(), UnitSystem.METRIC, declaredCountry = "IN", density = sparse)
        val here = LngLat(4.905, 52.395)
        val ann = SegmentAnnotation(null, null, false, expectedKmh = 30.0)
        // No trace (an online route): the class is guessed from the speed; a slow street is 30.
        assertEquals(30, g.inferredLimit(ann, 2, here)!!.value)
        // The trace's residential street in a dense road network.
        val street = org.orbitmaps.app.lanes.RoadRun(0, 3, "residential", "road", density = 12)
        assertEquals(30, g.inferredLimit(ann, 2, here, street)!!.value)
        // An unclassified road, urban by Valhalla's density although the place grid says otherwise.
        assertEquals(30, g.inferredLimit(ann.copy(expectedKmh = 35.0), 2, here, street.copy(roadClass = "unclassified"))!!.value)
        // A tertiary road, rural by both: 50, not 70.
        assertEquals(50, g.inferredLimit(ann.copy(expectedKmh = 50.0), 2, here, street.copy(roadClass = "tertiary", density = 3))!!.value)
        // A tagged limit is never replaced.
        assertNull(g.inferredLimit(SegmentAnnotation(40, "km/h", false, 30.0), 2, here, street))
    }

    @Test
    fun infersLimitsPerCountry() {
        // Amsterdam: an untagged urban street → 50 km/h (NL built-up default).
        val nl = RouteGuidance.inferLimit("NL", 40.0, onLink = false, densityUrban = true)!!
        assertEquals(50, nl.value)
        assertEquals("km/h", nl.unit)
        assertTrue(nl.inferred)
        assertTrue(nl.confidence in 0.15..0.9)
        // NL motorway: 100 by day.
        assertEquals(100, RouteGuidance.inferLimit("NL", 100.0, false, false)!!.value)
        // UK: mph on the sign.
        val gb = RouteGuidance.inferLimit("GB", 40.0, false, true)!!
        assertEquals("mph", gb.unit)
        assertEquals(30, gb.value)
        // India (sparse data, low confidence rules) still gets a value, flagged inferred.
        val delhi = RouteGuidance.inferLimit("IN", 40.0, false, true)
        assertNotNull(delhi)
        assertTrue(delhi!!.confidence < nl.confidence)
        // Unknown country: the worldwide fallback is too unsure to show.
        assertNull(RouteGuidance.inferLimit("XX", 40.0, false, true))
    }

    // ---- Route model -----------------------------------------------------------

    private fun c(lat: Double, lon: Double) = GeographicCoordinate(lat, lon)

    private fun step(
        geometry: List<GeographicCoordinate>,
        distance: Double,
        type: ManeuverType,
        modifier: ManeuverModifier?,
        text: String,
        towards: String? = null,
        exit: String? = null,
        lanes: List<uniffi.ferrostar.LaneInfo> = emptyList(),
    ) = RouteStep(
        geometry = geometry,
        distance = distance,
        duration = distance / 20,
        roadName = null,
        exits = emptyList(),
        instruction = "",
        visualInstructions = listOf(
            VisualInstruction(
                primaryContent = VisualInstructionContent(text, type, modifier, null, lanes, listOfNotNull(exit)),
                secondaryContent = towards?.let { VisualInstructionContent(it, type, modifier, null, emptyList(), emptyList()) },
                subContent = null,
                triggerDistanceBeforeManeuver = 300.0,
            ),
        ),
        spokenInstructions = emptyList(),
        annotations = null,
        incidents = emptyList(),
        drivingSide = DrivingSide.RIGHT,
        roundaboutExitNumber = null,
    )

    /** A motorway north out of Amsterdam, a right exit towards Zaandam, then arrival on the right. */
    private fun route(): Route {
        val a = c(52.38, 4.90)
        val b = c(52.39, 4.90)
        val e = c(52.392, 4.903)
        val f = c(52.40, 4.91)
        val steps = listOf(
            step(listOf(a, b), 1110.0, ManeuverType.OFF_RAMP, ManeuverModifier.SLIGHT_RIGHT, "S118", towards = "Zaandam", exit = "1"),
            step(listOf(b, e), 300.0, ManeuverType.TURN, ManeuverModifier.RIGHT, "Kanaaldijk"),
            step(listOf(e, f), 1000.0, ManeuverType.ARRIVE, ManeuverModifier.RIGHT, "Kanaaldijk 12"),
        )
        return Route(listOf(a, b, e, f), BoundingBox(a, f), 2410.0, emptyList(), steps)
    }

    @Test
    fun buildsPhrasingFromTheBanners() {
        val g = RouteGuidance.build(route(), UnitSystem.METRIC)
        assertEquals(3, g.steps.size)
        assertEquals(ManeuverKind.OFF_RAMP, g.steps[0].maneuver.kind)
        assertEquals("NL", g.steps[0].country)
        assertEquals(GDrivingSide.RIGHT, g.steps[0].drivingSide)
        assertTrue(g.steps[1].onLink) // the step after the exit is on the slip road
        val first = g.instruction(0, 420.0, null, nextStepLength = 300.0)!!
        assertEquals("Exit 1", first.banner)
        assertTrue(first.spoken, first.spoken.startsWith("In 400 metres"))
        assertTrue(first.spoken, "Zaandam" in first.spoken)
        // The right turn follows 300 m after the exit: no "then" at exactly the window, one below it.
        assertFalse(g.instruction(0, 420.0, null, nextStepLength = 300.0)!!.spoken.contains("then", ignoreCase = true))
        assertTrue(g.instruction(0, 420.0, null, nextStepLength = 250.0)!!.spoken.contains("then", ignoreCase = true))
        val arrive = g.steps[2].maneuver
        assertEquals(ManeuverKind.ARRIVE, arrive.kind)
        assertEquals(1, arrive.arrivalSide)
    }

    @Test
    fun stepsTakeTheCountryOfTheInstalledRegionTheyLieIn() {
        fun region(id: String, bbox: List<Double>, country: String?) =
            org.orbitmaps.app.packs.RegionPack(id, id, bbox, listOf(bbox[0], bbox[1]), "1", emptyMap(), country)
        // A (made-up) left-hand pack around the route: its country rules every step inside it.
        val gb = RouteGuidance.build(route(), UnitSystem.METRIC, regions = listOf(region("test", listOf(4.8, 52.3, 5.0, 52.45), "GB")))
        assertEquals(listOf("GB", "GB", "GB"), gb.steps.map { it.country })
        // The banner's driving side still wins over the country's when the router gives one.
        assertEquals(GDrivingSide.RIGHT, gb.steps[0].drivingSide)
        // A region elsewhere, or one without a country, leaves the box table in charge.
        val elsewhere = RouteGuidance.build(
            route(),
            UnitSystem.METRIC,
            regions = listOf(region("delhi-ncr", listOf(76.8, 28.3, 77.6, 28.9), "IN"), region("old", listOf(4.8, 52.3, 5.0, 52.45), null)),
        )
        assertEquals(listOf("NL", "NL", "NL"), elsewhere.steps.map { it.country })
    }

    @Test
    fun maneuverPhraseIsNotTakenAsARoadName() {
        // Valhalla filled the fork's banner text with the maneuver phrase itself
        // ("Bear left") for an unnamed road. The card must read "Keep right" with
        // no "onto ...", not "Keep right onto Bear left.".
        val a = c(52.38, 4.90)
        val b = c(52.39, 4.90)
        val f = c(52.40, 4.91)
        val steps = listOf(
            step(listOf(a, b), 500.0, ManeuverType.FORK, ManeuverModifier.SLIGHT_RIGHT, "Bear left"),
            step(listOf(b, f), 500.0, ManeuverType.ARRIVE, ManeuverModifier.RIGHT, "Destination"),
        )
        val g = RouteGuidance.build(Route(listOf(a, b, f), BoundingBox(a, f), 1000.0, emptyList(), steps), UnitSystem.METRIC)
        assertEquals(ManeuverKind.KEEP, g.steps[0].maneuver.kind)
        assertNull(g.steps[0].maneuver.roadName)
        val instr = g.instruction(0, 300.0, null, null)!!
        assertEquals("Keep right", instr.banner)
        assertNull(instr.detail) // no "onto ..."
        assertFalse(instr.spoken, instr.spoken.contains("onto", ignoreCase = true))
    }

    @Test
    fun genuineRoadNameWithADirectionWordIsKept() {
        // A real road whose name contains a direction word is not a maneuver
        // phrase, so it stays as the road the driver turns onto.
        val a = c(52.38, 4.90)
        val b = c(52.39, 4.90)
        val f = c(52.40, 4.91)
        val steps = listOf(
            step(listOf(a, b), 500.0, ManeuverType.FORK, ManeuverModifier.SLIGHT_RIGHT, "Bear Left Road"),
            step(listOf(b, f), 500.0, ManeuverType.ARRIVE, ManeuverModifier.RIGHT, "Destination"),
        )
        val g = RouteGuidance.build(Route(listOf(a, b, f), BoundingBox(a, f), 1000.0, emptyList(), steps), UnitSystem.METRIC)
        assertEquals("Bear Left Road", g.steps[0].maneuver.roadName)
        val instr = g.instruction(0, 300.0, null, null)!!
        assertEquals("Keep right", instr.banner)
        assertEquals("onto Bear Left Road", instr.detail)
    }

    @Test
    fun fallsBackToTheNextStepsRoadWhenTheTextIsAPhrase() {
        // The phrase is dropped, but the following step names the road: use it.
        val a = c(52.38, 4.90)
        val b = c(52.39, 4.90)
        val f = c(52.40, 4.91)
        val next = step(listOf(b, f), 500.0, ManeuverType.ARRIVE, ManeuverModifier.RIGHT, "Destination").copy(roadName = "Kanaaldijk")
        val steps = listOf(
            step(listOf(a, b), 500.0, ManeuverType.FORK, ManeuverModifier.SLIGHT_RIGHT, "Keep right"),
            next,
        )
        val g = RouteGuidance.build(Route(listOf(a, b, f), BoundingBox(a, f), 1000.0, emptyList(), steps), UnitSystem.METRIC)
        assertEquals("Kanaaldijk", g.steps[0].maneuver.roadName)
        assertEquals("onto Kanaaldijk", g.instruction(0, 300.0, null, null)!!.detail)
    }

    @Test
    fun imperialPhrasing() {
        val us = RouteGuidance.build(route(), RouteGuidance.unitsFor(imperial = true, deviceCountry = "US"))
        assertTrue(us.instruction(1, 160.0, null, null)!!.spoken.contains("feet"))
        val uk = RouteGuidance.build(route(), RouteGuidance.unitsFor(imperial = true, deviceCountry = "GB"))
        assertTrue(uk.instruction(1, 160.0, null, null)!!.spoken.contains("yards"))
        assertEquals(UnitSystem.METRIC, RouteGuidance.unitsFor(imperial = false, deviceCountry = "US"))
    }

    @Test
    fun lanesFromTheBannerBecomeOneModel() {
        val g = RouteGuidance.build(route(), UnitSystem.METRIC)
        val strip = g.lanes(
            0,
            listOf(Lane(listOf("straight"), false, null), Lane(listOf("straight"), false, null), Lane(listOf("slight right"), true, "slight right")),
        )!!
        assertEquals(LaneSource.TAGGED, strip.source)
        assertEquals(listOf(2), strip.recommended)
        assertEquals(LaneState.NOT_VALID, strip.lanes[0].state)
        assertTrue(g.instruction(0, 400.0, strip, null)!!.spoken.contains("right lane"))
        // No banner lanes and no tag source: nothing is invented.
        assertNull(g.lanes(1, emptyList()))
    }

    @Test
    fun lanesAreInferredWhenATagSourceExists() {
        val tags = ApproachTags { i -> if (i == 1) mapOf("highway" to "primary", "lanes" to "3", "oneway" to "yes") else null }
        val g = RouteGuidance.build(route(), UnitSystem.METRIC, approachTags = tags)
        val strip = g.lanes(1, emptyList())!!
        assertEquals(LaneSource.INFERRED, strip.source)
        assertEquals(3, strip.size)
        assertEquals(listOf(2), strip.recommended) // right turn: the right edge lane only
    }

    @Test
    fun junctionViewForTheExit() {
        val g = RouteGuidance.build(route(), UnitSystem.METRIC)
        val view = g.steps[0].junction!!
        assertTrue(view.branchesInferred)
        assertEquals(1, view.schematic.branches.size)
        assertTrue(view.schematic.exitTurn.side > 0) // the exit leaves to the right of the approach
        assertNull(g.steps[1].junction) // plain turns get no junction view
    }

    @Test
    fun landmarksFromRoadFeatures() {
        // A fuel station on the approach, about 60 m before the right turn at the end of step 1.
        val fuel = RoadFeature("fuel", LngLat(4.9027, 52.3916), "Shell", "")
        val g = RouteGuidance.build(route(), UnitSystem.METRIC, features = listOf(fuel))
        assertNotNull(g.steps[1].maneuver.landmark)
        assertTrue(g.instruction(1, 200.0, null, null)!!.spoken.contains("fuel", ignoreCase = true))
    }

    @Test
    fun inferredLimitOnlyWhereNothingIsPosted() {
        val g = RouteGuidance.build(route(), UnitSystem.METRIC)
        val p = LngLat(4.90, 52.385)
        assertNull(g.inferredLimit(SegmentAnnotation.parse("""{"maxspeed":{"speed":100,"unit":"km/h"},"speed":27.0}"""), 0, p))
        assertNull(g.inferredLimit(SegmentAnnotation.parse("""{"maxspeed":{"none":true},"speed":36.0}"""), 0, p))
        val inferred = g.inferredLimit(SegmentAnnotation.parse("""{"maxspeed":{"unknown":true},"speed":28.0}"""), 0, p)!!
        assertEquals(100, inferred.value) // ~100 km/h expected → motorway → NL default 100
        assertTrue(inferred.inferred)
    }

    @Test
    fun thenFollowsTheTravelModesWindow() {
        // The turn comes 300 m after the exit, 25 m in the second case.
        val walk = RouteGuidance.build(route(), UnitSystem.METRIC, thenWindowM = org.orbitmaps.app.nav.TravelMode.WALK.thenWindowM)
        assertNull("no then-maneuver 250 m ahead on foot", walk.thenFor(0, 250.0))
        assertNotNull(walk.thenFor(0, 25.0))
        assertFalse(walk.instruction(0, 420.0, null, nextStepLength = 250.0)!!.spoken.contains("then", ignoreCase = true))
        // By car the window stays 300 m.
        val drive = RouteGuidance.build(route(), UnitSystem.METRIC, thenWindowM = org.orbitmaps.app.nav.TravelMode.DRIVE.thenWindowM)
        assertNotNull(drive.thenFor(0, 250.0))
        assertNotNull(RouteGuidance.build(route(), UnitSystem.METRIC).thenFor(0, 250.0))
    }
}
