package org.orbitmaps.app.nav

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.orbitmaps.app.format.UnitSystem
import uniffi.ferrostar.BoundingBox
import uniffi.ferrostar.DrivingSide
import uniffi.ferrostar.GeographicCoordinate
import uniffi.ferrostar.ManeuverModifier
import uniffi.ferrostar.ManeuverType
import uniffi.ferrostar.Route
import uniffi.ferrostar.RouteStep
import uniffi.ferrostar.VisualInstructionContent

class NavModelTest {
    private fun step(from: GeographicCoordinate, to: GeographicCoordinate, distance: Double, duration: Double, annotations: List<String>?, road: String? = null) =
        RouteStep(
            geometry = listOf(from, to),
            distance = distance,
            duration = duration,
            roadName = road,
            exits = emptyList(),
            instruction = "",
            visualInstructions = emptyList(),
            spokenInstructions = emptyList(),
            annotations = annotations,
            incidents = emptyList(),
            drivingSide = DrivingSide.RIGHT,
            roundaboutExitNumber = null,
        )

    private fun ann(kmh: Int?, mps: Double, d: Double, unit: String = "km/h") =
        JSONObject().apply {
            if (kmh != null) put("maxspeed", JSONObject().put("speed", kmh).put("unit", unit)) else put("maxspeed", JSONObject().put("unknown", true))
            put("speed", mps)
            put("distance", d)
            put("duration", d / mps)
        }.toString()

    // A straight 2 km road north from Amsterdam Centraal-ish coordinates.
    private val a = GeographicCoordinate(52.0, 4.9)
    private val b = GeographicCoordinate(52.009, 4.9)
    private val c = GeographicCoordinate(52.018, 4.9)

    private fun route(): Route = Route(
        geometry = listOf(a, b, c),
        bbox = BoundingBox(GeographicCoordinate(52.0, 4.9), GeographicCoordinate(52.018, 4.9)),
        distance = 2000.0,
        waypoints = emptyList(),
        steps = listOf(
            step(a, b, 1000.0, 72.0, listOf(ann(100, 27.0, 500.0), ann(100, 27.0, 500.0)), road = "A10"),
            step(b, c, 1000.0, 180.0, listOf(ann(null, 5.0, 600.0), ann(30, 8.0, 400.0)), road = "Damrak"),
        ),
    )

    @Test
    fun speedRunsMergeByColorAndCoverTheRoute() {
        val info = RouteInfo(route(), 0)
        val runs = info.runs
        assertEquals(SpeedRun.FAST, runs.first().color)
        assertEquals(0.0, runs.first().start, 1e-6)
        assertEquals(1000.0, runs.first().end, 1e-6)
        assertEquals(SpeedRun.CRAWL, runs[1].color) // 5 m/s = 18 km/h, no posted limit
        assertEquals(2000.0, runs.last().end, 1e-6)
        assertEquals(252.0, info.duration, 1e-6)
        assertEquals("A10, Damrak", info.via)
    }

    @Test
    fun mphLimitsCountAsKmh() {
        assertEquals(64.37, RouteInfo.expectedKmh(JSONObject(ann(40, 10.0, 100.0, unit = "mph"))), 0.01)
    }

    @Test
    fun routeTags() {
        val fast = RouteInfo(route(), 0)
        val slow = RouteInfo(route().copy(steps = route().steps.map { it.copy(duration = it.duration * 2) }, distance = 1900.0), 1)
        val tags = RouteInfo.tags(listOf(fast, slow))
        assertEquals(listOf("Recommended", "Fastest"), tags[0])
        assertEquals(listOf("Shortest"), tags[1])
        assertEquals(listOf(emptyList<String>()), RouteInfo.tags(listOf(fast)))
    }

    @Test
    fun speedLimitFromAnnotation() {
        assertEquals(SpeedLimit(50, "km/h"), HudState.speedLimit("""{"maxspeed":{"speed":50,"unit":"km/h"},"speed":12}"""))
        assertEquals(SpeedLimit(65, "mph"), HudState.speedLimit("""{"maxspeed":{"speed":65,"unit":"mph"}}"""))
        assertNull(HudState.speedLimit("""{"maxspeed":{"unknown":true}}"""))
        assertNull(HudState.speedLimit("""{"maxspeed":{"none":true}}"""))
        assertNull(HudState.speedLimit(null))
        assertNull(HudState.speedLimit("not json"))
    }

    @Test
    fun cameraLooksAheadAndTiltsNearTurns() {
        val info = RouteInfo(route(), 0)
        val cruising = CameraModel.target(info, 500.0, 25.0, 800.0)
        assertEquals(0.0, cruising.bearing, 0.5) // due north
        assertEquals(45.0, cruising.pitch, 1e-9)
        assertTrue(cruising.zoom < 16.5)
        val crawl = CameraModel.target(info, 500.0, 2.0, 800.0)
        assertEquals(18.0, crawl.zoom, 1e-9)
        val turning = CameraModel.target(info, 900.0, 10.0, 0.0)
        assertEquals(60.0, turning.pitch, 1e-9)
        assertEquals(CameraModel.zoomFor(10.0) + 0.7, turning.zoom, 1e-9)
    }

