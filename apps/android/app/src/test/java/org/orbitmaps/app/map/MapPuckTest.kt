package org.orbitmaps.app.map

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.orbitmaps.app.geo.LngLat
import org.orbitmaps.app.geo.pointAlong
import org.orbitmaps.app.nav.FollowCamera
import org.orbitmaps.app.nav.HudState
import org.orbitmaps.app.nav.Maneuver
import org.orbitmaps.app.nav.Puck
import org.orbitmaps.app.nav.PuckLook
import org.orbitmaps.app.nav.RouteInfo
import org.orbitmaps.app.nav.TravelMode
import uniffi.ferrostar.BoundingBox
import uniffi.ferrostar.DrivingSide
import uniffi.ferrostar.GeographicCoordinate
import uniffi.ferrostar.Route
import uniffi.ferrostar.RouteStep
import java.io.File

class MapPuckTest {
    private val a = GeographicCoordinate(52.0, 4.9)
    private val b = GeographicCoordinate(52.018, 4.9)

    private val info = RouteInfo(
        Route(
            geometry = listOf(a, b),
            bbox = BoundingBox(a, b),
            distance = 2_000.0,
            waypoints = emptyList(),
            steps = listOf(
                RouteStep(
                    geometry = listOf(a, b),
                    distance = 2_000.0,
                    duration = 200.0,
                    roadName = null,
                    exits = emptyList(),
                    instruction = "",
                    visualInstructions = emptyList(),
                    spokenInstructions = emptyList(),
                    annotations = null,
                    incidents = emptyList(),
                    drivingSide = DrivingSide.RIGHT,
                    roundaboutExitNumber = null,
                ),
            ),
        ),
        0,
    )

    private fun hud(
        travelled: Double,
        onRouteLine: Boolean = true,
        heading: Double? = 0.0,
        estimated: Boolean = false,
        position: LngLat? = null,
    ) = HudState(
        maneuver = Maneuver("arrive"),
        distanceToNext = 2_000 - travelled,
        verb = "Arrive",
        target = "",
        lanes = emptyList(),
        then = null,
        road = "",
        remainingM = 2_000 - travelled,
        remainingS = 100.0,
        travelled = travelled,
        routeLength = info.lineLength,
        speedLimit = null,
        position = position ?: pointAlong(info.line, info.cum, travelled).first,
        offRoute = !onRouteLine,
        estimated = estimated,
        heading = heading,
        onRouteLine = onRouteLine,
    )

    @Test
    fun sitsWhereTheHudPuckWouldAndPointsTheSameWay() {
        for (h in listOf(hud(500.0), hud(500.0, onRouteLine = false, heading = 95.0, position = LngLat(4.902, 52.0045)))) {
            val follow = FollowCamera().next(info, h, 10.0, TravelMode.DRIVE)!!
            val puck = MapPuck.navigating(info, h, 10.0)
            assertEquals(follow.pose.center, puck.position)
            assertEquals(follow.puckBearing, puck.bearing!!, 1e-9)
            assertFalse(puck.dimmed)
        }
    }

    @Test
    fun dimmedWhileEstimatedAndADotWithoutAHeading() {
        val estimated = MapPuck.navigating(info, hud(800.0, estimated = true), 12.0)
        assertTrue(estimated.dimmed)
        assertEquals(PuckLook.of(hud(800.0, estimated = true)).dimmed, estimated.dimmed)
        val noHeading = MapPuck.navigating(info, hud(800.0, heading = null), 12.0)
        assertNull(noHeading.bearing)
        assertFalse(noHeading.dimmed)
    }

    @Test
    fun followingShowsTheFocalCarAndHidesTheMapPuck() {
        // Navigating while the camera follows: the focal-point car marks the position, so the
        // map puck is withheld. The focal car itself is the Compose overlay, always on top.
        val puck = MapPuck.decide(
            navActive = true, following = true, arrived = false,
            route = info, hud = hud(500.0), speedMps = 10.0,
            browsePosition = LngLat(4.9, 52.0), browseCourse = 10.0,
        )
        assertNull(puck)
    }

    @Test
    fun lookingAroundHandsOverToTheMapPuckWithNoGap() {
        // The user panned or rotated away (follow dropped) or opened the overview: the map puck
        // takes over at exactly where the focal car was, pointing the same way. Never null here,
        // so a hand-rotation never leaves the position unmarked.
        val h = hud(500.0)
        val puck = MapPuck.decide(
            navActive = true, following = false, arrived = false,
            route = info, hud = h, speedMps = 10.0,
            browsePosition = null, browseCourse = null,
        )
        assertEquals(MapPuck.navigating(info, h, 10.0), puck)
    }

    @Test
    fun theFreeLookPuckIsACarOnlyForADriveCarWithTheSettingOn() {
        val h = hud(500.0)
        val decide = { car: Boolean ->
            MapPuck.decide(
                navActive = true, following = false, arrived = false,
                route = info, hud = h, speedMps = 10.0,
                browsePosition = null, browseCourse = null, car = car,
            )!!
        }
        // Drive mode with the 3D-car setting on: the flat car, same position and bearing as the arrow.
        assertTrue(MapPuck.wantsCar(car3d = true, puck = Puck.CAR))
        assertTrue(decide(true).car)
        assertEquals(decide(false).position, decide(true).position)
        assertEquals(decide(false).bearing, decide(true).bearing)
        // Setting off, or a walk/cycle/two-wheeler puck: the blue arrow stays.
        assertFalse(MapPuck.wantsCar(car3d = false, puck = Puck.CAR))
        assertFalse(MapPuck.wantsCar(car3d = true, puck = Puck.ARROW))
        assertFalse(decide(false).car)
        for (mode in TravelMode.entries) assertEquals(mode == TravelMode.DRIVE, MapPuck.wantsCar(true, mode.puck))
        // No trusted heading: the honest dot, never a car pointing nowhere.
        assertFalse(MapPuck.navigating(info, hud(800.0, heading = null), 12.0, car = true).car)
        // Browsing never gets the car.
        assertFalse(MapPuck.browsing(LngLat(4.9, 52.0), 90.0).car)
    }

