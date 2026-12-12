package org.orbitmaps.app.map

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.orbitmaps.app.geo.LngLat
import org.orbitmaps.app.geo.angleDelta
import org.orbitmaps.app.geo.cumulative
import org.orbitmaps.app.geo.haversine
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/** The turn arrow at the next maneuver ([TurnArrows]): its stretch of route, edges, levels and frames. */
class TurnArrowsTest {
    private val lat0 = 28.6
    private val lon0 = 77.2
    private val mPerLat = 111_320.0
    private val mPerLon = 111_320.0 * cos(lat0 * PI / 180)

    /** A point [east], [north] metres from the origin. */
    private fun at(east: Double, north: Double) = LngLat(lon0 + east / mPerLon, lat0 + north / mPerLat)

    /** A polyline through ([east], [north]) metre pairs, a point every metre along each leg. */
    private fun line(vararg pts: Pair<Double, Double>): List<LngLat> {
        val out = ArrayList<LngLat>()
        out.add(at(pts[0].first, pts[0].second))
        for (k in 1 until pts.size) {
            val (ax, ay) = pts[k - 1]
            val (bx, by) = pts[k]
            val n = maxOf(1, Math.hypot(bx - ax, by - ay).toInt())
            for (i in 1..n) out.add(at(ax + (bx - ax) * i / n, ay + (by - ay) * i / n))
        }
        return out
    }

    private fun plan(line: List<LngLat>, vararg ms: ArrowManeuver, levels: List<LevelRun>? = null): TurnArrowPlan {
        val cum = cumulative(line)
        return TurnArrowPlan(line, cum, ms.toList(), levels ?: listOf(LevelRun(0.0, cum.last(), RouteLevel.GROUND)))
    }

    private fun turn(along: Double, kmh: Double = 30.0, roundabout: Boolean = false) = ArrowManeuver(along, turn = true, roundabout = roundabout, kmh = kmh)

    private fun straight(along: Double) = ArrowManeuver(along, turn = false)

    private fun features(json: String): List<JSONObject> = JSONObject(json).getJSONArray("features").let { a -> (0 until a.length()).map { a.getJSONObject(it) } }

    private fun kind(f: JSONObject) = f.getJSONObject("properties").getString(TurnArrows.KIND)

    private fun level(f: JSONObject) = f.getJSONObject("properties").getString(TurnArrows.LEVEL)

    private fun head(json: String) = features(json).single { kind(it) == TurnArrows.HEAD }

    private fun point(c: JSONArray) = LngLat(c.getDouble(0), c.getDouble(1))

    private fun headAt(json: String) = point(head(json).getJSONObject("geometry").getJSONArray("coordinates"))

    private fun coords(f: JSONObject): List<LngLat> = f.getJSONObject("geometry").getJSONArray("coordinates").let { c -> (0 until c.length()).map { point(c.getJSONArray(it)) } }

    private fun length(f: JSONObject): Double = coords(f).zipWithNext { a, b -> haversine(a, b) }.sum()

    private fun headBearing(json: String) = head(json).getJSONObject("properties").getDouble(TurnArrows.BEARING)

    /** East 200 m, then north 200 m: a right-angle left turn at 200 m. */
    private val corner = line(0.0 to 0.0, 200.0 to 0.0, 200.0 to 200.0)

