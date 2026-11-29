package org.orbitmaps.app.lanes

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.orbitmaps.app.geo.LngLat
import org.orbitmaps.app.geo.cumulative
import org.orbitmaps.app.geo.haversine

/** Lane ribbon geometry on synthetic junctions in Amsterdam (right-hand traffic) and Delhi NCR (left-hand). */
class LaneGeometryTest {
    private val amsterdam = LngLat(4.9000, 52.3700)
    private val delhi = LngLat(77.2167, 28.6315) // Connaught Place

    /** A road driven north for 400 m to [at], then 100 m east (a right turn). */
    private fun road(at: LngLat): Pair<List<LngLat>, DoubleArray> {
        val dLat = 1 / 110_540.0
        val dLon = 1 / (111_320.0 * kotlin.math.cos(Math.toRadians(at.lat)))
        val line = (0..40).map { LngLat(at.lon, at.lat - (400 - it * 10) * dLat) } + (1..10).map { LngLat(at.lon + it * 10 * dLon, at.lat) }
        return line to cumulative(line)
    }

    private fun lane(vararg ind: String, valid: Boolean = false, active: Boolean = false, via: String? = null, closed: Boolean = false) =
        RouteLane(ind.toList(), valid, active, via, closed)

    private fun maneuver(
        cum: DoubleArray,
        lanes: List<RouteLane>,
        length: Double = 300.0,
        oneWay: Boolean? = true,
        fast: Boolean = true,
        lht: Boolean = false,
        mode: LaneMode = LaneMode.LANES,
        count: Int = lanes.size,
        sign: SignPost? = null,
        other: SignPost? = null,
    ): ManeuverLanes {
        val along = cum[40]
        return ManeuverLanes(0, along, along - length, mode, lanes, count, oneWay, fast, lht, 1, sign, other)
    }

    /** East–west offsets (m) of a lane polygon, relative to the road's line (x east = right of northbound). */
    private fun span(p: LanePolygon, at: LngLat): Pair<Double, Double> {
        val local = LaneGeometry.Local(at)
        val xs = p.ring.map { local.toXY(it)[0] }
        return xs.min() to xs.max()
    }

    private val three = listOf(lane("left"), lane("straight", valid = true, active = true, via = "straight"), lane("straight", "right", valid = true, via = "right"))

    @Test
    fun lanesAreThreeAndAHalfMetresWideCentredOnAOneWayCarriageway() {
        val (line, cum) = road(amsterdam)
        val shapes = LaneGeometry.build(maneuver(cum, three), line, cum)
        assertEquals(3, shapes.lanes.size)
        val spans = shapes.lanes.map { span(it, amsterdam) }
        assertEquals(-5.25, spans[0].first, 0.05)
        assertEquals(-1.75, spans[0].second, 0.05)
        assertEquals(5.25, spans[2].second, 0.05)
        // Width measured on the ground (haversine) between the two edges at the ribbon's start.
        val ring = shapes.lanes[1].ring
        val k = (ring.size - 1) / 2
        assertEquals(RouteLanes.LANE_WIDTH_M, haversine(ring[0], ring[2 * k - 1]), 0.02)
        // Highlighted indices: the preferred lane in the route colour, the other valid one lighter.
        assertEquals(listOf(LaneFill.OTHER, LaneFill.RECOMMENDED, LaneFill.VALID), shapes.lanes.map { it.fill })
        // Two solid edges and 2 dashed dividers of 3 m every 12 m over 300 m.
        assertEquals(2, shapes.lines.count { it.edge })
        assertEquals(2 * LaneGeometry.dashes(300.0, 3.0, 9.0).size, shapes.lines.count { !it.edge })
        assertFalse(shapes.under)
    }

