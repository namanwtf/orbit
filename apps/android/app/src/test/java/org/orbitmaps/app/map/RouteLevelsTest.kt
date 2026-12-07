package org.orbitmaps.app.map

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.orbitmaps.app.geo.LngLat
import org.orbitmaps.app.geo.cumulative
import org.orbitmaps.app.lanes.BrunnelRun
import org.orbitmaps.app.lanes.Brunnels
import org.orbitmaps.app.lanes.LaneFixtures
import org.orbitmaps.app.lanes.RouteExtras
import org.orbitmaps.app.nav.RouteInfo
import org.orbitmaps.app.nav.SpeedRun

/** The route split into tunnel, ground and raised levels ([RouteLevels]), and its map data. */
class RouteLevelsTest {
    /** Points every [step] metres along a straight line (cumulative metres given directly). */
    private fun cum(vararg m: Double) = m

    private val tenBy100 = DoubleArray(10) { it * 100.0 }

    private fun runs(brunnels: Brunnels?, cum: DoubleArray = tenBy100) = RouteLevels.runs(brunnels, cum)

    @Test
    fun bridgesAreRaisedTunnelsBelowAndTheRestOnTheGround() {
        val r = runs(Brunnels(listOf(BrunnelRun(2, 4, bridge = true), BrunnelRun(6, 7, bridge = false)), 9))
        assertEquals(
            listOf(
                LevelRun(0.0, 200.0, RouteLevel.GROUND),
                LevelRun(200.0, 400.0, RouteLevel.RAISED, bridge = true),
                LevelRun(400.0, 600.0, RouteLevel.GROUND),
                LevelRun(600.0, 700.0, RouteLevel.TUNNEL),
                LevelRun(700.0, 900.0, RouteLevel.GROUND),
            ),
            r,
        )
    }

    @Test
    fun aRouteOnTheGroundAllTheWayIsOneGroundRun() {
        assertEquals(listOf(LevelRun(0.0, 900.0, RouteLevel.GROUND)), runs(Brunnels(emptyList(), 9)))
        // A bridge from the very start to the very end: one raised run, a real bridge.
        assertEquals(listOf(LevelRun(0.0, 900.0, RouteLevel.RAISED, bridge = true)), runs(Brunnels(listOf(BrunnelRun(0, 9, true)), 9)))
    }

    @Test
    fun unknownBridgesKeepTheWholeRouteOnTopAsBefore() {
        val fallback = listOf(LevelRun(0.0, 900.0, RouteLevel.RAISED, bridge = false))
        // No trace (online, walking, cycling, past the trace limits).
        assertEquals(fallback, runs(null))
        // A trace read against another shape: its last index is not the line's.
        assertEquals(fallback, runs(Brunnels(listOf(BrunnelRun(2, 4, true)), 12)))
        assertEquals(fallback, runs(Brunnels(emptyList(), 8)))
        // Indices out of the line, backwards, or out of order.
        assertEquals(fallback, runs(Brunnels(listOf(BrunnelRun(2, 14, true)), 9)))
        assertEquals(fallback, runs(Brunnels(listOf(BrunnelRun(4, 2, true)), 9)))
        assertEquals(fallback, runs(Brunnels(listOf(BrunnelRun(4, 6, true), BrunnelRun(2, 3, false)), 9)))
        // Nothing to draw for a line without length.
        assertTrue(RouteLevels.runs(null, doubleArrayOf(0.0)).isEmpty())
    }

    @Test
    fun aShortGroundGapBetweenTwoBridgesIsPartOfTheBridge() {
        // An abutment node 5 m long between two bridge edges: one deck, not two.
        val c = cum(0.0, 100.0, 200.0, 205.0, 300.0, 400.0)
        val joined = RouteLevels.runs(Brunnels(listOf(BrunnelRun(1, 2, true), BrunnelRun(3, 4, true)), 5), c)
        assertEquals(listOf(LevelRun(0.0, 100.0, RouteLevel.GROUND), LevelRun(100.0, 300.0, RouteLevel.RAISED, true), LevelRun(300.0, 400.0, RouteLevel.GROUND)), joined)
        // 100 m of ground between two flyovers stays on the ground.
        val apart = RouteLevels.runs(Brunnels(listOf(BrunnelRun(1, 2, true), BrunnelRun(3, 4, true)), 5), cum(0.0, 100.0, 200.0, 300.0, 400.0, 500.0))
        assertEquals(5, apart.size)
        // A zero-length bridge edge is no bridge.
        assertEquals(listOf(LevelRun(0.0, 400.0, RouteLevel.GROUND)), RouteLevels.runs(Brunnels(listOf(BrunnelRun(2, 3, true)), 4), cum(0.0, 100.0, 200.0, 200.0, 400.0)))
    }

