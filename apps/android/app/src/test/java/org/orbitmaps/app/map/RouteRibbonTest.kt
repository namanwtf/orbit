package org.orbitmaps.app.map

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.orbitmaps.app.geo.LngLat
import org.orbitmaps.app.geo.cumulative
import org.orbitmaps.app.geo.haversine
import org.orbitmaps.app.lanes.BrunnelRun
import org.orbitmaps.app.lanes.Brunnels
import kotlin.math.cos

class RouteRibbonTest {
    // A straight road east along Delhi's latitude: 1 km, a point every 50 m.
    private val lat = 28.58
    private val mPerDegLon = 111_320.0 * cos(Math.toRadians(lat))
    private val line = (0..20).map { LngLat(77.20 + it * 50 / mPerDegLon, lat) }
    private val cum = cumulative(line)

    /** A deck over the road from [a] to [b] metres, [half] metres to each side of it. */
    private fun deck(a: Double, b: Double, top: Double, key: String = "trunk/2", half: Double = 6.0): RouteRibbon.Deck {
        val w = 77.20 + a / mPerDegLon
        val e = 77.20 + b / mPerDegLon
        val dLat = half / 111_320.0
        return RouteRibbon.Deck(listOf(doubleArrayOf(w, lat - dLat, e, lat - dLat, e, lat + dLat, w, lat + dLat, w, lat - dLat)), top, key)
    }

    @Test
    fun aDeckContainsWhatIsInsideItAndNotItsHoles() {
        val d = deck(100.0, 200.0, 9.0)
        assertTrue(d.contains(77.20 + 150 / mPerDegLon, lat))
        assertFalse(d.contains(77.20 + 250 / mPerDegLon, lat))
        assertFalse(d.contains(77.20 + 150 / mPerDegLon, lat + 10 / 111_320.0))
        val outer = doubleArrayOf(0.0, 0.0, 10.0, 0.0, 10.0, 10.0, 0.0, 10.0, 0.0, 0.0)
        val hole = doubleArrayOf(4.0, 4.0, 6.0, 4.0, 6.0, 6.0, 4.0, 6.0, 4.0, 4.0)
        val ring = RouteRibbon.Deck(listOf(outer, hole), 9.0, "k")
        assertTrue(ring.contains(2.0, 2.0))
        assertFalse(ring.contains(5.0, 5.0))
    }

    @Test
    fun theBridgeTakesTheTopsOfTheDecksUnderIt() {
        // A deck with a ramp at each end, as the pack builder cuts it.
        val decks = listOf(
            deck(300.0, 310.0, DeckHeight.topM("trunk", 2, 2)),
            deck(310.0, 690.0, DeckHeight.topM("trunk", 2)),
            deck(690.0, 700.0, DeckHeight.topM("trunk", 2, 2)),
        )
        val pieces = RouteRibbon.match(line, cum, 300.0, 700.0, decks)
        val low = DeckHeight.topM("trunk", 2, 2)
        assertEquals(listOf(low, 16.0, low), pieces.map { it.topM })
        assertEquals(300.0, pieces.first().start, 1e-6)
        assertEquals(700.0, pieces.last().end, 1e-6)
        // They abut end to end.
        for ((a, b) in pieces.zipWithNext()) assertEquals(a.end, b.start, 1e-6)
        assertEquals(16.0, RouteRibbon.heightAt(pieces, 500.0), 1e-9)
        assertEquals(low, RouteRibbon.heightAt(pieces, 305.0), 1e-9)
        assertEquals(0.0, RouteRibbon.heightAt(pieces, 299.0), 1e-9)
        assertEquals(0.0, RouteRibbon.heightAt(pieces, 700.0), 1e-9)
        assertEquals(0.0, RouteRibbon.heightAt(pieces, Double.NaN), 1e-9)
    }

    @Test
    fun noDeckNoRibbon() {
        // A short bridge, a minor street's bridge or an older map: the flat raised route, as before.
        assertTrue(RouteRibbon.match(line, cum, 300.0, 700.0, emptyList()).isEmpty())
        // A deck beside the route (another carriageway, 20 m off) is not the route's.
        val beside = RouteRibbon.Deck(
            listOf(deck(300.0, 700.0, 9.0).rings[0].mapIndexed { i, v -> if (i % 2 == 1) v + 20 / 111_320.0 else v }.toDoubleArray()),
            9.0, "trunk/1",
        )
        assertTrue(RouteRibbon.match(line, cum, 300.0, 700.0, listOf(beside)).isEmpty())
    }

