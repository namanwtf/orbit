package org.orbitmaps.app.lanes

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.orbitmaps.app.features.RoadFeature
import org.orbitmaps.app.features.RoadFeatures
import org.orbitmaps.app.geo.LngLat
import org.orbitmaps.app.geo.cumulative
import org.orbitmaps.app.nav.Lane
import org.orbitmaps.app.ui.LaneStripText
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.roundToLong

/** Closed lanes from the pack's `lane_closed` rows: matched onto maneuvers, drawn with a ✕, never advised. */
class LaneClosuresTest {
    // ---- Rows --------------------------------------------------------------------------

    @Test
    fun parsesTheBuildersRows() {
        val w = LaneAccessWay.parse(row("--b", listOf(LngLat(4.9, 52.37), LngLat(4.9, 52.371))))!!
        assertEquals(listOf(null, null, LaneRestriction.BUS), w.lanes)
        assertEquals(2, w.line.size)
        assertEquals(52.371, w.line[1].lat, 1e-6)
        assertEquals(LaneRestriction.HOV, LaneAccessWay.parse(row("h-", listOf(LngLat(4.9, 52.37), LngLat(4.9, 52.371))))!!.lanes[0])
    }

    @Test
    fun rowsItCannotReadAreLeftOut() {
        val line = listOf(LngLat(4.9, 52.37), LngLat(4.9, 52.371))
        assertNull(LaneAccessWay.parse(row("--", line))) // nothing closed
        assertNull(LaneAccessWay.parse(row("-?", line))) // a letter from a newer builder
        assertNull(LaneAccessWay.parse(row("x", line))) // one lane
        assertNull(LaneAccessWay.parse(RoadFeature("lane_closed", line[0], "", "lanes=x-")))
        assertNull(LaneAccessWay.parse(RoadFeature("lane_closed", line[0], "", "lanes=x-;line=@@@")))
        assertNull(LaneAccessWay.parse(RoadFeature("camera", line[0], "", "maxspeed=50")))
        // Unknown fields are ignored.
        val extra = row("x-", line).extra + ";v=2"
        assertEquals(LaneRestriction.NO_ACCESS, LaneAccessWay.parse(RoadFeature("lane_closed", line[0], "", extra))!!.lanes[0])
    }

    // ---- Matching -----------------------------------------------------------------------

    /** A straight route north for 300 m, then east; one maneuver at the corner (index 30). */
    private val at = LngLat(4.9, 52.37)
    private val dLat = 1 / 110_540.0
    private val dLon = 1 / (111_320.0 * cos(at.lat * PI / 180))
    private val line = (0..30).map { LngLat(at.lon, at.lat + it * 10 * dLat) } + (1..10).map { LngLat(at.lon + it * 10 * dLon, at.lat + 300 * dLat) }
    private val cum = cumulative(line)
    private val ends = intArrayOf(30, line.size - 1)
    private val corner = line[30]

    private fun way(letters: String, pts: List<LngLat>) = LaneAccessWay.parse(row(letters, pts))!!

    /** Points north from [fromM] to [toM] metres along the approach, offset [east] metres. */
    private fun north(fromM: Int, toM: Int, east: Double = 0.0) =
        (fromM..toM step 10).map { LngLat(at.lon + east * dLon, at.lat + it * dLat) }

    @Test
    fun aWayTheRouteDrivesIntoTheManeuverCounts() {
        val c = LaneClosures.build(ends, line, cum, listOf(way("--b", north(100, 300))))
        assertEquals(listOf(null, null, LaneRestriction.BUS), c.forStep(0, 3))
        assertNull(c.forStep(0, 4)) // another lane count: never guessed onto it
        assertNull(c.forStep(1, 3))
        // The way may go on past the junction.
        val through = LaneClosures.build(ends, line, cum, listOf(way("x-", north(200, 400))))
        assertEquals(listOf(LaneRestriction.NO_ACCESS, null), through.forStep(0, 2))
    }

    @Test
    fun otherWaysNearTheJunctionDoNotCount() {
        // The other direction, a parallel road 15 m away, the cross street, a way that starts at the junction.
        val ways = listOf(
            way("--b", north(100, 300).reversed()),
            way("--b", north(100, 300, east = 15.0)),
            // (it stops short of the route's own end, which drives along it)
            way("--b", (-10..5).map { LngLat(at.lon + it * 10 * dLon, corner.lat) }),
            way("--b", north(300, 500)),
        )
        assertTrue(LaneClosures.build(ends, line, cum, ways).isEmpty)
    }

    @Test
    fun rowsThatDisagreeCancelOut() {
        val c = LaneClosures.build(ends, line, cum, listOf(way("--b", north(100, 300)), way("x--", north(150, 300))))
        assertNull(c.forStep(0, 3))
        // Two rows saying the same (a way split in two) are one.
        val same = LaneClosures.build(ends, line, cum, listOf(way("--b", north(100, 300)), way("--b", north(250, 300))))
        assertEquals(LaneRestriction.BUS, same.forStep(0, 3)!![2])
    }

    @Test
    fun waysAreParsedOncePerIndex() {
        val feats = RoadFeatures(listOf(row("--b", north(100, 300)), RoadFeature("camera", at, "", "")), setOf("lane_closed"))
        assertSame(LaneClosures.ways(feats), LaneClosures.ways(feats))
        assertEquals(1, LaneClosures.ways(feats).size)
    }

    // ---- Applying --------------------------------------------------------------------

    private fun lane(valid: Boolean, active: Boolean = valid, ind: String = "straight") =
        RouteLane(listOf(ind), valid = valid, active = active, validIndication = if (valid) ind else null)

