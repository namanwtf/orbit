package org.orbitmaps.guidance

import org.orbitmaps.guidance.lanes.LaneGuidance
import org.orbitmaps.guidance.lanes.LaneQuery
import org.orbitmaps.guidance.phrasing.DistanceUnit
import org.orbitmaps.guidance.phrasing.Distances
import org.orbitmaps.guidance.phrasing.EnglishPhrasebook
import org.orbitmaps.guidance.phrasing.FeatureLandmarks
import org.orbitmaps.guidance.phrasing.InstructionBuilder
import org.orbitmaps.guidance.phrasing.Landmark
import org.orbitmaps.guidance.phrasing.LandmarkCandidate
import org.orbitmaps.guidance.phrasing.LandmarkKind
import org.orbitmaps.guidance.phrasing.LandmarkPicker
import org.orbitmaps.guidance.phrasing.LandmarkRelation
import org.orbitmaps.guidance.phrasing.Maneuver
import org.orbitmaps.guidance.phrasing.ManeuverKind
import org.orbitmaps.guidance.phrasing.PhraseKey
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PhrasingTest {
    private val metric = InstructionBuilder(UnitSystem.METRIC)
    private val us = InstructionBuilder(UnitSystem.IMPERIAL_US)
    private val uk = InstructionBuilder(UnitSystem.IMPERIAL_UK)

    @Test
    fun spokenDistancesRoundForTheEar() {
        assertEquals("50 metres", metric.spokenDistance(46.0))
        assertEquals("300 metres", metric.spokenDistance(287.0))
        assertEquals("800 metres", metric.spokenDistance(830.0))
        assertEquals("1 kilometre", metric.spokenDistance(960.0))
        assertEquals("1 kilometre", metric.spokenDistance(1240.0))
        assertEquals("1.5 kilometres", metric.spokenDistance(1300.0))
        assertEquals("12 kilometres", metric.spokenDistance(12_400.0))

        assertEquals("300 feet", us.spokenDistance(100.0))
        assertEquals("a quarter mile", us.spokenDistance(400.0))
        assertEquals("half a mile", us.spokenDistance(800.0))
        assertEquals("three quarters of a mile", us.spokenDistance(1200.0))
        assertEquals("1 mile", us.spokenDistance(1609.0))
        assertEquals("3 miles", us.spokenDistance(5000.0))

        assertEquals("200 yards", uk.spokenDistance(200.0))
        assertEquals("half a mile", uk.spokenDistance(800.0))
    }

    @Test
    fun displayedDistancesAreFiner() {
        assertEquals("1.2 km", metric.displayDistance(1234.0))
        assertEquals("350 m", metric.displayDistance(340.0))
        assertEquals("30 m", metric.displayDistance(27.0))
        assertEquals("150 ft", us.displayDistance(50.0))
        assertEquals("0.3 mi", us.displayDistance(500.0))
        assertEquals("1 mi", uk.displayDistance(1609.0))
        assertEquals("90 yd", uk.displayDistance(80.0))
        assertEquals(DistanceUnit.KILOMETRE, Distances.display(25_000.0, UnitSystem.METRIC).unit)
    }

    @Test
    fun turnsAndRoads() {
        val m = Maneuver(ManeuverKind.TURN, TurnDirection.RIGHT, roadName = "Damrak")
        val i = metric.build(m, 290.0)
        assertEquals("Turn right", i.banner)
        assertEquals("onto Damrak", i.detail)
        assertEquals("In 300 metres, turn right onto Damrak", i.spoken)
        assertEquals("Turn right onto Damrak", metric.spoken(m, 10.0))
        assertEquals("Bear left", metric.banner(m.copy(direction = TurnDirection.SLIGHT_LEFT)))
        assertEquals("Turn sharp right", metric.banner(m.copy(direction = TurnDirection.SHARP_RIGHT)))
        assertEquals("In 100 metres, make a U-turn", metric.spoken(Maneuver(ManeuverKind.UTURN), 100.0))
        val both = Maneuver(ManeuverKind.TURN, TurnDirection.LEFT, roadName = "Ring West", roadRef = "A10", towards = "Zaandam")
        assertEquals("onto Ring West (A10) towards Zaandam", metric.detail(both))
        assertEquals("Turn left onto Ring West towards Zaandam", metric.spoken(both))
        assertEquals("onto A10", metric.detail(Maneuver(ManeuverKind.TURN, TurnDirection.LEFT, roadRef = "A10")))
    }

    @Test
    fun motorwayExitsAndForks() {
        val exit = Maneuver(ManeuverKind.OFF_RAMP, TurnDirection.SLIGHT_RIGHT, exitNumber = "12", towards = "Utrecht")
        assertEquals("Exit 12", metric.banner(exit))
        assertEquals("towards Utrecht", metric.detail(exit))
        assertEquals("In 1 kilometre, take exit 12 towards Utrecht", metric.spoken(exit, 1000.0))
        assertEquals("Take the exit on the right", metric.banner(exit.copy(exitNumber = null)))
        assertEquals(
            "In half a mile, keep left towards I-95 North",
            us.spoken(Maneuver(ManeuverKind.KEEP, TurnDirection.SLIGHT_LEFT, towards = "I-95 North"), 800.0),
        )
        assertEquals("Keep straight", metric.banner(Maneuver(ManeuverKind.KEEP, TurnDirection.STRAIGHT)))
        assertEquals("Merge left", metric.banner(Maneuver(ManeuverKind.MERGE, TurnDirection.SLIGHT_LEFT)))
    }

    @Test
    fun roundabouts() {
        val r = Maneuver(ManeuverKind.ROUNDABOUT, TurnDirection.RIGHT, roadName = "Janpath", roundaboutExit = 3)
        assertEquals("At the roundabout, take the third exit onto Janpath", metric.spoken(r))
        assertEquals("In 400 metres, at the roundabout, take the third exit onto Janpath", metric.spoken(r, 400.0))
        assertEquals("Enter the roundabout", metric.banner(r.copy(roundaboutExit = null)))
        assertEquals("Exit the roundabout", metric.banner(Maneuver(ManeuverKind.ROUNDABOUT_EXIT)))
        assertEquals("12th", EnglishPhrasebook.ordinal(12))
        assertEquals("21st", EnglishPhrasebook.ordinal(21))
    }

    @Test
    fun arrival() {
        val a = Maneuver(ManeuverKind.ARRIVE, arrivalSide = 1)
        assertEquals("In 100 metres, your destination is on the right", metric.spoken(a, 100.0))
        assertEquals("You have arrived. Your destination is on the right", metric.spoken(a))
        assertEquals("You have arrived", metric.spoken(Maneuver(ManeuverKind.ARRIVE)))
        assertEquals("In 500 feet, your destination is ahead", us.spoken(Maneuver(ManeuverKind.ARRIVE), 150.0))
    }

    @Test
    fun landmarksThenAndLanes() {
        val m = Maneuver(
            ManeuverKind.TURN, TurnDirection.LEFT, roadName = "MG Road",
            landmark = Landmark(LandmarkKind.FUEL, LandmarkRelation.AFTER),
        )
        assertEquals("In 200 metres, turn left onto MG Road after the fuel station", metric.spoken(m, 200.0))
        assertEquals(
            "Turn left onto MG Road at the traffic lights",
            metric.spoken(m.copy(landmark = Landmark(LandmarkKind.TRAFFIC_SIGNALS, LandmarkRelation.AT))),
        )
        assertEquals("after the Shell fuel station", metric.landmark(Landmark(LandmarkKind.FUEL, LandmarkRelation.AFTER, "Shell")))
        assertEquals(
            "after the fuel station",
            metric.landmark(Landmark(LandmarkKind.FUEL, LandmarkRelation.AFTER, "Indian Oil Corporation Retail Outlet")),
        )
        assertEquals("before Central Mall", metric.landmark(Landmark(LandmarkKind.NAMED_PLACE, LandmarkRelation.BEFORE, "Central Mall")))

        val then = Maneuver(ManeuverKind.KEEP, TurnDirection.SLIGHT_RIGHT)
        assertEquals("Turn left onto MG Road. Then keep right", metric.spoken(m.copy(landmark = null), then = then))

        val strip = LaneGuidance.infer(
            LaneQuery(mapOf("highway" to "motorway", "lanes" to "4", "turn:lanes" to "through|through|slight_right|slight_right"), TurnDirection.SLIGHT_RIGHT, DrivingSide.RIGHT),
        )!!
        val exit = Maneuver(ManeuverKind.OFF_RAMP, TurnDirection.SLIGHT_RIGHT, towards = "Schiphol", lanes = strip)
        assertEquals("In 500 metres, take the exit on the right towards Schiphol. Use the two right lanes", metric.spoken(exit, 520.0))
        assertEquals("In 500 metres, take the exit on the right towards Schiphol", metric.spoken(exit, 520.0, includeLanes = false))
    }

    @Test
    fun lanePhrases() {
        fun phrase(turnLanes: String, m: TurnDirection) = metric.lanes(
            LaneGuidance.infer(LaneQuery(mapOf("oneway" to "yes", "turn:lanes" to turnLanes), m, DrivingSide.LEFT))!!,
        )
        assertEquals("Use the left lane", phrase("left|through|through", TurnDirection.LEFT))
        assertEquals("Use the middle lane", phrase("left|through|right", TurnDirection.STRAIGHT))
        assertEquals("Use the two middle lanes", phrase("left|through|through|right", TurnDirection.STRAIGHT))
        assertNull(phrase("through|through", TurnDirection.STRAIGHT)) // every lane works
        // Low-confidence inferred strips are drawn but not spoken.
        val inferred = LaneGuidance.infer(LaneQuery(mapOf("oneway" to "yes", "lanes" to "3"), TurnDirection.RIGHT, DrivingSide.RIGHT))!!
        assertNull(metric.lanes(inferred))
        assertEquals("Use the right lane", InstructionBuilder(UnitSystem.METRIC, laneConfidence = 0.3).lanes(inferred))
    }

    @Test
    fun osrmTypesMapToKinds() {
        assertEquals(ManeuverKind.TURN, ManeuverKind.fromOsrm("turn", "left"))
        assertEquals(ManeuverKind.UTURN, ManeuverKind.fromOsrm("turn", "uturn"))
        assertEquals(ManeuverKind.CONTINUE, ManeuverKind.fromOsrm("turn", "straight"))
        assertEquals(ManeuverKind.KEEP, ManeuverKind.fromOsrm("continue", "slight left"))
        assertEquals(ManeuverKind.KEEP, ManeuverKind.fromOsrm("fork", "slight right"))
        assertEquals(ManeuverKind.OFF_RAMP, ManeuverKind.fromOsrm("off ramp", "slight right"))
        assertEquals(ManeuverKind.ROUNDABOUT, ManeuverKind.fromOsrm("rotary", "right"))
        assertEquals(ManeuverKind.ROUNDABOUT_EXIT, ManeuverKind.fromOsrm("exit roundabout"))
        assertEquals(ManeuverKind.ARRIVE, ManeuverKind.fromOsrm("arrive"))
        assertEquals(ManeuverKind.CONTINUE, ManeuverKind.fromOsrm("new name"))
        val m = Maneuver.fromOsrm("end of road", "left", roadName = "", roadRef = "NH 48")
        assertEquals("At the end of the road, turn left onto NH 48", metric.spoken(m))
        assertEquals(TurnDirection.SLIGHT_LEFT, TurnDirection.parse("slight_left"))
        assertEquals(TurnDirection.SHARP_RIGHT, TurnDirection.fromAngle(140.0))
        assertEquals(TurnDirection.SLIGHT_LEFT, TurnDirection.fromAngle(-30.0))
    }

    @Test
    fun everyTemplateExistsAndUsesKnownPlaceholders() {
        val known = setOf("side", "road", "towards", "exit", "ordinal", "distance", "instruction", "landmark", "thing", "name", "count", "lanes", "kind")
        for (k in PhraseKey.entries) {
            val t = EnglishPhrasebook.template(k)
            assertTrue(t.isNotBlank(), "$k is empty")
            val used = Regex("""\{(\w+)}""").findAll(t).map { it.groupValues[1] }.toSet()
            assertTrue(known.containsAll(used), "$k uses ${used - known}")
        }
    }

    // ---- landmarks from POIs ----

    private val origin = LngLat(77.2090, 28.6139)
    private fun at(x: Double, y: Double = 0.0) = LocalProjection(origin).toLngLat(Point(x, y))
    private val route = listOf(at(0.0), at(400.0), at(1000.0)) // straight east, 1 km
    private val maneuverAt = 500.0

    @Test
    fun picksTheFuelStationJustBeforeTheTurn() {
        val fuel = LandmarkCandidate(LandmarkKind.FUEL, at(440.0, -15.0), "Shell")
        val l = LandmarkPicker.pick(route, maneuverAt, listOf(fuel), turnSide = 1)
        assertEquals(Landmark(LandmarkKind.FUEL, LandmarkRelation.AFTER, "Shell"), l)
    }

    @Test
    fun ambiguousOrFarLandmarksAreSkipped() {
        val two = listOf(LandmarkCandidate(LandmarkKind.FUEL, at(300.0, 10.0)), LandmarkCandidate(LandmarkKind.FUEL, at(440.0, 10.0)))
        assertNull(LandmarkPicker.pick(route, maneuverAt, two))
        assertNull(LandmarkPicker.pick(route, maneuverAt, listOf(LandmarkCandidate(LandmarkKind.FUEL, at(440.0, 80.0)))))
        assertNull(LandmarkPicker.pick(route, maneuverAt, listOf(LandmarkCandidate(LandmarkKind.FUEL, at(495.0, 5.0))))) // too close
        assertNull(LandmarkPicker.pick(route, maneuverAt, listOf(LandmarkCandidate(LandmarkKind.NAMED_PLACE, at(440.0, 5.0)))))
    }

    @Test
    fun trafficLightsAtTheJunctionWin() {
        val c = listOf(
            LandmarkCandidate(LandmarkKind.PARKING, at(450.0, 10.0)),
            LandmarkCandidate(LandmarkKind.TRAFFIC_SIGNALS, at(498.0, 3.0)),
        )
        assertEquals(Landmark(LandmarkKind.TRAFFIC_SIGNALS, LandmarkRelation.AT), LandmarkPicker.pick(route, maneuverAt, c))
        assertEquals(
            Landmark(LandmarkKind.BRIDGE, LandmarkRelation.BEFORE),
            LandmarkPicker.pick(route, maneuverAt, listOf(LandmarkCandidate(LandmarkKind.BRIDGE, at(560.0)))),
        )
    }

    @Test
    fun featurePackRowsBecomeLandmarks() {
        val rows: List<List<Any?>> = listOf(
            listOf("camera", at(450.0).lon, at(450.0).lat, null, null),
            listOf("fuel", at(430.0, 12.0).lon, at(430.0, 12.0).lat, "HP", null),
        )
        val l = FeatureLandmarks(rows).landmarkFor(route, maneuverAt, turnSide = -1)
        assertEquals(Landmark(LandmarkKind.FUEL, LandmarkRelation.AFTER, "HP"), l)
        assertNull(LandmarkKind.fromFeatureKind("camera"))
        assertNull(LandmarkKind.fromFeatureKind("exit"))
    }

    @Test
    fun countriesKnowTheirSideAndUnits() {
        assertEquals(DrivingSide.LEFT, Countries.drivingSide("IN"))
        assertEquals(DrivingSide.LEFT, Countries.drivingSide("gb-wls"))
        assertEquals(DrivingSide.RIGHT, Countries.drivingSide("NL"))
        assertEquals(DrivingSide.RIGHT, Countries.drivingSide("??"))
        assertEquals(UnitSystem.IMPERIAL_UK, Countries.unitSystem("GB"))
        assertEquals(UnitSystem.IMPERIAL_US, Countries.unitSystem("US"))
        assertEquals(UnitSystem.METRIC, Countries.unitSystem("KE"))
        assertEquals(SpeedUnit.MPH, Countries.speedUnit("US-CA"))
        assertEquals(SpeedUnit.KMH, Countries.speedUnit("CA"))
    }
}