    @Test
    fun alternativesDrawTheirTunnelsWithTheGround() {
        val r = runs(Brunnels(listOf(BrunnelRun(2, 4, true), BrunnelRun(6, 7, false)), 9))
        assertEquals(
            listOf(LevelRun(0.0, 200.0, RouteLevel.GROUND), LevelRun(200.0, 400.0, RouteLevel.RAISED, true), LevelRun(400.0, 900.0, RouteLevel.GROUND)),
            RouteLevels.forAlternate(r),
        )
    }

    // ---- Colour --------------------------------------------------------------

    @Test
    fun theColourStopsAreTheOldGradientsAndBlendBetweenRuns() {
        val runs = listOf(SpeedRun(0.0, 400.0, 80.0), SpeedRun(400.0, 1000.0, 20.0))
        val stops = RouteLevels.colorStops(runs, 1000.0)
        // Each run's colour from its start to its middle, then a blend into the next run.
        assertEquals(listOf(0.0, 0.2, 0.4, 0.7), stops.map { it.t })
        assertEquals(listOf(SpeedRun.FAST, SpeedRun.FAST, SpeedRun.CRAWL, SpeedRun.CRAWL), stops.map { it.argb })
        assertEquals((SpeedRun.FAST and 0xFFFFFF).toInt(), RouteLevels.colorAt(stops, 0.1))
        assertEquals((SpeedRun.CRAWL and 0xFFFFFF).toInt(), RouteLevels.colorAt(stops, 0.9))
        // Halfway between the two stops of the blend: each channel halfway.
        val mid = RouteLevels.colorAt(stops, 0.3)
        for (shift in listOf(16, 8, 0)) {
            val a = (SpeedRun.FAST shr shift and 0xFF).toInt()
            val b = (SpeedRun.CRAWL shr shift and 0xFF).toInt()
            assertEquals((a + b) / 2.0, (mid shr shift and 0xFF).toDouble(), 1.0)
        }
        // One run (walking, cycling): one colour everywhere.
        val plain = RouteLevels.colorStops(listOf(SpeedRun(0.0, 1000.0, 5.0, SpeedRun.PLAIN)), 1000.0)
        assertEquals(setOf(0x3B82F6), (0..10).map { RouteLevels.colorAt(plain, it / 10.0) }.toSet())
    }

    @Test
    fun piecesFollowTheGridAndMergeWhereTheColourHolds() {
        // One colour: one piece however long.
        assertEquals(listOf(Triple(30.0, 970.0, 7)), RouteLevels.pieces(30.0, 970.0, 100.0) { 7 })
        // A colour per 100 m cell: cut on the route's grid (multiples of the step), not the run's start.
        val cells = RouteLevels.pieces(30.0, 330.0, 100.0) { m -> (m / 100).toInt() }
        assertEquals(listOf(Triple(30.0, 100.0, 0), Triple(100.0, 200.0, 1), Triple(200.0, 300.0, 2), Triple(300.0, 330.0, 3)), cells)
        assertTrue(RouteLevels.pieces(5.0, 5.0, 100.0) { 0 }.isEmpty())
    }

    // ---- GeoJSON -------------------------------------------------------------

    private val line = (0..9).map { LngLat(77.30 + it * 0.001, 28.55) }
    private val lineCum = cumulative(line)
    private val length = lineCum.last()

    private fun features(json: String) = JSONObject(json).getJSONArray("features").let { a -> (0 until a.length()).map { a.getJSONObject(it) } }

    private fun props(f: JSONObject) = f.getJSONObject("properties")

    private fun coords(f: JSONObject) = f.getJSONObject("geometry").getJSONArray("coordinates").let { a ->
        (0 until a.length()).map { a.getJSONArray(it).let { c -> LngLat(c.getDouble(0), c.getDouble(1)) } }
    }