    @Test
    fun whatGetsAnArrow() {
        assertTrue(TurnArrows.isTurn("turn", "left"))
        assertTrue(TurnArrows.isTurn("turn", "slight right"))
        assertTrue(TurnArrows.isTurn("end of road", "right"))
        assertTrue(TurnArrows.isTurn("fork", "slight left"))
        assertTrue(TurnArrows.isTurn("off ramp", "right"))
        assertTrue(TurnArrows.isTurn("roundabout", "right"))
        assertTrue(TurnArrows.isTurn("exit roundabout", null))
        assertTrue(TurnArrows.isTurn("continue", "uturn"))
        assertTrue(TurnArrows.isTurn("new name", "sharp left"))
        assertTrue(TurnArrows.isTurn("continue", "right"))
        // Straight on, a slight bend of the road, a merge, the ends of the trip: no arrow.
        assertFalse(TurnArrows.isTurn("continue", "straight"))
        assertFalse(TurnArrows.isTurn("continue", null))
        assertFalse(TurnArrows.isTurn("new name", "slight right"))
        assertFalse(TurnArrows.isTurn("turn", "straight"))
        assertFalse(TurnArrows.isTurn("merge", "slight left"))
        assertFalse(TurnArrows.isTurn("depart", "right"))
        assertFalse(TurnArrows.isTurn("arrive", "left"))
        assertFalse(TurnArrows.isTurn("notification", "left"))
        assertFalse(TurnArrows.isTurn(null, null))
    }

    @Test
    fun theNextTurnNotYetPassedShowsAndStraightOnIsSkipped() {
        val p = plan(corner, straight(100.0), turn(200.0), straight(300.0), ArrowManeuver(400.0, turn = false))
        assertEquals(1, p.target(0.0))
        assertEquals(1, p.target(150.0))
        assertEquals(1, p.target(199.9))
        // Passed the maneuver point: gone, and no turn after it.
        assertEquals(-1, p.target(200.0))
        assertEquals(-1, p.target(350.0))
        assertEquals(-1, p.target(Double.NaN))
        assertEquals(-1, TurnArrowPlan.EMPTY.target(10.0))
    }

    @Test
    fun aRightAngleTurnRunsFromBeforeItToAfterItAndPointsTheNewWay() {
        val p = plan(corner, turn(200.0, kmh = 30.0))
        val a = TurnArrows.arrow(p, 0)!!
        assertEquals(170.0, a.start, 1e-6)
        assertEquals(220.0, a.end, 1e-6)
        assertEquals(0, a.head)
        val json = TurnArrows.geoJson(p, a)
        // The head is 20 m up the new road, pointing north.
        assertEquals(0.0, haversine(headAt(json), at(200.0, 20.0)), 0.5)
        assertEquals(0.0, abs(angleDelta(headBearing(json), 0.0)), 1.0)
        // One solid body on the ground through the corner, after a tail that fades in from nothing over the first 40%.
        val tails = features(json).filter { kind(it) == TurnArrows.TAIL }
        val stretches = features(json).filter { kind(it) == TurnArrows.STRETCH }
        assertEquals(listOf("g"), tails.map(::level))
        assertEquals(listOf("g"), stretches.map(::level))
        assertEquals(20.0, length(tails.single()), 0.1)
        assertEquals(30.0, length(stretches.single()), 0.1)
        assertTrue(coords(stretches.single()).any { haversine(it, at(200.0, 0.0)) < 0.5 })
        // The tail runs on into the body, and the body ends where the head's base is.
        assertEquals(0.0, haversine(coords(tails.single()).last(), coords(stretches.single()).first()), 0.05)
        assertEquals(0.0, haversine(coords(stretches.single()).last(), headAt(json)), 0.05)
    }

    @Test
    fun aManeuverPointMappedPastItsBendStillStartsBeforeTheBend() {
        // The junction's point lies 31 m up the new road: the arrow still starts 15 m before the corner.
        val p = plan(corner, turn(231.0))
        val a = TurnArrows.arrow(p, 0)!!
        // (The bend is found within a few metres of the corner: it is read over 8 m each side.)
        val bend = TurnArrows.bendBefore(p, 231.0)!!
        assertTrue("$bend", bend in 194.0..200.0)
        assertEquals(bend - TurnArrows.BEND_LEAD_M, a.start, 1e-6)
        assertEquals(251.0, a.end, 1e-6)
        // A gentle curve is no bend, and the maneuver's own corner is not one before it.
        assertNull(TurnArrows.bendBefore(p, 200.0))
        val gentle = plan(line(0.0 to 0.0, 100.0 to 0.0, 200.0 to 20.0, 300.0 to 40.0), turn(230.0))
        assertNull(TurnArrows.bendBefore(gentle, 230.0))
    }