    @Test
    fun maneuverVerbs() {
        assertEquals("Turn right", Maneuver("turn", "right").verb())
        assertEquals("Keep left", Maneuver("fork", "slight left").verb())
        assertEquals("Exit right", Maneuver("off ramp", "slight right").verb())
        assertEquals("Take the 2nd exit", Maneuver("roundabout", "right", exit = 2).verb())
        assertEquals("Enter the roundabout", Maneuver("rotary", "left").verb())
        assertEquals("Make a U-turn", Maneuver("turn", "uturn").verb())
        assertEquals("Bear left", Maneuver("turn", "slight left").verb())
        assertEquals("Make a U-turn", Maneuver("continue", "uturn").verb())
        assertEquals("Make a U-turn", Maneuver("new name", "uturn").verb())
        assertEquals("Keep right", Maneuver("continue", "slight right").verb())
        assertEquals("Turn left", Maneuver("continue", "left").verb())
        assertEquals("Turn right", Maneuver("new name", "right").verb())
        assertEquals("Sharp left", Maneuver("continue", "sharp left").verb())
        assertEquals("Continue", Maneuver("continue", "straight").verb())
        assertEquals("Continue", Maneuver("continue").verb())
        assertEquals("towards Utrecht", Maneuver("off ramp", "right").target("Utrecht", null))
        assertEquals("onto Damrak", Maneuver("turn", "left").target("Damrak", null))
        assertEquals("Rijksmuseum", Maneuver("arrive").target("ignored", "Rijksmuseum"))
    }

    @Test
    fun mapsFerrostarManeuversAndDrivingSide() {
        val content = VisualInstructionContent("Ring Road", ManeuverType.ROUNDABOUT, ManeuverModifier.SLIGHT_LEFT, null, null, listOf("3"))
        val m = Maneuver.from(content, DrivingSide.LEFT)
        assertEquals("roundabout", m.type)
        assertEquals("slight left", m.modifier)
        assertTrue(m.leftHandTraffic)
        assertEquals(3, m.exit)
    }

    @Test
    fun releasesVoiceOnlyWhenBackgroundedAndNotNavigating() {
        // Backgrounded and no trip running: free the bound speech engine.
        assertTrue(NavigationEngine.shouldReleaseVoice(backgrounded = true, navigating = false))
        // Backgrounded mid-trip: keep it, so voice continues screen-off.
        assertFalse(NavigationEngine.shouldReleaseVoice(backgrounded = true, navigating = true))
        // In the foreground: keep it ready for the next trip, whether or not navigating.
        assertFalse(NavigationEngine.shouldReleaseVoice(backgrounded = false, navigating = false))
        assertFalse(NavigationEngine.shouldReleaseVoice(backgrounded = false, navigating = true))
    }

    @Test
    fun voiceStaysBoundWhileADriveCanSpeak() {
        // A phone trip on the way: its turns are spoken.
        assertTrue(NavigationEngine.voiceInUse(phoneTrip = true, arrived = false, engineTrip = true, freeDrive = false))
        // Arrived: the engine has stopped and nothing more is said, so the screen going off frees it.
        assertFalse(NavigationEngine.voiceInUse(phoneTrip = true, arrived = true, engineTrip = false, freeDrive = false))
        // A trip started from the car screen: the phone's trip state is idle, but the engine guides.
        assertTrue(NavigationEngine.voiceInUse(phoneTrip = false, arrived = false, engineTrip = true, freeDrive = false))
        // A free drive (phone or car) speaks its camera warnings with the screen off too.
        assertTrue(NavigationEngine.voiceInUse(phoneTrip = false, arrived = false, engineTrip = false, freeDrive = true))
        // Nothing running: free it.
        assertFalse(NavigationEngine.voiceInUse(phoneTrip = false, arrived = false, engineTrip = false, freeDrive = false))
    }

    @Test
    fun freeDriveKeepsTheVoiceWhenTheScreenGoesOff() {
        // Before: only a phone trip counted, so the first screen-off of a free drive freed the voice
        // and its camera warnings went silent for the rest of the drive.
        val inUse = NavigationEngine.voiceInUse(phoneTrip = false, arrived = false, engineTrip = false, freeDrive = true)
        assertFalse(NavigationEngine.shouldReleaseVoice(backgrounded = true, navigating = inUse))
    }

    @Test
    fun routingRequest() {
        assertEquals("https://valhalla1.openstreetmap.de/route", NavigationEngine.routeEndpoint("https://valhalla1.openstreetmap.de/"))
        assertEquals("http://10.0.2.2:8002/route", NavigationEngine.routeEndpoint("http://10.0.2.2:8002/route"))
        val opts = JSONObject(NavigationEngine.routeOptions(UnitSystem.IMPERIAL))
        assertEquals(2, opts.getInt("alternates"))
        assertEquals("miles", opts.getString("units"))
        assertEquals("kilometers", JSONObject(NavigationEngine.routeOptions(UnitSystem.METRIC)).getString("units"))
    }
}
