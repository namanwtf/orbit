package org.orbitmaps.app.map

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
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
    fun dimmedWhileEstimatedAndKeepsTheRouteBearingWithoutAHeading() {
        val estimated = MapPuck.navigating(info, hud(800.0, estimated = true), 12.0)
        assertTrue(estimated.dimmed)
        assertEquals(PuckLook.of(hud(800.0, estimated = true)).dimmed, estimated.dimmed)
        // GPS heading gone in an outage: the puck is still snapped to the route, so it keeps the route
        // bearing and the car — never a directionless dot — and dims only when the signal is lost.
        val noHeading = MapPuck.navigating(info, hud(800.0, heading = null), 12.0, car = true)
        assertNotNull(noHeading.bearing)
        assertTrue(noHeading.car)
        assertFalse(noHeading.dimmed)
        val lost = MapPuck.navigating(info, hud(800.0, heading = null), 12.0, car = true, lost = true)
        assertTrue(lost.dimmed)
        assertTrue(lost.car)
        assertNotNull(lost.bearing)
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
        // The car sprite follows the puck: the car and EV modes, never a two-wheeler, bike or walk.
        for (mode in TravelMode.entries) assertEquals(mode.puck == Puck.CAR, MapPuck.wantsCar(true, mode.puck))
        assertEquals(setOf(TravelMode.DRIVE, TravelMode.EV), TravelMode.entries.filter { it.puck == Puck.CAR }.toSet())
        // No GPS heading mid-route: the car stays, oriented by the route bearing, never a dot.
        assertTrue(MapPuck.navigating(info, hud(800.0, heading = null), 12.0, car = true).car)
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
        assertTrue(image.contains(OrbitStyle.PUCK_ARROW))
        assertTrue(image.contains(OrbitStyle.PUCK_DOT))
        // The car is drawn by its own layer, chosen by the feature's kind and still needing a bearing;
        // the arrow is the fallback (theTopDownCarLiesFlatOnTheRoadSoItNeverLooksParkedOnASlope).
        val carLayer = (0 until layers.length()).map { layers.getJSONObject(it) }.first { it.getString("id") == OrbitStyle.PUCK_CAR_LAYER }
        assertEquals(OrbitStyle.PUCK_CAR, carLayer.getJSONObject("layout").getString("icon-image"))
        assertTrue(carLayer.getJSONArray("filter").toString().contains("\"bearing\""))
        val car = JSONObject(MapController.pointFeature(LngLat(4.9, 52.0), 10.0, OrbitStyle.PUCK_KIND_CAR)).getJSONObject("properties")
        assertEquals(OrbitStyle.PUCK_KIND_CAR, car.getString(OrbitStyle.PUCK_KIND))
    }

    @Test
    fun aRoughBrowsePositionCarriesItsAccuracyCircle() {
        val fix = LngLat(4.9, 52.0)
        fun browse(acc: Double?, stale: Boolean = false) = MapPuck.decide(
            navActive = false, following = true, arrived = false,
            route = null, hud = null, speedMps = 0.0,
            browsePosition = fix, browseCourse = null, browseStale = stale, browseAccuracyM = acc,
        )!!
        // The network's ±150 m: the dot with a circle as wide as that; a good GPS fix only the dot.
        assertEquals(150.0, browse(150.0).accuracyM!!, 0.0)
        assertNull(browse(4.0).accuracyM)
        assertNull(browse(null).accuracyM)
        assertNull(browse(Double.NaN).accuracyM)
        assertEquals(MapPuck.RING_MIN_M, browse(MapPuck.RING_MIN_M).accuracyM!!, 0.0)
        // Old, it keeps its circle (drawn grey by the style) like the dot.
        assertEquals(150.0, browse(150.0, stale = true).accuracyM!!, 0.0)
        // The feature carries the circle's zoom-0 radius: metres over metres per unit at that latitude.
        val props = JSONObject(MapController.puckGeoJson(browse(150.0), null)).getJSONObject("properties")
        val expected = 150.0 / (40_075_016.686 / 512.0 * kotlin.math.cos(Math.toRadians(52.0)))
        assertEquals(expected, props.getDouble(OrbitStyle.ACCURACY_PX0), expected * 1e-6)
        assertFalse(JSONObject(MapController.puckGeoJson(browse(4.0), null)).getJSONObject("properties").has(OrbitStyle.ACCURACY_PX0))
        // At zoom 16 that is 150 m on the ground in screen units (dp).
        val metresPerUnitZ16 = 40_075_016.686 / 512.0 * kotlin.math.cos(Math.toRadians(52.0)) / 65_536.0
        assertEquals(150.0, props.getDouble(OrbitStyle.ACCURACY_PX0) * 65_536.0 * metresPerUnitZ16, 1e-6)
        // Navigating there is no circle: the trip shows its own puck.
        val nav = MapPuck.decide(
            navActive = true, following = false, arrived = false,
            route = info, hud = hud(800.0), speedMps = 12.0,
            browsePosition = fix, browseCourse = 90.0, browseAccuracyM = 150.0,
        )!!
        assertNull(nav.accuracyM)
    }

    @Test
    fun anOldBrowsePositionIsTheGreyDotWithoutDirection() {
        val fix = LngLat(4.9, 52.0)
        val old = MapPuck.decide(
            navActive = false, following = true, arrived = false,
            route = null, hud = null, speedMps = 0.0,
            browsePosition = fix, browseCourse = 90.0, browseStale = true,
        )!!
        // Still drawn where the phone last was, but grey and with no arrow: an old course says nothing about now.
        assertEquals(fix, old.position)
        assertTrue(old.stale)
        assertNull(old.bearing)
        assertFalse(old.dimmed)
        assertFalse(MapPuck.browsing(fix, 90.0).stale)
        // The feature carries the flag the style draws the grey dot by; a current one does not.
        val props = JSONObject(MapController.puckGeoJson(old, null)).getJSONObject("properties")
        assertTrue(props.getBoolean(OrbitStyle.STALE))
        assertFalse(props.has("bearing"))
        assertFalse(JSONObject(MapController.puckGeoJson(MapPuck.browsing(fix, 90.0), null)).getJSONObject("properties").has(OrbitStyle.STALE))
        // Navigating, the old-position look is not used: the trip has its own GPS-lost look.
        val nav = MapPuck.decide(
            navActive = true, following = false, arrived = false,
            route = info, hud = hud(800.0), speedMps = 12.0,
            browsePosition = fix, browseCourse = 90.0, browseStale = true,
        )!!
        assertFalse(nav.stale)
    }

    @Test
    fun theStyleDrawsTheGreyDotForAnOldPosition() {
        val candidates = listOf(File("src/main/assets/styles/orbit-day.json"), File("app/src/main/assets/styles/orbit-day.json"))
        val style = JSONObject(OrbitStyle.build(JSONObject(candidates.first { it.isFile }.readText()), MapTheme.DAY, null, OrbitStyle.BUNDLED_GLYPHS))
        val layers = style.getJSONArray("layers")
        val puck = (0 until layers.length()).map { layers.getJSONObject(it) }.first { it.getString("id") == OrbitStyle.PUCK }
        val image = puck.getJSONObject("layout").getJSONArray("icon-image")
        // The old-position test comes first: an old position never shows the arrow.
        assertEquals("case", image.getString(0))
        assertTrue(image.get(1).toString().contains("\"${OrbitStyle.STALE}\""))
        assertEquals(OrbitStyle.PUCK_DOT_STALE, image.getString(2))
        assertTrue(image.toString().contains(OrbitStyle.PUCK_ARROW))
        assertTrue(image.toString().contains(OrbitStyle.PUCK_DOT))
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
    fun theTopDownCarLiesFlatOnTheRoadSoItNeverLooksParkedOnASlope() {
        val candidates = listOf(File("src/main/assets/styles/orbit-night.json"), File("app/src/main/assets/styles/orbit-night.json"))
        val style = JSONObject(OrbitStyle.build(JSONObject(candidates.first { it.isFile }.readText()), MapTheme.NIGHT, null, OrbitStyle.BUNDLED_GLYPHS))
        val layers = (0 until style.getJSONArray("layers").length()).map { style.getJSONArray("layers").getJSONObject(it) }
        val ids = layers.map { it.getString("id") }
        // The flat car has its own layer, above the 3D buildings and the arrow/dot layer; the chase
        // car's layer (theOnMapCarStandsUpAsAThreeDChaseSprite) is the only thing on top of it.
        assertEquals(listOf(OrbitStyle.PUCK_CAR_LAYER, OrbitStyle.PUCK_CAR_CHASE_LAYER), ids.takeLast(2))
        assertTrue(ids.indexOf(OrbitStyle.PUCK_CAR_LAYER) > ids.indexOf("building-3d"))
        val car = layers.first { it.getString("id") == OrbitStyle.PUCK_CAR_LAYER }
        val layout = car.getJSONObject("layout")
        // A drawing seen from straight above lies on the ground plane with the roads, so a tilted,
        // turned map foreshortens it as it does the road under it.
        assertEquals("map", layout.getString("icon-pitch-alignment"))
        assertEquals("map", layout.getString("icon-rotation-alignment"))
        assertEquals(OrbitStyle.PUCK_CAR, layout.getString("icon-image"))
        // It is the car with no chase look (the default): a flat car never shows at the same time as the chase one.
        assertEquals(OrbitStyle.FLAT_CAR_FILTER.replace(" ", ""), car.getJSONArray("filter").toString())
        // The arrow/dot layer never draws the car, so the two never show at once; both dim alike.
        val puck = layers.first { it.getString("id") == OrbitStyle.PUCK }
        assertEquals(OrbitStyle.ARROW_FILTER.replace(" ", ""), puck.getJSONArray("filter").toString())
        assertTrue(OrbitStyle.ARROW_FILTER.contains("[\"!\",${OrbitStyle.CAR_FILTER}]"))
        assertFalse(puck.getJSONObject("layout").toString().contains(OrbitStyle.PUCK_CAR))
        assertEquals(puck.getJSONObject("paint").toString(), car.getJSONObject("paint").toString())
    }

    @Test
    fun theOnMapCarStandsUpAsAThreeDChaseSpriteBilledUprightOnATiltedMap() {
        val candidates = listOf(File("src/main/assets/styles/orbit-night.json"), File("app/src/main/assets/styles/orbit-night.json"))
        val style = JSONObject(OrbitStyle.build(JSONObject(candidates.first { it.isFile }.readText()), MapTheme.NIGHT, null, OrbitStyle.BUNDLED_GLYPHS))
        val layers = (0 until style.getJSONArray("layers").length()).map { style.getJSONArray("layers").getJSONObject(it) }
        val chase = layers.first { it.getString("id") == OrbitStyle.PUCK_CAR_CHASE_LAYER }
        val layout = chase.getJSONObject("layout")
        // The facing is baked into the chosen frame, so the sprite is an upright screen billboard drawn
        // unrotated: pitch and rotation alignment both viewport, icon-rotate a constant 0.
        assertEquals("viewport", layout.getString("icon-pitch-alignment"))
        assertEquals("viewport", layout.getString("icon-rotation-alignment"))
        assertEquals(0, layout.getInt("icon-rotate"))
        // Its image is the sprite the feature names (the pitch×relative-yaw grid frame, nav/CarPuckLook).
        assertEquals("""["get","${OrbitStyle.PUCK_CAR_SPRITE}"]""", layout.getJSONArray("icon-image").toString())
        assertEquals(OrbitStyle.CHASE_CAR_FILTER.replace(" ", ""), chase.getJSONArray("filter").toString())
        // The chase feature carries the look flag and the sprite id for its pitch×yaw frame; the flat one neither.
        val chaseLook = org.orbitmaps.app.nav.CarPuckLook(chase = true, sprite = org.orbitmaps.app.nav.CarSprite.chaseSprite(30, 90))
        val props = JSONObject(
            MapController.puckGeoJson(MapPuck(LngLat(4.9, 52.0), 90.0, dimmed = false, car = true), null, chaseLook),
        ).getJSONObject("properties")
        assertEquals(OrbitStyle.PUCK_CAR_LOOK_CHASE, props.getString(OrbitStyle.PUCK_CAR_LOOK))
        assertEquals(OrbitStyle.carSpriteImage(org.orbitmaps.app.nav.CarSprite.chaseSprite(30, 90)), props.getString(OrbitStyle.PUCK_CAR_SPRITE))
        assertEquals("orbit-puck-car-p30-y090", props.getString(OrbitStyle.PUCK_CAR_SPRITE))
        // Flat (no chase look): neither property, so the flat layer draws it and the chase layer does not.
        val flat = JSONObject(
            MapController.puckGeoJson(
                MapPuck(LngLat(4.9, 52.0), 90.0, dimmed = false, car = true), null,
                org.orbitmaps.app.nav.CarPuckLook(chase = false, sprite = null),
            ),
        ).getJSONObject("properties")
        assertFalse(flat.has(OrbitStyle.PUCK_CAR_LOOK))
        assertFalse(flat.has(OrbitStyle.PUCK_CAR_SPRITE))
        // The style image id of a chase grid frame: "orbit-puck-" + the bundled car-pXX-yYYY asset name.
        assertEquals("orbit-puck-car-p25-y000", OrbitStyle.carSpriteImage(org.orbitmaps.app.nav.CarSprite.chaseSprite(25, 0)))
        assertEquals("orbit-puck-car-p60-y345", OrbitStyle.carSpriteImage(org.orbitmaps.app.nav.CarSprite.chaseSprite(60, 345)))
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

    @Test
    fun aFreeDriveLooksAroundWithTheCarNeverTheArrow() {
        val shown = LngLat(4.9, 52.01)
        val decide = { following: Boolean, heading: Double? ->
            MapPuck.decide(
                navActive = false, following = following, arrived = false,
                route = null, hud = null, speedMps = 0.0,
                browsePosition = LngLat(4.95, 52.05), browseCourse = 200.0,
                car = MapPuck.wantsCar(true, Puck.CAR),
                freeDriveActive = true, freeDrivePosition = shown, freeDriveHeading = heading,
            )
        }
        // Following: the focal-point car marks the position, the map puck is hidden.
        assertNull(decide(true, 30.0))
        // Dragged away: the car at the drive's shown position and heading, not the browse arrow at the raw fix.
        assertEquals(MapPuck(shown, 30.0, dimmed = false, car = true), decide(false, 30.0))
        // Without any heading (the drive's last one is passed when there is one) it is still the car, pointing north.
        assertEquals(MapPuck(shown, 0.0, dimmed = false, car = true), decide(false, null))
        // With the 3D-car setting off it is the arrow, as while navigating.
        assertEquals(MapPuck(shown, 30.0, dimmed = false, car = false), MapPuck.freeDrive(shown, 30.0, car = MapPuck.wantsCar(false, Puck.CAR)))
    }

    @Test
    fun aFreeDriveWithTheGpsSignalLostDimsTheCar() {
        val shown = LngLat(4.9, 52.01)
        val lost = MapPuck.decide(
            navActive = false, following = false, arrived = false,
            route = null, hud = null, speedMps = 0.0,
            browsePosition = null, browseCourse = null,
            car = true,
            freeDriveActive = true, freeDrivePosition = shown, freeDriveHeading = 30.0, freeDriveLost = true,
        )
        assertEquals(MapPuck(shown, 30.0, dimmed = true, car = true), lost)
        assertEquals(MapPuck(shown, 30.0, dimmed = false, car = true), MapPuck.freeDrive(shown, 30.0, car = true, lost = false))
    }

    @Test
    fun theFreeLookCarGoesDownWhereTheFollowingCarWasDrawnUntilTheNextFix() {
        val h = hud(500.0)
        val puck = MapPuck.navigating(info, h, 10.0, car = true)
        // The follow camera trails the fix it glides towards: the car was drawn a little behind it.
        val drawn = pointAlong(info.line, info.cum, 488.0).first
        val hold = MapPuck.Hold(drawn, 3.0, h)
        val held = MapPuck.held(puck, hold, h)!!
        assertEquals(drawn, held.position)
        assertEquals(3.0, held.bearing!!, 0.0)
        assertTrue(held.car)
        // The next fix moves it on along the road like any other fix.
        val next = hud(510.0)
        assertEquals(MapPuck.navigating(info, next, 10.0, car = true), MapPuck.held(MapPuck.navigating(info, next, 10.0, car = true), hold, next))
        // No hold, or nothing to draw (following): unchanged.
        assertEquals(puck, MapPuck.held(puck, null, h))
        assertNull(MapPuck.held(null, hold, h))
        // No GPS heading mid-route: the car keeps the route bearing (not a dot), and the hold re-points
        // it to where the following car was drawn.
        val noHeadingFix = hud(500.0, heading = null)
        val noHeading = MapPuck.navigating(info, noHeadingFix, 10.0, car = true)
        val heldNoHeading = MapPuck.held(noHeading, hold.copy(fix = noHeadingFix), noHeadingFix)!!
        assertTrue(heldNoHeading.car)
        assertNotNull(heldNoHeading.bearing)
    }

    @Test
    fun theFocalCarIsWhereTheFollowCameraPutsItOnlyWhileItMarksThePosition() {
        val h = hud(800.0)
        // Navigating and following: the shown position the camera follows (the free-look puck's spot).
        assertEquals(
            MapPuck.navigating(info, h, 12.0).position,
            MapPuck.focalCar(navActive = true, following = true, arrived = false, route = info, hud = h, speedMps = 12.0),
        )
        // Looking around, arrived, or nothing known yet: the map puck marks the position, nothing here.
        assertNull(MapPuck.focalCar(navActive = true, following = false, arrived = false, route = info, hud = h, speedMps = 12.0))
        assertNull(MapPuck.focalCar(navActive = true, following = true, arrived = true, route = info, hud = h, speedMps = 12.0))
        assertNull(MapPuck.focalCar(navActive = true, following = true, arrived = false, route = info, hud = null, speedMps = 12.0))
        // A free drive following: the drive's shown position; looking around, none.
        val shown = LngLat(77.35, 28.57)
        assertEquals(shown, MapPuck.focalCar(false, true, false, null, null, 20.0, freeDriveActive = true, freeDrivePosition = shown))
        assertNull(MapPuck.focalCar(false, false, false, null, null, 20.0, freeDriveActive = true, freeDrivePosition = shown))
        // Browsing: never.
        assertNull(MapPuck.focalCar(false, true, false, null, null, 0.0))
        // Exactly when decide leaves the map puck out for the focal car.
        for (nav in listOf(true, false)) for (following in listOf(true, false)) for (arrived in listOf(true, false)) {
            val puck = MapPuck.decide(nav, following, arrived, info, h, 12.0, LngLat(4.9, 52.0), null, freeDriveActive = !nav, freeDrivePosition = shown)
            val car = MapPuck.focalCar(nav, following, arrived, info, h, 12.0, freeDriveActive = !nav, freeDrivePosition = shown)
            assertEquals("nav $nav following $following arrived $arrived", puck == null, car != null)
        }
    }

    @Test
    fun thePuckSourceHoldsTheBoxesWhileTheCarIsFollowedAndOnlyTheMarkerOnceArrived() {
        // What the screen writes per fix (ui/MainScreen: setPuck(mapPuck(), keepOut())), from the same state.
        val h = hud(800.0)
        val fix = LngLat(4.9, 52.007)
        fun write(following: Boolean, arrived: Boolean): String {
            val puck = MapPuck.decide(true, following, arrived, info, h, 12.0, fix, 242.1, car = true)
            val car = MapPuck.focalCar(true, following, arrived, info, h, 12.0)
            return MapController.puckGeoJson(puck, car?.let { LabelKeepOut.At(it, listOf(LabelKeepOut.ring(45.0, 170.0))) })
        }
        fun kinds(text: String): List<String> {
            val o = JSONObject(text)
            val list = if (o.getString("type") == "FeatureCollection") o.getJSONArray("features").let { a -> List(a.length()) { a.getJSONObject(it) } } else listOf(o)
            return list.map { it.getJSONObject("properties").optString(OrbitStyle.PUCK_KIND, "marker") }
        }
        // Following: the keep-out boxes only (the focal-point car marks the position, no map puck),
        // and a style load sends them again (MapController.restoreAfterLoad).
        val following = write(following = true, arrived = false)
        assertTrue(kinds(following).isNotEmpty())
        assertTrue(kinds(following).all { it == LabelKeepOut.KIND })
        assertEquals(following, MapController.restoreAfterLoad(mapOf(OrbitStyle.PUCK to following))[OrbitStyle.PUCK])
        // Arrived (the camera still nominally following): the browse marker alone, no box, as the
        // following car is gone too. The e2e run that read "keep-out none" read this: 112 bytes,
        // the marker with its bearing at the destination, written the moment the drive arrived.
        val arrived = write(following = true, arrived = true)
        assertEquals(listOf("marker"), kinds(arrived))
        assertEquals(MapController.pointFeature(fix, 242.1), arrived)
        assertEquals(
            112,
            MapController.puckGeoJson(MapPuck.browsing(LngLat(4.86963, 52.35645), 242.1), null).length,
        )
        // Looking around mid-trip: the car marker alone, no box.
        assertEquals(listOf(OrbitStyle.PUCK_KIND_CAR), kinds(write(following = false, arrived = false)))
    }
}