    @Test
    fun theRouteSourceHasEveryRunAndColouredPiecesOnTheGroundAndRaisedLevels() {
        val levels = RouteLevels.runs(Brunnels(listOf(BrunnelRun(2, 4, true), BrunnelRun(6, 7, false)), 9), lineCum)
        val fs = features(RouteLevels.routeGeoJson(line, lineCum, levels) { m -> if (m < length / 2) 0x35A46B else 0xDD7C3C })
        val runs = fs.filter { props(it).getString(RouteLevels.KIND) == RouteLevels.RUN }
        val pieces = fs.filter { props(it).getString(RouteLevels.KIND) == RouteLevels.PIECE }
        assertEquals(listOf("g", "b", "g", "t", "g"), runs.map { props(it).getString(RouteLevels.LEVEL) })
        // Only the real bridge casts a shadow.
        assertEquals(listOf(false, true, false, false, false), runs.map { props(it).optBoolean(RouteLevels.BRIDGE, false) })
        // Runs carry their colour at the middle (the tunnel's dashed line uses it).
        assertEquals("#dd7c3c", props(runs[3]).getString(RouteLevels.COLOR))
        // The tunnel has no pieces; the others are covered by theirs, end to end.
        assertTrue(pieces.none { props(it).getString(RouteLevels.LEVEL) == "t" })
        val ground = pieces.filter { props(it).getString(RouteLevels.LEVEL) == "g" }
        assertTrue(ground.isNotEmpty())
        assertEquals(setOf("#35a46b", "#dd7c3c"), pieces.map { props(it).getString(RouteLevels.COLOR) }.toSet())
        // The bridge run's geometry: the line from point 2 to point 4.
        val bridge = coords(runs[1])
        assertEquals(line[2].lon, bridge.first().lon, 1e-6)
        assertEquals(line[4].lon, bridge.last().lon, 1e-6)
        assertEquals(3, bridge.size)
    }

    @Test
    fun theGroundAndTunnelRouteIsCutIntoShortSeeThroughStretches() {
        val levels = RouteLevels.runs(Brunnels(listOf(BrunnelRun(2, 4, true), BrunnelRun(6, 7, false)), 9), lineCum)
        val fs = features(RouteLevels.routeGeoJson(line, lineCum, levels) { m -> if (m < length / 2) 0x35A46B else 0xDD7C3C })
        val xray = fs.filter { props(it).getString(RouteLevels.KIND) == RouteLevels.XRAY }
        // Ground and tunnel only: the raised level is drawn over the see-through line anyway.
        assertEquals(setOf("g", "t"), xray.map { props(it).getString(RouteLevels.LEVEL) }.toSet())
        // Short (the route is under 1 km: 20 m stretches), in order, each with its whole-metre end and its colour.
        val ends = xray.map { props(it).getLong(RouteLevels.END) }
        assertEquals(ends.sorted(), ends)
        for ((f, e) in xray.zip(ends)) {
            assertTrue(cumulative(coords(f)).last() <= RouteLevels.XRAY_MIN_M + 0.5)
            assertTrue(props(f).getString(RouteLevels.COLOR) in setOf("#35a46b", "#dd7c3c"))
            assertTrue(e > 0 && e <= Math.ceil(length))
        }
        // Together they cover the ground and tunnel runs exactly.
        val covered = xray.sumOf { cumulative(coords(it)).last() }
        val want = levels.filter { it.level != RouteLevel.RAISED }.sumOf { it.end - it.start }
        assertEquals(want, covered, 0.5)
        assertEquals(Math.ceil(length).toLong(), ends.last())
        // A long route: at most XRAY_PARTS stretches, however long.
        assertEquals(RouteLevels.XRAY_PARTS, RouteLevels.cells(0.0, 300_000.0, maxOf(300_000.0 / RouteLevels.XRAY_PARTS, RouteLevels.XRAY_MIN_M)).size)
        assertEquals(listOf(5.0 to 20.0, 20.0 to 40.0, 40.0 to 45.0), RouteLevels.cells(5.0, 45.0, 20.0))
    }

    @Test
    fun theFallbackIsTheWholeLineRaisedInItsColours() {
        val fs = features(RouteLevels.routeGeoJson(line, lineCum, RouteLevels.runs(null, lineCum)) { 0x3B82F6 })
        assertEquals(2, fs.size) // one run, one piece (one colour); no see-through stretches: it is on top anyway
        assertTrue(fs.all { props(it).getString(RouteLevels.LEVEL) == "b" })
        assertFalse(props(fs[0]).has(RouteLevels.BRIDGE))
        val whole = coords(fs[1])
        assertEquals(line.size, whole.size)
        for ((p, q) in line.zip(whole)) assertTrue(Math.abs(p.lon - q.lon) < 1e-6 && Math.abs(p.lat - q.lat) < 1e-6)
        assertEquals("""{"type":"FeatureCollection","features":[]}""", RouteLevels.routeGeoJson(line.take(1), doubleArrayOf(0.0), emptyList()) { 0 })
    }