    @Test
    fun theDrivenPartIsCutFromTheArrowInSteps() {
        val p = plan(corner, turn(200.0))
        val a = TurnArrows.arrow(p, 0)!!
        // Before the car reaches it: whole.
        assertEquals(170.0, TurnArrows.cut(p, 0, 100.0), 1e-9)
        assertEquals(170.0, TurnArrows.cut(p, 0, Double.NaN), 1e-9)
        assertEquals(-1.0, TurnArrows.cut(p, -1, 100.0), 1e-9)
        // On it: cut at the car, in 2 m steps (new data a few times per turn, not per fix).
        assertEquals(184.0, TurnArrows.cut(p, 0, 185.3), 1e-9)
        assertEquals(184.0, TurnArrows.cut(p, 0, 184.0), 1e-9)
        assertEquals(172.0, TurnArrows.cut(p, 0, 173.9), 1e-9)
        assertEquals(192.0, TurnArrows.cut(p, 0, 193.1), 1e-9)
        val past = TurnArrows.geoJson(p, a, from = 192.0)
        assertTrue(features(past).none { kind(it) == TurnArrows.TAIL })
        val body = features(past).single { kind(it) == TurnArrows.STRETCH }
        assertEquals(0.0, haversine(coords(body).first(), at(192.0, 0.0)), 0.5)
        assertEquals(0.0, haversine(headAt(past), at(200.0, 20.0)), 0.5)
        // In the tail: the rest of the tail still fades in.
        val inTail = TurnArrows.geoJson(p, a, from = 172.0)
        assertEquals(18.0, length(features(inTail).single { kind(it) == TurnArrows.TAIL }), 0.1)
    }

    @Test
    fun fasterRoadsGetALongerArrow() {
        val p = plan(corner, turn(200.0, kmh = 90.0))
        val a = TurnArrows.arrow(p, 0)!!
        assertEquals(140.0, a.start, 1e-6)
        assertEquals(240.0, a.end, 1e-6)
        assertEquals(45.0, TurnArrows.before(55.0), 1e-9)
        assertEquals(30.0, TurnArrows.after(55.0), 1e-9)
    }

    @Test
    fun aUTurnComesBackOnTheOtherSide() {
        // East 200 m, across 8 m, back west.
        val p = plan(line(0.0 to 0.0, 200.0 to 0.0, 200.0 to 8.0, 0.0 to 8.0), turn(204.0))
        val a = TurnArrows.arrow(p, 0)!!
        val json = TurnArrows.geoJson(p, a)
        assertEquals(0.0, abs(angleDelta(headBearing(json), 270.0)), 1.0)
        assertEquals(0.0, haversine(headAt(json), at(184.0, 8.0)), 0.5)
    }

    @Test
    fun aRoundaboutsArrowGoesRoundToTheExitAndIsNotGrownAgainOnTheRing() {
        // In from the west, a quarter of a 20 m ring (31 m), out to the north.
        val pts = ArrayList<Pair<Double, Double>>()
        pts.add(0.0 to 0.0)
        pts.add(200.0 to 0.0)
        for (k in 1..12) {
            val t = -PI / 2 + PI / 2 * k / 12
            pts.add(200.0 + 20 * cos(t) to 20.0 + 20 * sin(t))
        }
        pts.add(220.0 to 220.0)
        val ln = line(*pts.toTypedArray())
        val exit = cumulative(ln).let { c -> c[ln.indexOfFirst { haversine(it, at(220.0, 20.0)) < 0.1 }] }
        val p = plan(ln, turn(200.0, roundabout = true), turn(exit), straight(exit + 150.0))
        val entry = TurnArrows.arrow(p, 0)!!
        assertEquals(170.0, entry.start, 1e-6)
        assertEquals(exit + 20.0, entry.end, 1e-6)
        assertEquals(1, entry.head)
        val json = TurnArrows.geoJson(p, entry)
        assertEquals(0.0, abs(angleDelta(headBearing(json), 0.0)), 2.0)
        // On the ring the next turn is the exit: the same arrow (same head), from the entry on.
        assertEquals(1, p.target(205.0))
        val ring = TurnArrows.arrow(p, 1)!!
        assertEquals(entry.head, ring.head)
        assertEquals(entry.end, ring.end, 1e-9)
        // From the exit's own approach, never back before the entry.
        assertEquals(maxOf(exit - 30.0, 200.0), ring.start, 1e-6)
    }