    @Test
    fun aShortJointBetweenDecksIsBridgedALongGapIsNot() {
        val joint = RouteRibbon.match(line, cum, 0.0, 400.0, listOf(deck(0.0, 195.0, 9.0), deck(205.0, 400.0, 9.0)))
        assertEquals(1, joint.size)
        assertEquals(400.0, joint[0].end - joint[0].start, 1e-6)
        val gap = RouteRibbon.match(line, cum, 0.0, 400.0, listOf(deck(0.0, 150.0, 9.0), deck(250.0, 400.0, 9.0)))
        assertEquals(2, gap.size)
        assertEquals(0.0, RouteRibbon.heightAt(gap, 200.0), 1e-9)
    }

    @Test
    fun underACrossingDeckTheRibbonKeepsToItsOwn() {
        // The route rides a level-1 primary deck; a level-2 trunk deck crosses over it in the middle.
        val own = deck(0.0, 600.0, DeckHeight.topM("primary", 1), key = "primary/1")
        val over = deck(280.0, 320.0, DeckHeight.topM("trunk", 2), key = "trunk/2", half = 40.0)
        val pieces = RouteRibbon.match(line, cum, 0.0, 600.0, listOf(own, over))
        assertEquals(listOf(11.0), pieces.map { it.topM })
    }

    @Test
    fun theCarClimbsARampInsteadOfJumpingItsSteps() {
        val pieces = listOf(RouteRibbon.Piece(0.0, 10.0, 1.0), RouteRibbon.Piece(10.0, 20.0, 2.0), RouteRibbon.Piece(20.0, 200.0, 10.0))
        assertEquals(1.0, RouteRibbon.liftAt(pieces, 2.0), 1e-9)
        assertEquals(1.5, RouteRibbon.liftAt(pieces, 10.0), 1e-9)
        assertEquals(6.0, RouteRibbon.liftAt(pieces, 20.0), 1e-9)
        assertEquals(10.0, RouteRibbon.liftAt(pieces, 100.0), 1e-9)
        assertEquals(0.0, RouteRibbon.liftAt(pieces, 250.0), 1e-9)
        // Never outside the two tops it eases between.
        var d = 0.0
        while (d < 200) {
            val h = RouteRibbon.liftAt(pieces, d)
            assertTrue("$d $h", h in 1.0..10.0)
            d += 0.5
        }
    }

    @Test
    fun ribbonPolygonsLieOnTheRoute() {
        val ring = RouteRibbon.ring(line, cum, 120.0, 380.0)
        assertEquals(ring.first(), ring.last())
        // Each corner is the ribbon's half width from the road.
        for (p in ring) {
            val off = haversine(p, LngLat(p.lon, lat))
            assertEquals(RouteRibbon.HALF_WIDTH_M, off, 0.05)
        }
        val geo = JSONObject(RouteRibbon.geoJson(line, cum, listOf(RouteRibbon.Piece(120.0, 380.0, 14.5), RouteRibbon.Piece(380.0, 390.0, 2.9))))
        val fs = geo.getJSONArray("features")
        assertEquals(2, fs.length())
        assertEquals(14.5, fs.getJSONObject(0).getJSONObject("properties").getDouble(RouteRibbon.HEIGHT), 1e-9)
        assertEquals("Polygon", fs.getJSONObject(0).getJSONObject("geometry").getString("type"))
        assertEquals("""{"type":"FeatureCollection","features":[]}""", RouteRibbon.geoJson(line, cum, emptyList()))
    }

    @Test
    fun aBendIsMitred() {
        val bend = listOf(LngLat(77.2, lat), LngLat(77.2 + 100 / mPerDegLon, lat), LngLat(77.2 + 100 / mPerDegLon, lat + 100 / 111_320.0))
        val ring = RouteRibbon.ring(bend, cumulative(bend), 0.0, 200.0)
        // Two sides of three points each, closed.
        assertEquals(7, ring.size)
        // The corner points are the mitre: half width × √2 from the bend.
        val corner = bend[1]
        assertEquals(RouteRibbon.HALF_WIDTH_M * Math.sqrt(2.0), haversine(ring[1], corner), 0.05)
        assertEquals(RouteRibbon.HALF_WIDTH_M * Math.sqrt(2.0), haversine(ring[4], corner), 0.05)
    }

