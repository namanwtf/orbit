package org.orbitmaps.app.map

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.orbitmaps.app.geo.LngLat
import org.orbitmaps.app.geo.cumulative
import org.orbitmaps.app.geo.haversine
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

class RouteSmoothingTest {
    private fun smooth(line: List<LngLat>) = RouteSmoothing.smooth(line, cumulative(line))

    /** [n] points on a circular arc of radius [radiusM] around [center], sweeping [sweepDeg] from due east. */
    private fun arc(center: LngLat, radiusM: Double, sweepDeg: Double, n: Int): List<LngLat> {
        val kx = 111_320.0 * cos(center.lat * Math.PI / 180.0)
        val ky = 110_540.0
        return (0 until n).map { i ->
            val a = Math.toRadians(sweepDeg * i / (n - 1))
            LngLat(center.lon + radiusM * cos(a) / kx, center.lat + radiusM * sin(a) / ky)
        }
    }

    @Test
    fun straightLineIsUnchanged() {
        val line = (0..10).map { LngLat(114.0 + it * 0.002, 22.5 + it * 0.002) } // perfectly collinear
        val out = smooth(line)
        assertEquals(line.size, out.line.size)
        for (i in line.indices) {
            assertEquals(line[i].lon, out.line[i].lon, 1e-12)
            assertEquals(line[i].lat, out.line[i].lat, 1e-12)
        }
    }

    @Test
    fun fewerThanThreePointsUnchanged() {
        for (line in listOf(emptyList(), listOf(LngLat(1.0, 2.0)), listOf(LngLat(1.0, 2.0), LngLat(3.0, 4.0)))) {
            val out = RouteSmoothing.smooth(line, cumulative(line))
            assertEquals(line, out.line)
        }
    }

    @Test
    fun gentleBendBecomesDenserAndStaysOnTheArcWithoutOvershoot() {
        val center = LngLat(114.0, 22.5)
        val radius = 140.0
        val line = arc(center, radius, 60.0, 5) // ~15 deg per vertex: gentle, segments ~37 m
        val out = smooth(line)
        assertTrue("should add points", out.line.size > line.size)
        // Every output point hugs the true arc: within tolerance of the circle, neither cutting in nor overshooting out.
        val kx = 111_320.0 * cos(center.lat * Math.PI / 180.0)
        val ky = 110_540.0
        var maxDev = 0.0
        for (p in out.line) {
            val r = hypot((p.lon - center.lon) * kx, (p.lat - center.lat) * ky)
            maxDev = maxOf(maxDev, abs(r - radius))
        }
        assertTrue("stays on the arc within ~3 m (was $maxDev)", maxDev < 3.0)
    }

    @Test
    fun smoothedBendHasShorterSegments() {
        val line = arc(LngLat(114.0, 22.5), 140.0, 60.0, 5)
        val out = smooth(line)
        fun longestLeg(pts: List<LngLat>) = (0 until pts.size - 1).maxOf { haversine(pts[it], pts[it + 1]) }
        // Filling the curve in replaces long facet segments with shorter ones — the faceting the owner saw.
        assertTrue("segments get shorter", longestLeg(out.line) < longestLeg(line))
    }

    @Test
    fun aSweepingHighwayCurveIsDensifiedButANearStraightCurveIsLeftAlone() {
        val center = LngLat(114.0, 22.5)
        val kx = 111_320.0 * cos(center.lat * Math.PI / 180.0)
        val ky = 110_540.0
        fun curve(radiusM: Double, stepM: Double): List<LngLat> {
            val d = stepM / radiusM
            val n = (Math.toRadians(90.0) / d).toInt() + 1
            return (0 until n).map { LngLat(center.lon + radiusM * cos(it * d) / kx, center.lat + radiusM * sin(it * d) / ky) }
        }
        // A 800 m-radius sweep (~3.6 deg per vertex) is the "straight segments joined" curve: densify it.
        val sweep = curve(800.0, 50.0)
        val sweepOut = smooth(sweep)
        assertTrue("sweeping curve densified", sweepOut.line.size > sweep.size)
        // A 2 km-radius curve (~1.4 deg per vertex) already reads as smooth: leave it, don't spend vertices.
        val gentle = curve(2_000.0, 50.0)
        assertEquals("near-straight left alone", gentle.size, smooth(gentle).line.size)
    }