    @Test
    fun twoTurns25mApartAreOneArrowThatNeverOvershootsTheSecond() {
        // East to 200, north 25 m, east again.
        val p = plan(line(0.0 to 0.0, 200.0 to 0.0, 200.0 to 25.0, 400.0 to 25.0), turn(200.0), turn(225.0))
        val a = TurnArrows.arrow(p, 0)!!
        assertEquals(170.0, a.start, 1e-6)
        assertEquals(245.0, a.end, 1e-6)
        assertEquals(1, a.head)
        assertEquals(0.0, abs(angleDelta(headBearing(TurnArrows.geoJson(p, a)), 90.0)), 1.0)
        // Past the first: the second's arrow starts at the first turn, never before it, and is the same arrow.
        val b = TurnArrows.arrow(p, 1)!!
        assertEquals(200.0, b.start, 1e-6)
        assertEquals(a.end, b.end, 1e-9)
        assertEquals(a.head, b.head)
    }

    @Test
    fun turnsFurtherApartGetAnArrowEach() {
        val p = plan(line(0.0 to 0.0, 200.0 to 0.0, 200.0 to 100.0, 400.0 to 100.0), turn(200.0), turn(300.0))
        val a = TurnArrows.arrow(p, 0)!!
        assertEquals(220.0, a.end, 1e-6)
        assertEquals(0, a.head)
        val b = TurnArrows.arrow(p, 1)!!
        assertEquals(270.0, b.start, 1e-6)
        assertEquals(320.0, b.end, 1e-6)
    }

    @Test
    fun aChainOfCloseTurnsStopsBeforeTheNextTurnItDoesNotTake() {
        // A turn every 15 m (the geometry need not turn for this).
        val pts = (0..8).map { k -> (100.0 + 15 * k) to 0.0 }
        val ln = line(0.0 to 0.0, *pts.toTypedArray(), 400.0 to 0.0)
        val ms = (0 until 6).map { turn(100.0 + 15 * it) }.toTypedArray()
        val p = plan(ln, *ms)
        val a = TurnArrows.arrow(p, 0)!!
        assertEquals(TurnArrows.MAX_CHAIN - 1, a.head)
        // It ends before the turn after the last one it covers.
        assertTrue(a.end < ms[a.head + 1].along)
    }

    @Test
    fun aTurnRightAtTheStartBeginsAtTheStart() {
        val p = plan(line(0.0 to 0.0, 5.0 to 0.0, 5.0 to 200.0), turn(5.0))
        val a = TurnArrows.arrow(p, 0)!!
        assertEquals(0.0, a.start, 1e-9)
        assertEquals(25.0, a.end, 1e-6)
    }

    @Test
    fun aTurnAtTheEndOfTheRouteIsCutShortOrNotDrawn() {
        val ln = line(0.0 to 0.0, 200.0 to 0.0, 200.0 to 10.0)
        val length = cumulative(ln).last()
        val near = TurnArrows.arrow(plan(ln, turn(200.0)), 0)!!
        assertEquals(length - TurnArrows.END_GAP_M, near.end, 1e-6)
        // A turn onto the destination: nothing after it to point along.
        assertNull(TurnArrows.arrow(plan(line(0.0 to 0.0, 200.0 to 0.0, 200.0 to 5.0), turn(200.0)), 0))
        assertNull(TurnArrows.arrow(plan(ln, turn(length)), 0))
    }