    @Test
    fun alternativesAreRunsByLevel() {
        val levels = RouteLevels.runs(Brunnels(listOf(BrunnelRun(2, 4, true), BrunnelRun(6, 7, false)), 9), lineCum)
        val text = RouteLevels.alternateFeatures(line, lineCum, levels)
        val fs = features("""{"type":"FeatureCollection","features":[$text]}""")
        assertEquals(listOf("g", "b", "g"), fs.map { props(it).getString(RouteLevels.LEVEL) })
        assertEquals("", RouteLevels.alternateFeatures(line.take(1), doubleArrayOf(0.0), emptyList()))
    }

    @Test
    fun theDrivenPartIsCutByLevelAtTheCar() {
        val levels = RouteLevels.runs(Brunnels(listOf(BrunnelRun(2, 4, true)), 9), lineCum)
        // Driven to the middle of the bridge (point 3): the ground part and half the bridge.
        val fs = features(RouteLevels.travelledGeoJson(line, lineCum, levels, lineCum[3]))
        assertEquals(listOf("g", "b"), fs.map { props(it).getString(RouteLevels.LEVEL) })
        assertEquals(line[3].lon, coords(fs[1]).last().lon, 1e-6)
        // Past the end: everything; before the first half metre: nothing.
        assertEquals(3, features(RouteLevels.travelledGeoJson(line, lineCum, levels, 1e9)).size)
        assertTrue(features(RouteLevels.travelledGeoJson(line, lineCum, levels, 0.2)).isEmpty())
        // Unknown levels: the driven part is one raised run, as the route is.
        val fallback = features(RouteLevels.travelledGeoJson(line, lineCum, RouteLevels.runs(null, lineCum), lineCum[5]))
        assertEquals(listOf("b"), fallback.map { props(it).getString(RouteLevels.LEVEL) })
    }

    @Test
    fun clipInterpolatesItsEnds() {
        val half = (lineCum[1] + lineCum[2]) / 2
        val c = RouteLevels.clip(line, lineCum, half, lineCum[4])
        assertEquals((line[1].lon + line[2].lon) / 2, c.first().lon, 1e-9)
        assertEquals(listOf(line[2], line[3]), c.subList(1, 3))
        assertEquals(line[4].lon, c.last().lon, 1e-9)
        // Out of range: clamped to the line.
        assertEquals(line.first(), RouteLevels.clip(line, lineCum, -50.0, 1.0).first())
        assertEquals(line.last().lon, RouteLevels.clip(line, lineCum, 0.0, 1e9).last().lon, 1e-9)
    }

    // ---- The route model -----------------------------------------------------

    @Test
    fun aRouteReadsItsLevelsFromItsTraceOnce() {
        val (route, _, _) = LaneFixtures.amsterdam(withExtras = false)
        // Unknown: drawn whole, raised, as before.
        val before = RouteInfo(route, 0)
        assertEquals(listOf(RouteLevel.RAISED), before.levels.map { it.level })
        val extras = RouteExtras.parse(LaneFixtures.text("amsterdam-schiphol-route.json")).single()
        RouteExtras.remember(listOf(route), listOf(extras.withTrace(null, Brunnels(listOf(BrunnelRun(100, 120, true), BrunnelRun(300, 310, false)), route.geometry.size - 1))))
        val info = RouteInfo(route, 0)
        assertEquals(listOf(RouteLevel.GROUND, RouteLevel.RAISED, RouteLevel.GROUND, RouteLevel.TUNNEL, RouteLevel.GROUND), info.levels.map { it.level })
        assertEquals(info.cum[100], info.levels[1].start, 1e-9)
        assertEquals(info.cum[310], info.levels[3].end, 1e-9)
        assertEquals(info.lineLength, info.levels.last().end, 1e-6)
        val fs = features(info.levelsGeoJson)
        assertTrue(fs.any { props(it).optBoolean(RouteLevels.BRIDGE, false) })
        // Ferrostar's speed colours: every piece one of the route's colours or a blend of two.
        assertTrue(fs.all { Regex("#[0-9a-f]{6}").matches(props(it).getString(RouteLevels.COLOR)) })
        assertEquals(info.levelsGeoJson, info.levelsGeoJson)
        // The driven part is the same split.
        assertEquals(listOf("g", "b"), features(info.travelledGeoJson(info.cum[110])).map { props(it).getString(RouteLevels.LEVEL) })
    }
}