    @Test
    fun twoWayRoadsPutTheLanesOnTheDrivingSide() {
        val two = three.take(2)
        // Amsterdam, right-hand traffic: the two lanes lie right of the line (east, driving north).
        val (ams, amsCum) = road(amsterdam)
        val right = LaneGeometry.build(maneuver(amsCum, two, oneWay = false, fast = false, length = 120.0), ams, amsCum).lanes.map { span(it, amsterdam) }
        assertEquals(0.0, right[0].first, 0.05)
        assertEquals(7.0, right[1].second, 0.05)
        // Delhi NCR, left-hand traffic: left of the line (west); still counted from the left.
        val (dl, dlCum) = road(delhi)
        val left = LaneGeometry.build(maneuver(dlCum, two, oneWay = false, fast = false, lht = true, length = 120.0), dl, dlCum).lanes.map { span(it, delhi) }
        assertEquals(-7.0, left[0].first, 0.05)
        assertEquals(0.0, left[1].second, 0.05)
        // One-way or unknown: centred, both sides of the road alike.
        assertEquals(-3.5, LaneGeometry.baseOffset(2, null, leftHandTraffic = true), 1e-9)
        assertEquals(-3.5, LaneGeometry.baseOffset(2, true, leftHandTraffic = false), 1e-9)
    }

    @Test
    fun arrowsSitOnTheLanesBeforeTheJunction() {
        val (line, cum) = road(amsterdam)
        val m = maneuver(cum, three)
        assertEquals(listOf(60.0, 150.0), LaneGeometry.arrowRows(m))
        val shapes = LaneGeometry.build(m, line, cum)
        val junction = line[40]
        for (a in shapes.arrows) {
            val d = haversine(a.position, junction)
            val off = LaneGeometry.laneCentre(m, a.lane)
            assertTrue("arrow at $d m", listOf(60.0, 150.0).any { r -> kotlin.math.abs(kotlin.math.hypot(r, off) - d) < 0.5 })
            assertEquals(0.0, a.bearing, 0.5) // pointing up the road (north)
            assertEquals(LaneGeometry.ARROW_FAST_M, a.length, 1e-9)
        }
        // Per row: lane 0 left (dim), lane 1 straight (highlighted), lane 2 straight + right (right highlighted).
        val row = shapes.arrows.filter { haversine(it.position, junction) < 100 }
        assertEquals(listOf(LaneArrow.LEFT, LaneArrow.THROUGH, LaneArrow.THROUGH, LaneArrow.RIGHT), row.map { it.arrow })
        assertEquals(listOf(false, true, false, true), row.map { it.highlighted })
        // Urban junctions: 25 and 60 m; a short ribbon gets one row where it fits.
        assertEquals(listOf(25.0, 60.0), LaneGeometry.arrowRows(maneuver(cum, three, fast = false, length = 120.0)))
        assertEquals(listOf(25.0), LaneGeometry.arrowRows(maneuver(cum, three, fast = false, length = 40.0)))
        assertEquals(listOf(15.0), LaneGeometry.arrowRows(maneuver(cum, three, fast = false, length = 30.0)))
        // Unmarked lanes and lane counts get no arrows.
        assertTrue(LaneGeometry.arrowRows(maneuver(cum, listOf(lane("none"), lane("none")))).isEmpty())
        assertTrue(LaneGeometry.arrowRows(maneuver(cum, emptyList(), mode = LaneMode.COUNT, count = 3)).isEmpty())
    }

    @Test
    fun uTurnsCurlTowardsTheMiddleOfTheRoad() {
        assertEquals(LaneArrow.UTURN_LEFT, LaneArrow.of("uturn", leftHandTraffic = false))
        assertEquals(LaneArrow.UTURN_RIGHT, LaneArrow.of("uturn", leftHandTraffic = true))
        assertEquals(LaneArrow.MERGE_LEFT, LaneArrow.of("merge_to_left", false))
        assertEquals(LaneArrow.SLIGHT_RIGHT, LaneArrow.of("slight right", false))
        assertEquals(null, LaneArrow.of("none", false))
        val (line, cum) = road(delhi)
        val m = maneuver(cum, listOf(lane("uturn", valid = true, active = true, via = "uturn"), lane("straight"), lane("left")), oneWay = false, fast = false, lht = true, length = 100.0)
        val arrows = LaneGeometry.build(m, line, cum).arrows
        assertTrue(arrows.any { it.arrow == LaneArrow.UTURN_RIGHT && it.highlighted && it.lane == 0 })
        // Every arrow starts from the same base, so combined markings overlap into one.
        val bases = LaneArrow.entries.filter { it != LaneArrow.UTURN_LEFT && it != LaneArrow.UTURN_RIGHT && it != LaneArrow.MERGE_LEFT && it != LaneArrow.MERGE_RIGHT }.map { it.shape.stroke.first() }
        assertEquals(1, bases.toSet().size)
    }