    @Test
    fun aVeryShortRouteHasNoArrowOrAShortOne() {
        assertNull(TurnArrows.arrow(plan(line(0.0 to 0.0, 6.0 to 0.0, 6.0 to 6.0), turn(6.0)), 0))
        val short = TurnArrows.arrow(plan(line(0.0 to 0.0, 15.0 to 0.0, 15.0 to 15.0), turn(15.0)), 0)!!
        assertEquals(0.0, short.start, 1e-9)
        assertEquals(27.0, short.end, 0.1)
        // Not a turn, no route: none.
        assertNull(TurnArrows.arrow(plan(corner, straight(200.0)), 0))
        assertNull(TurnArrows.arrow(TurnArrowPlan.EMPTY, 0))
    }

    @Test
    fun theArrowSitsOnTheRoutesLevels() {
        // The route climbs onto a flyover at 210 m, just after the turn.
        val levels = listOf(LevelRun(0.0, 210.0, RouteLevel.GROUND), LevelRun(210.0, 400.0, RouteLevel.RAISED, bridge = true))
        val p = plan(corner, turn(200.0), levels = levels)
        val json = TurnArrows.geoJson(p, TurnArrows.arrow(p, 0)!!)
        assertEquals(listOf("g", "b"), features(json).filter { kind(it) == TurnArrows.STRETCH }.map(::level))
        // The tail, at the start, is on the ground.
        assertEquals(listOf("g"), features(json).filter { kind(it) == TurnArrows.TAIL }.map(::level))
        // Its head is on the flyover with the route.
        assertEquals("b", level(head(json)))
        // Passing under a flyover: on the ground, under it.
        val under = plan(corner, turn(200.0), levels = listOf(LevelRun(0.0, 400.0, RouteLevel.GROUND)))
        assertTrue(features(TurnArrows.geoJson(under, TurnArrows.arrow(under, 0)!!)).all { level(it) == "g" })
        // Levels not known: raised, where the whole route is drawn then.
        val unknown = plan(corner, turn(200.0), levels = RouteLevels.unknown(400.0))
        assertTrue(features(TurnArrows.geoJson(unknown, TurnArrows.arrow(unknown, 0)!!)).all { level(it) == "b" })
        assertEquals(RouteLevel.TUNNEL, TurnArrows.levelAt(listOf(LevelRun(0.0, 50.0, RouteLevel.TUNNEL)), 20.0))
    }

    @Test
    fun theAnimationGrowsFromTheTailToTheWholeArrowOnce() {
        val p = plan(corner, turn(200.0))
        val a = TurnArrows.arrow(p, 0)!!
        val n = TurnArrows.frameCount(600, 30)
        assertEquals(18, n)
        assertEquals(1, TurnArrows.frameCount(10, 30))
        val frames = TurnArrows.frames(p, a, n)
        assertEquals(n, frames.size)
        // The last frame is the arrow as it stays.
        assertEquals(TurnArrows.geoJson(p, a), frames.last())
        // The head moves forward along the route, frame by frame.
        val cum = p.cum
        fun along(pt: LngLat) = p.line.indices.minByOrNull { haversine(p.line[it], pt) }!!.let { cum[it] }
        val heads = frames.map { along(headAt(it)) }
        for (k in 1 until heads.size) assertTrue("frame $k", heads[k] >= heads[k - 1] - 1.0)
        assertTrue(heads.first() < 190.0)
        assertEquals(0.0, TurnArrows.grown(0.0), 1e-9)
        assertEquals(1.0, TurnArrows.grown(1.0), 1e-9)
        assertTrue(TurnArrows.grown(0.5) > 0.5)
    }

    @Test
    fun noArrowIsAnEmptyCollection() {
        val p = plan(corner, turn(200.0))
        assertEquals(TurnArrows.EMPTY, TurnArrows.geoJson(p, TurnArrow(100.0, 100.0, 0)))
        assertEquals(0, features(TurnArrows.EMPTY).size)
    }
}