    @Test
    fun sharpNinetyDegreeTurnIsNotRoundedAway() {
        // An L: 1 km east, then 1 km north — a 90 deg corner.
        val line = listOf(LngLat(114.0, 22.5), LngLat(114.0097, 22.5), LngLat(114.0097, 22.509))
        val out = smooth(line)
        assertEquals("corner kept crisp, no points added", line.size, out.line.size)
        for (i in line.indices) assertEquals(line[i], out.line[i])
    }

    @Test
    fun sharpCornerBetweenGentleRunsKeepsTheCorner() {
        val a = arc(LngLat(114.0, 22.5), 140.0, 40.0, 4)
        // Append a hard left turn off the end of the arc.
        val last = a.last()
        val line = a + LngLat(last.lon - 0.01, last.lat + 0.0005)
        val out = smooth(line)
        // The corner vertex must survive exactly (the line still follows the turn, not a rounded shortcut).
        assertTrue("corner vertex preserved", out.line.any { abs(it.lon - last.lon) < 1e-12 && abs(it.lat - last.lat) < 1e-12 })
    }

    @Test
    fun vertexCapRespected() {
        // A long, finely-faceted wiggle that would add far more than the cap if uncapped.
        val line = (0 until 1200).map { LngLat(114.0 + it * 0.0003, 22.5 + 0.0008 * sin(it * 0.5)) }
        val out = smooth(line)
        assertTrue("added <= MAX_ADDED (added ${out.line.size - line.size})", out.line.size - line.size <= RouteSmoothing.MAX_ADDED)
    }

    @Test
    fun endpointsPreservedExactly() {
        val line = arc(LngLat(114.0, 22.5), 140.0, 50.0, 6)
        val out = smooth(line)
        assertEquals(line.first(), out.line.first())
        assertEquals(line.last(), out.line.last())
    }

    @Test
    fun cumIsMonotonicSameLengthAndCarriesOriginalVertices() {
        val line = arc(LngLat(114.0, 22.5), 140.0, 60.0, 6)
        val cum = cumulative(line)
        val out = RouteSmoothing.smooth(line, cum)
        assertEquals(out.line.size, out.cum.size)
        for (i in 1 until out.cum.size) assertTrue("non-decreasing", out.cum[i] >= out.cum[i - 1] - 1e-9)
        assertEquals("same total metres", cum.last(), out.cum.last(), 1e-6)
        assertEquals(0.0, out.cum.first(), 1e-12)
        // Every original vertex metre still appears in the output (parameter-preserving).
        for (d in cum) assertTrue("metre $d carried", out.cum.any { abs(it - d) < 1e-6 })
    }

    @Test
    fun repeatedPointsAreSafe() {
        val all = List(5) { LngLat(114.0, 22.5) }
        val out = smooth(all)
        assertEquals(all, out.line)
        // A duplicate dropped into an otherwise gentle arc must not crash or produce non-finite coordinates.
        val arc = arc(LngLat(114.0, 22.5), 140.0, 60.0, 5).toMutableList()
        arc.add(2, arc[2])
        val out2 = RouteSmoothing.smooth(arc, cumulative(arc))
        assertTrue(out2.line.all { it.lon.isFinite() && it.lat.isFinite() })
        assertEquals(arc.first(), out2.line.first())
        assertEquals(arc.last(), out2.line.last())
    }

    @Test
    fun antiMeridianSegmentsStayShort() {
        // A gentle bend straddling +/-180; deltas must wrap, not wrap the long way round the globe.
        val line = listOf(LngLat(179.90, 0.00), LngLat(179.99, 0.02), LngLat(-179.92, 0.00), LngLat(-179.83, -0.02))
        val out = RouteSmoothing.smooth(line, cumulative(line))
        assertTrue(out.line.all { it.lon in -180.0..180.0 && it.lon.isFinite() && it.lat.isFinite() })
        val longest = (0 until out.line.size - 1).maxOf { haversine(out.line[it], out.line[it + 1]) }
        assertTrue("no globe-spanning leg (longest $longest m)", longest < 50_000.0)
        assertEquals(line.first(), out.line.first())
        assertEquals(line.last(), out.line.last())
    }

    @Test
    fun veryShortSegmentsAreNotSubdivided() {
        // A bend made of sub-metre segments: nothing to de-facet, leave it alone.
        val line = listOf(LngLat(114.00000, 22.5), LngLat(114.00003, 22.500001), LngLat(114.00006, 22.5))
        val out = smooth(line)
        assertEquals(line.size, out.line.size)
    }
}
