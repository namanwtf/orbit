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

    private fun kind(f: JSONObject) = props(f).getString(RouteLevels.KIND)

    private fun level(f: JSONObject) = props(f).getString(RouteLevels.LEVEL)

    private fun metres(f: JSONObject) = cumulative(coords(f)).last()

    private fun same(p: LngLat, q: LngLat) = Math.abs(p.lon - q.lon) < 1e-9 && Math.abs(p.lat - q.lat) < 1e-9

    @Test
    fun aRouteWithATunnelDrawsEachStretchOnItsLevelWithItsColouredPieces() {
        val levels = RouteLevels.runs(Brunnels(listOf(BrunnelRun(2, 4, true), BrunnelRun(6, 7, false)), 9), lineCum)
        val fs = features(RouteLevels.routeGeoJson(line, lineCum, levels) { m -> if (m < length / 2) 0x35A46B else 0xDD7C3C })
        // No whole line: it would be drawn over the roads that cross above the tunnel.
        assertTrue(fs.none { kind(it) == RouteLevels.WHOLE })
        val stretches = fs.filter { kind(it) == RouteLevels.STRETCH }
        val pieces = fs.filter { kind(it) == RouteLevels.PIECE }
        assertEquals(listOf("g", "b", "g", "t", "g"), stretches.map(::level))
        // Only the real bridge casts a shadow.
        assertEquals(listOf(false, true, false, false, false), stretches.map { props(it).optBoolean(RouteLevels.BRIDGE, false) })
        // Stretches carry their colour at the middle (the tunnel's dashed line uses it).
        assertEquals("#dd7c3c", props(stretches[3]).getString(RouteLevels.COLOR))
        // The tunnel has no pieces; the ground and the bridge are covered by theirs, end to end.
        assertTrue(pieces.none { level(it) == "t" })
        assertEquals(levels.filter { it.level != RouteLevel.TUNNEL }.sumOf { it.end - it.start }, pieces.sumOf(::metres), 0.5)
        assertEquals(setOf("#35a46b", "#dd7c3c"), pieces.map { props(it).getString(RouteLevels.COLOR) }.toSet())
        // The bridge's geometry: the line from point 2 to point 4.
        val bridge = coords(stretches[1])
        assertEquals(line[2].lon, bridge.first().lon, 1e-6)
        assertEquals(line[4].lon, bridge.last().lon, 1e-6)
        assertEquals(3, bridge.size)
    }

    @Test
    fun aRouteWithoutATunnelIsOneWholeLineOnTheGroundWithItsBridgesRaisedOverIt() {
        val levels = RouteLevels.runs(Brunnels(listOf(BrunnelRun(2, 4, true)), 9), lineCum)
        val fs = features(RouteLevels.routeGeoJson(line, lineCum, levels) { m -> if (m < length / 2) 0x35A46B else 0xDD7C3C })
        // The whole line, in one piece, on the ground: one casing, one gradient, no joints.
        val whole = fs.single { kind(it) == RouteLevels.WHOLE }
        assertEquals("g", level(whole))
        assertEquals(line.size, coords(whole).size)
        // Only the bridge draws itself again, raised, in coloured pieces; no ground pieces or stretches.
        assertEquals(listOf("b"), fs.filter { kind(it) == RouteLevels.STRETCH }.map(::level))
        assertTrue(fs.filter { kind(it) == RouteLevels.PIECE }.all { level(it) == "b" })
        assertEquals(lineCum[4] - lineCum[2], fs.filter { kind(it) == RouteLevels.PIECE }.sumOf(::metres), 0.5)
        // Known levels with no bridge or tunnel at all: the whole line alone, on the ground.
        val flat = features(RouteLevels.routeGeoJson(line, lineCum, RouteLevels.runs(Brunnels(emptyList(), 9), lineCum)) { 0x35A46B })
        assertEquals(listOf(RouteLevels.WHOLE to "g"), flat.map { kind(it) to level(it) })
    }

    @Test
    fun colouredPiecesAbutWithoutGapsOrOverlaps() {
        val longLine = (0..400).map { LngLat(77.30 + it * 0.0005, 28.55 + (it % 7) * 0.0001) }
        val c = cumulative(longLine)
        val levels = RouteLevels.runs(Brunnels(listOf(BrunnelRun(50, 120, true), BrunnelRun(200, 260, false)), 400), c)
        val fs = features(RouteLevels.routeGeoJson(longLine, c, levels) { m -> (m / 37).toInt() * 0x010203 })
        val stretches = fs.filter { kind(it) == RouteLevels.STRETCH && level(it) != "t" }
        val pieces = fs.filter { kind(it) == RouteLevels.PIECE }
        assertTrue(pieces.size > 10)
        // The pieces of each stretch run from its start to its end, each starting exactly where the one before ends.
        var i = 0
        for (s in stretches) {
            val own = ArrayList<JSONObject>()
            while (i < pieces.size && own.sumOf(::metres) < metres(s) - 0.5) own.add(pieces[i++])
            assertTrue(own.isNotEmpty())
            assertTrue(same(coords(s).first(), coords(own.first()).first()))
            assertTrue(same(coords(s).last(), coords(own.last()).last()))
            for ((a, b) in own.zipWithNext()) assertTrue(same(coords(a).last(), coords(b).first()))
            assertEquals(metres(s), own.sumOf(::metres), 0.5)
        }
        assertEquals(pieces.size, i)
    }

    @Test
    fun theGroundAndTunnelRouteIsCutIntoShortSeeThroughStretchesEndToEnd() {
        val levels = RouteLevels.runs(Brunnels(listOf(BrunnelRun(2, 4, true), BrunnelRun(6, 7, false)), 9), lineCum)
        val xray = features(RouteLevels.xrayGeoJson(line, lineCum, levels) { m -> if (m < length / 2) 0x35A46B else 0xDD7C3C })
        // Short (the route is under 1 km: 20 m stretches), in order, each with its colour and the cell of the
        // driven part it lies in (map/RouteTrail), cells in order along the route.
        val cells = xray.map { props(it).getInt(RouteLevels.CELL) }
        assertEquals(cells.sorted(), cells)
        val trail = RouteTrail.cuts(length, levels)
        for ((f, c) in xray.zip(cells)) {
            assertTrue(metres(f) <= RouteLevels.XRAY_MIN_M + 0.5)
            assertTrue(props(f).getString(RouteLevels.COLOR) in setOf("#35a46b", "#dd7c3c"))
            assertTrue(c in trail.indices && trail[c].level != RouteLevel.RAISED)
        }
        // Ground and tunnel only (the raised level is drawn over the see-through line anyway), end to end:
        // each starts exactly where the one before ends, except across the bridge. Never overlapping.
        assertEquals(levels.filter { it.level != RouteLevel.RAISED }.sumOf { it.end - it.start }, xray.sumOf(::metres), 0.5)
        for ((a, b) in xray.zipWithNext()) assertTrue(same(coords(a).last(), coords(b).first()) || same(coords(b).first(), line[4]))
        assertEquals(trail.size - 1, cells.last())
        // A long route: at most XRAY_PARTS stretches, however long.
        assertEquals(RouteLevels.XRAY_PARTS, RouteLevels.cells(0.0, 300_000.0, maxOf(300_000.0 / RouteLevels.XRAY_PARTS, RouteLevels.XRAY_MIN_M)).size)
        assertEquals(listOf(5.0 to 20.0, 20.0 to 40.0, 40.0 to 45.0), RouteLevels.cells(5.0, 45.0, 20.0))
        // Nothing see-through for a route whose levels are unknown: it is drawn on top.
        assertTrue(features(RouteLevels.xrayGeoJson(line, lineCum, RouteLevels.runs(null, lineCum)) { 0 }).isEmpty())
    }

    @Test
    fun theFallbackIsTheWholeLineRaisedExactlyAsBefore() {
        val fs = features(RouteLevels.routeGeoJson(line, lineCum, RouteLevels.runs(null, lineCum)) { 0x3B82F6 })
        // One feature: the whole line, raised (over every road and deck, as the route always was), drawn with
        // the route's line gradient; no stretches, pieces or see-through copy.
        assertEquals(1, fs.size)
        assertEquals(RouteLevels.WHOLE, kind(fs[0]))
        assertEquals("b", level(fs[0]))
        val whole = coords(fs[0])
        assertEquals(line.size, whole.size)
        for ((p, q) in line.zip(whole)) assertTrue(Math.abs(p.lon - q.lon) < 1e-6 && Math.abs(p.lat - q.lat) < 1e-6)
        assertEquals("""{"type":"FeatureCollection","features":[]}""", RouteLevels.routeGeoJson(line.take(1), doubleArrayOf(0.0), emptyList()) { 0 })
    }

    @Test
    fun alternativesAreOneWholeLineAndTheirBridges() {
        val levels = RouteLevels.runs(Brunnels(listOf(BrunnelRun(2, 4, true), BrunnelRun(6, 7, false)), 9), lineCum)
        val text = RouteLevels.alternateFeatures(line, lineCum, levels)
        val fs = features("""{"type":"FeatureCollection","features":[$text]}""")
        assertEquals(listOf(RouteLevels.WHOLE to "g", RouteLevels.STRETCH to "b"), fs.map { kind(it) to level(it) })
        assertEquals(line.size, coords(fs[0]).size)
        // Unknown: the whole line raised, as before.
        val unknown = features("""{"type":"FeatureCollection","features":[${RouteLevels.alternateFeatures(line, lineCum, RouteLevels.runs(null, lineCum))}]}""")
        assertEquals(listOf(RouteLevels.WHOLE to "b"), unknown.map { kind(it) to level(it) })
        assertEquals("", RouteLevels.alternateFeatures(line.take(1), doubleArrayOf(0.0), emptyList()))
    }

    @Test
    fun theDrivenPartsCellsAreCutByLevel() {
        val levels = RouteLevels.runs(Brunnels(listOf(BrunnelRun(2, 4, true)), 9), lineCum)
        val trail = RouteTrail.of(lineCum, levels) { 0x35A46B }
        val fs = features(RouteTrail.geoJson(line, lineCum, trail))
        // Ground, the bridge, ground: no cell crosses from one level onto another, and they cover the line.
        val order = fs.map { props(it).getString(RouteLevels.LEVEL) }.fold(listOf<String>()) { acc, l -> if (acc.lastOrNull() == l) acc else acc + l }
        assertEquals(listOf("g", "b", "g"), order)
        assertEquals(fs.indices.toList(), fs.map { props(it).getInt(RouteTrail.INDEX) })
        assertEquals(length, fs.sumOf(::metres), 0.5)
        val bridge = trail.cells.filter { it.level == RouteLevel.RAISED }
        assertEquals(lineCum[2], bridge.first().start, 1e-6)
        assertEquals(lineCum[4], bridge.last().end, 1e-6)
        // Unknown levels: raised all the way, as the route is.
        val fallback = RouteTrail.of(lineCum, RouteLevels.runs(null, lineCum)) { 0 }
        assertEquals(setOf(RouteLevel.RAISED), fallback.cells.map { it.level }.toSet())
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
        val coloured = fs.filter { kind(it) != RouteLevels.WHOLE }
        assertTrue(coloured.isNotEmpty())
        assertTrue(coloured.all { Regex("#[0-9a-f]{6}").matches(props(it).getString(RouteLevels.COLOR)) })
        assertTrue(features(info.xrayGeoJson).isNotEmpty())
        assertEquals(info.levelsGeoJson, info.levelsGeoJson)
        // The driven part is the same split.
        val upTo = info.trail.cellAt(info.cum[110])
        assertEquals(listOf(RouteLevel.GROUND, RouteLevel.RAISED), info.trail.cells.take(upTo + 1).map { it.level }.distinct())
        assertEquals(info.trailGeoJson, info.trailGeoJson)
    }
}