    @Test
    fun bridgesAreLookedUpOnceNearAndRetriedAFewTimes() {
        val runs = RouteLevels.runs(Brunnels(listOf(BrunnelRun(4, 12, true), BrunnelRun(16, 19, true)), 20), cum)
        val t = RouteRibbon.Tracker(runs)
        // The 50 m bridge is long enough; both are real bridges on the raised level.
        assertEquals(2, t.bridges.size)
        val first = t.bridges[0]
        assertEquals(cum[4], first.start, 1e-6)
        // Too far ahead: nothing to do. Close enough: both are due.
        assertTrue(t.due(first.start - RouteRibbon.LOOK_AHEAD_M - 1).isEmpty())
        assertEquals(listOf(0, 1), t.due(0.0))
        assertFalse(t.found(0, 0.0, emptyList()))
        assertFalse(t.found(1, 0.0, emptyList()))
        // Not tried again straight away (the tiles may still be loading), but after a little travel.
        assertTrue(t.due(RouteRibbon.RETRY_M - 1).isEmpty())
        assertEquals(listOf(0, 1), t.due(RouteRibbon.RETRY_M))
        assertTrue(t.found(0, RouteRibbon.RETRY_M, listOf(RouteRibbon.Piece(200.0, 600.0, 9.0))))
        assertEquals(listOf(200L), t.ids)
        assertEquals(1, t.all.size)
        // Found: never again. The other one gives up after MAX_TRIES.
        var along = RouteRibbon.RETRY_M
        for (k in 2..RouteRibbon.MAX_TRIES) {
            along += RouteRibbon.RETRY_M
            assertEquals(listOf(1), t.due(along))
            t.found(1, along, emptyList())
        }
        assertTrue(t.due(along + RouteRibbon.RETRY_M).isEmpty())
        // Past its end: not looked up.
        val u = RouteRibbon.Tracker(runs)
        assertEquals(listOf(1), u.due(650.0))
        assertTrue(u.due(Double.NaN).isEmpty())
        // A route whose levels are unknown has no bridges.
        assertTrue(RouteRibbon.Tracker(RouteLevels.unknown(1000.0)).bridges.isEmpty())
    }

    @Test
    fun theFlatRouteIsFaintUnderARibbonOnlyFromTheDecksZoom() {
        assertEquals("1", RouteRibbon.dimmedOpacity(1.0, emptyList()))
        val e = JSONArray(RouteRibbon.dimmedOpacity(1.0, listOf(600L, 200L, 200L)))
        assertEquals("""["interpolate",["linear"],["zoom"],14.5,1,15.5,["match",["get","r"],[200,600],0.35,1]]""", e.toString())
        assertEquals(
            """["interpolate",["linear"],["zoom"],14.5,0.16,15.5,["match",["get","r"],[200],0.056,0.16]]""",
            RouteRibbon.dimmedOpacity(0.16, listOf(200L)),
        )
        // Every flat bridge layer, with the base opacity it has.
        assertEquals(
            listOf(OrbitStyle.ROUTE_BRIDGE_CASING, OrbitStyle.ROUTE_BRIDGE, OrbitStyle.ROUTE_BRIDGE_SHEEN, RouteExtras.SPEED_BAND_BRIDGE, RouteExtras.CHEVRONS_RAISED),
            RouteRibbon.dimmed(night = true).map { it.first },
        )
        assertEquals(listOf(1.0, 1.0, 0.12, 0.95, 0.9), RouteRibbon.dimmed(night = true).map { it.second })
        assertEquals(0.16, RouteRibbon.dimmed(night = false)[2].second, 1e-9)
    }

    @Test
    fun theRouteSourceTellsWhichBridgeAPieceIsOn() {
        val runs = RouteLevels.runs(Brunnels(listOf(BrunnelRun(4, 12, true)), 20), cum)
        val fs = JSONObject(RouteLevels.routeGeoJson(line, cum, runs) { 0x3B82F6 }).getJSONArray("features")
        val onBridge = (0 until fs.length()).map { fs.getJSONObject(it).getJSONObject("properties") }.filter { it.optString(RouteLevels.LEVEL) == "b" }
        assertTrue(onBridge.isNotEmpty())
        assertTrue(onBridge.all { it.getLong(RouteLevels.RUN) == 200L })
        assertEquals(200L, RouteRibbon.runId(runs.first { it.bridge }))
    }
}