    @Test
    fun aClosedLaneIsNeverRecommended() {
        val c = LaneClosures(mapOf(0 to listOf(listOf(null, null, LaneRestriction.BUS))))
        val out = c.apply(0, listOf(lane(false), lane(true, active = false), lane(true, active = true)))
        assertEquals(listOf(false, false, true), out.map { it.closed })
        assertFalse(out[2].valid)
        assertFalse(out[2].active)
        // The router preferred only the bus lane: the other lane that leads there is the best left.
        assertTrue(out[1].active && out[1].valid)
        assertEquals(LaneFill.CLOSED, LaneGeometry.fillOf(maneuver(out), 2))
        assertEquals(LaneFill.RECOMMENDED, LaneGeometry.fillOf(maneuver(out), 1))
    }

    @Test
    fun closingTheOnlyLanesThatLeadThereChangesNothing() {
        // The data disagree with the router: no ✕ rather than a turn with no lane to take.
        val c = LaneClosures(mapOf(0 to listOf(listOf(null, LaneRestriction.NO_ACCESS))))
        val lanes = listOf(lane(false), lane(true))
        assertSame(lanes, c.apply(0, lanes))
        val banner = listOf(Lane(listOf("straight"), false, null), Lane(listOf("right"), true, "right"))
        assertSame(banner, c.applyBanner(0, banner))
    }

    @Test
    fun theTurnCardStripSaysWhichLanesAreClosed() {
        val c = LaneClosures(mapOf(2 to listOf(listOf(null, null, LaneRestriction.BUS))))
        val banner = listOf(Lane(listOf("left"), false, null), Lane(listOf("straight"), true, "straight"), Lane(listOf("straight", "right"), true, "straight"))
        val out = c.applyBanner(2, banner)
        assertEquals(listOf(false, true, false), out.map { it.valid })
        assertEquals(LaneRestriction.BUS, out[2].restriction)
        assertTrue(out[2].closed)
        assertEquals(
            "Lane guidance: 3 lanes, use lane 2 counted from the left; lane 3 closed lane, bus only",
            LaneStripText.description(out),
        )
        assertEquals("Lane guidance: 3 lanes, use lane 2, 3 counted from the left", LaneStripText.description(banner))
        assertSame(banner, c.applyBanner(1, banner))
    }

    // ---- On a real route --------------------------------------------------------------

    @Test
    fun aBusLaneAtTheA10ExitGetsACross() {
        // Made-up data on the Amsterdam fixture: the exit's outer lane (the router's preferred one) a bus lane.
        val (route, info, extras) = LaneFixtures.amsterdam()
        val plain = LaneView(info, extras)
        val exit = plain.maneuvers[1]!!
        val feats = RoadFeatures(listOf(row("----b", approach(info.line, info.cum, exit.along))), setOf("lane_closed"))
        val closures = LaneClosures.build(route, info.line, info.cum, feats)
        assertEquals(LaneRestriction.BUS, closures.forStep(1, 5)!![4])
        val view = LaneView(info, extras, closures = closures)
        val m = view.maneuvers[1]!!
        assertEquals(listOf(false, false, false, false, true), m.lanes.map { it.closed })
        assertEquals(listOf(3), m.lanes.indices.filter { m.lanes[it].active })
        val f = JSONObject(view.geoJson(1, LaneDrawing(country = "NL"))).getJSONArray("features")
        val props = (0 until f.length()).map { f.getJSONObject(it).getJSONObject("properties") }
        // A ✕ on the bus lane in every row of arrows, no arrow there.
        assertEquals(listOf(4), props.filter { it.getString("k") == "cross" }.map { it.getInt("lane") }.distinct())
        assertTrue(props.none { it.getString("k") == "arrow" && it.optInt("lane", -1) == 4 })
        assertEquals(1, props.count { it.getString("k") == "lane" && it.getString("fill") == "closed" })
        assertEquals(1, props.count { it.getString("k") == "lane" && it.getString("fill") == "rec" })
        // The other maneuvers are as before.
        assertEquals(plain.maneuvers[3], view.maneuvers[3])
    }

    private fun maneuver(lanes: List<RouteLane>) = ManeuverLanes(0, 300.0, 100.0, LaneMode.LANES, lanes, lanes.size, true, false, false, 1, null)

    companion object {
        /** The route line from 200 m before [along] to it, as the builder would write the way. */
        fun approach(line: List<LngLat>, cum: DoubleArray, along: Double): List<LngLat> =
            line.indices.filter { cum[it] >= along - 200 && cum[it] <= along + 0.5 }.map { line[it] }

        fun row(letters: String, pts: List<LngLat>): RoadFeature =
            RoadFeature("lane_closed", pts.last(), "", "lanes=$letters;line=${encode(pts)}")

        /** Google's encoded polyline at 1e-5° (what build_features_index.py writes). */
        fun encode(pts: List<LngLat>): String {
            val sb = StringBuilder()
            var plat = 0L
            var plon = 0L
            for (p in pts) {
                val lat = (p.lat * 1e5).roundToLong()
                val lon = (p.lon * 1e5).roundToLong()
                for (d in longArrayOf(lat - plat, lon - plon)) {
                    var v = if (d < 0) (d shl 1).inv() else d shl 1
                    while (v >= 0x20) {
                        sb.append(((0x20 or (v and 0x1f).toInt()) + 63).toChar())
                        v = v shr 5
                    }
                    sb.append((v + 63).toInt().toChar())
                }
                plat = lat
                plon = lon
            }
            return sb.toString()
        }
    }
}