    @Test
    fun theStyleDrawsTheCarForACarPuckAndTheArrowOrDotOtherwise() {
        val candidates = listOf(File("src/main/assets/styles/orbit-night.json"), File("app/src/main/assets/styles/orbit-night.json"))
        val style = JSONObject(OrbitStyle.build(JSONObject(candidates.first { it.isFile }.readText()), MapTheme.NIGHT, null, OrbitStyle.BUNDLED_GLYPHS))
        val layers = style.getJSONArray("layers")
        val puck = (0 until layers.length()).map { layers.getJSONObject(it) }.first { it.getString("id") == OrbitStyle.PUCK }
        val image = puck.getJSONObject("layout").getJSONArray("icon-image").toString()
        assertTrue(image.contains(OrbitStyle.PUCK_CAR))
        assertTrue(image.contains(OrbitStyle.PUCK_ARROW))
        assertTrue(image.contains(OrbitStyle.PUCK_DOT))
        // The car is chosen by the feature's kind and still needs a bearing; the arrow is the fallback.
        assertTrue(image.indexOf(OrbitStyle.PUCK_CAR) < image.indexOf(OrbitStyle.PUCK_ARROW))
        val car = JSONObject(MapController.pointFeature(LngLat(4.9, 52.0), 10.0, OrbitStyle.PUCK_KIND_CAR)).getJSONObject("properties")
        assertEquals(OrbitStyle.PUCK_KIND_CAR, car.getString(OrbitStyle.PUCK_KIND))
    }

    @Test
    fun browsingAndAfterArrivalShowTheMapPuck() {
        val fix = LngLat(4.9, 52.0)
        // Not navigating: the GPS fix, pointing where it moves.
        assertEquals(
            MapPuck.browsing(fix, 90.0),
            MapPuck.decide(
                navActive = false, following = true, arrived = false,
                route = null, hud = null, speedMps = 0.0,
                browsePosition = fix, browseCourse = 90.0,
            ),
        )
        // Arrived: the follow car is gone, so the map puck marks the position again even while
        // the camera still nominally follows.
        assertEquals(
            MapPuck.browsing(fix, null),
            MapPuck.decide(
                navActive = true, following = true, arrived = true,
                route = info, hud = hud(2_000.0), speedMps = 0.0,
                browsePosition = fix, browseCourse = null,
            ),
        )
        // No fix yet and no focal car: nothing to draw, but never a stale puck.
        assertNull(
            MapPuck.decide(
                navActive = false, following = false, arrived = false,
                route = null, hud = null, speedMps = 0.0,
                browsePosition = null, browseCourse = null,
            ),
        )
    }

    @Test
    fun theMapPuckDrawsAboveTheThreeDBuildingsUprightAtAnyPitch() {
        val candidates = listOf(File("src/main/assets/styles/orbit-night.json"), File("app/src/main/assets/styles/orbit-night.json"))
        val style = JSONObject(OrbitStyle.build(JSONObject(candidates.first { it.isFile }.readText()), MapTheme.NIGHT, null, OrbitStyle.BUNDLED_GLYPHS))
        val layers = style.getJSONArray("layers")
        val ids = (0 until layers.length()).map { layers.getJSONObject(it).getString("id") }
        // The puck is stacked above the extruded buildings, so a tilted view never buries it.
        assertTrue("building-3d" in ids)
        assertTrue(ids.indexOf(OrbitStyle.PUCK) > ids.indexOf("building-3d"))
        // It turns with the map (points along the road through a full rotation) but stands upright
        // to the viewport, so pitch never foreshortens it to nothing or hides it behind a building.
        val puck = (0 until layers.length()).map { layers.getJSONObject(it) }.first { it.getString("id") == OrbitStyle.PUCK }
        val layout = puck.getJSONObject("layout")
        assertEquals("map", layout.getString("icon-rotation-alignment"))
        assertEquals("viewport", layout.getString("icon-pitch-alignment"))
    }

    @Test
    fun theFeatureCarriesTheEstimatedFlagAndTheStyleDimsIt() {
        val dimmed = JSONObject(MapController.pointFeature(LngLat(4.9, 52.0), 10.0, estimated = true)).getJSONObject("properties")
        assertTrue(dimmed.getBoolean(OrbitStyle.ESTIMATED))
        val plain = JSONObject(MapController.pointFeature(LngLat(4.9, 52.0), null)).getJSONObject("properties")
        assertFalse(plain.has(OrbitStyle.ESTIMATED))

        val candidates = listOf(File("src/main/assets/styles/orbit-night.json"), File("app/src/main/assets/styles/orbit-night.json"))
        val style = JSONObject(OrbitStyle.build(JSONObject(candidates.first { it.isFile }.readText()), MapTheme.NIGHT, null, OrbitStyle.BUNDLED_GLYPHS))
        val layers = style.getJSONArray("layers")
        val puck = (0 until layers.length()).map { layers.getJSONObject(it) }.first { it.getString("id") == OrbitStyle.PUCK }
        val opacity = puck.getJSONObject("paint").getJSONArray("icon-opacity")
        assertEquals("""["case",["==",["get","estimated"],true],${PuckLook.DIMMED_ALPHA},1]""".replace(" ", ""), opacity.toString().replace(" ", ""))
    }
}