    @Test
    fun closedLanesGetARedCrossNotAnArrow() {
        val (line, cum) = road(amsterdam)
        val m = maneuver(cum, listOf(lane("straight", closed = true), lane("straight", valid = true, active = true, via = "straight")))
        val shapes = LaneGeometry.build(m, line, cum)
        assertEquals(LaneFill.CLOSED, shapes.lanes[0].fill)
        assertTrue(shapes.arrows.none { it.lane == 0 })
        assertEquals(2, shapes.crosses.count { it.lane == 0 }) // one per row
        val json = JSONObject(LaneGeoJson.of(shapes))
        assertTrue((0 until json.getJSONArray("features").length()).any { json.getJSONArray("features").getJSONObject(it).getJSONObject("properties").getString("k") == "cross" })
    }

    @Test
    fun laneCountOnlyIsPlainRoadUnderTheRouteLine() {
        val (line, cum) = road(amsterdam)
        val shapes = LaneGeometry.build(maneuver(cum, emptyList(), mode = LaneMode.COUNT, count = 3), line, cum)
        assertTrue(shapes.under)
        assertEquals(3, shapes.lanes.size)
        assertTrue(shapes.lanes.all { it.fill == LaneFill.PLAIN })
        assertTrue(shapes.arrows.isEmpty())
        val f = JSONObject(LaneGeoJson.of(shapes)).getJSONArray("features")
        assertTrue((0 until f.length()).all { f.getJSONObject(it).getJSONObject("properties").getBoolean("u") })
    }

    @Test
    fun batterySaverDrawsOnlyTheSign() {
        val (line, cum) = road(amsterdam)
        val sign = SignPost("14", listOf("A10"), listOf("Utrecht"))
        val shapes = LaneGeometry.build(maneuver(cum, three, sign = sign), line, cum, LaneDrawing(ribbon = false, country = "NL"))
        assertTrue(shapes.lanes.isEmpty() && shapes.lines.isEmpty() && shapes.arrows.isEmpty())
        assertEquals(1, shapes.signs.size)
        val f = JSONObject(LaneGeoJson.of(shapes)).getJSONArray("features")
        assertEquals(1, f.length())
        val p = f.getJSONObject(0).getJSONObject("properties")
        assertEquals("Exit 14\nA10\nUtrecht", p.getString("text"))
        assertEquals("orbit-sign-1f4e9a", p.getString("bg")) // NL motorway blue
    }

    @Test
    fun twoBranchesStandSideBySideOverTheirLanes() {
        val (line, cum) = road(amsterdam)
        val m = maneuver(cum, three, sign = SignPost(null, emptyList(), listOf("Schiphol")), other = SignPost(null, listOf("A9"), listOf("Utrecht")))
        val signs = LaneGeometry.build(m, line, cum, LaneDrawing(country = "NL")).signs
        assertEquals(2, signs.size)
        val (own, other) = signs
        assertTrue(own.emphasised && !other.emphasised)
        assertEquals(1, own.side) // the maneuver bears right: the route's sign on the right
        assertEquals(-1, other.side)
        val local = LaneGeometry.Local(line[40])
        // Over the preferred lane (lane 1, centre 0 m) and over the others (lanes 0 and 2: mean 0 m too here).
        assertEquals(0.0, local.toXY(own.position)[0], 0.05)
    }

    @Test
    fun dashesAndIconSizesAreInMetres() {
        assertEquals(listOf(4.5 to 7.5, 16.5 to 19.5, 28.5 to 30.0), LaneGeometry.dashes(30.0, 3.0, 9.0))
        val lat = amsterdam.lat
        val s = LaneGeoJson.iconSize16(7.5, lat, LaneGeoJson.ARROW_SPRITE_DP)
        assertEquals(7.5, s * LaneGeoJson.ARROW_SPRITE_DP * LaneGeoJson.metresPerPixel(16.0, lat), 1e-9)
        // 16 → 18: the map's scale doubles per zoom level, as the layers' exponential (base 2) interpolation does.
        assertEquals(4.0, LaneGeoJson.metresPerPixel(16.0, lat) / LaneGeoJson.metresPerPixel(18.0, lat), 1e-9)
        assertEquals(0.729, LaneGeoJson.metresPerPixel(16.0, lat), 0.002)
    }
}
