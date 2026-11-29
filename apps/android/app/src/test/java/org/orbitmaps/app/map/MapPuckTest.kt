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
