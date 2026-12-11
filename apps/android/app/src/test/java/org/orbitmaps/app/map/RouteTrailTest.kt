package org.orbitmaps.app.map

import org.json.JSONObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.orbitmaps.app.geo.LngLat
import org.orbitmaps.app.geo.cumulative
import org.orbitmaps.app.lanes.BrunnelRun
import org.orbitmaps.app.lanes.Brunnels
import kotlin.random.Random

/** The route cut into cells under the car ([RouteTrail]), what the map draws of them ([TrailPlan]) and their gradients. */
class RouteTrailTest {
    /** A straight line east, 2 km, a point every 100 m. */
    private val line = (0..20).map { LngLat(4.85 + it * 0.0014735, 52.37) }
    private val cum = cumulative(line)
    private val length = cum.last()

    /** Ground, a bridge over points 5-8, ground, a tunnel over 12-14, ground. */
    private val levels = RouteLevels.runs(Brunnels(listOf(BrunnelRun(5, 8, true), BrunnelRun(12, 14, false)), 20), cum)
    private val trail = RouteTrail.of(cum, levels) { m -> if (m < 1_000) 0x35A46B else 0xDD7C3C }

    // ---- Cells -------------------------------------------------------------------

    @Test
    fun cellsCoverTheRouteEndToEndOnOneLevelEach() {
        val cells = trail.cells
        assertEquals(0.0, cells.first().start, 0.0)
        assertEquals(length, cells.last().end, 1e-9)
        for ((a, b) in cells.zipWithNext()) assertEquals(a.end, b.start, 1e-9)
        for (c in cells) {
            val run = levels.single { c.start >= it.start - 1e-9 && c.end <= it.end + 1e-9 }
            assertEquals(run.level, c.level)
            assertTrue(c.length >= RouteTrail.MIN_CELL_M)
            // About 100 m (a sliver at a level's end joins its neighbour).
            assertTrue(c.length <= RouteTrail.CELL_M + RouteTrail.MIN_CELL_M || c.level == RouteLevel.TUNNEL)
        }
        // The tunnel (200 m) is one cell, so the grey's dashes start where the dashed tunnel line's do.
        val tunnel = cells.filter { it.level == RouteLevel.TUNNEL }
        assertEquals(1, tunnel.size)
        assertEquals(cum[12], tunnel[0].start, 1e-6)
        assertEquals(cum[14], tunnel[0].end, 1e-6)
    }

    @Test
    fun everyCellBoundaryIsASeeThroughStretchBoundary() {
        // A long route: the see-through grid is coarser than 20 m, and the cells lie on it.
        for (total in listOf(900.0, 31_234.5, 300_000.0)) {
            val runs = listOf(
                LevelRun(0.0, total * 0.3, RouteLevel.GROUND),
                LevelRun(total * 0.3, total * 0.31, RouteLevel.TUNNEL),
                LevelRun(total * 0.31, total, RouteLevel.GROUND),
            )
            val grid = RouteLevels.xrayStep(total)
            val stretches = runs.flatMap { r -> RouteLevels.cells(r.start, r.end, grid) }.flatMap { listOf(it.first, it.second) }
            for (c in RouteTrail.cuts(total, runs)) {
                for (edge in listOf(c.start, c.end)) assertTrue("$edge on a ${grid} m grid", stretches.any { kotlin.math.abs(it - edge) < 1e-6 })
            }
        }
    }

    @Test
    fun slivers() {
        assertEquals(listOf(0.0 to 100.0, 100.0 to 203.0), RouteTrail.joinSlivers(listOf(0.0 to 100.0, 100.0 to 200.0, 200.0 to 203.0)))
        assertEquals(listOf(197.0 to 300.0, 300.0 to 400.0), RouteTrail.joinSlivers(listOf(197.0 to 200.0, 200.0 to 300.0, 300.0 to 400.0)))
        // A run shorter than a sliver stays (a cell never crosses a level).
        assertEquals(listOf(0.0 to 2.0), RouteTrail.joinSlivers(listOf(0.0 to 2.0)))
    }

    @Test
    fun theDrivenPartsSourceIsOneFeaturePerCell() {
        val fs = JSONObject(RouteTrail.geoJson(line, cum, trail)).getJSONArray("features")
        assertEquals(trail.cells.size, fs.length())
        for (i in 0 until fs.length()) {
            val p = fs.getJSONObject(i).getJSONObject("properties")
            assertEquals(i, p.getInt(RouteTrail.INDEX))
            assertEquals(trail.cells[i].level.code, p.getString(RouteLevels.LEVEL))
        }
        assertEquals(RouteExtras.EMPTY, RouteTrail.geoJson(line.take(1), doubleArrayOf(0.0), RouteTrail.EMPTY))
    }

    @Test
    fun theSeeThroughStretchesKnowTheirCell() {
        val xray = JSONObject(RouteLevels.xrayGeoJson(line, cum, levels) { 0x35A46B }).getJSONArray("features")
        assertTrue(xray.length() > 0)
        for (i in 0 until xray.length()) {
            val f = xray.getJSONObject(i)
            val c = f.getJSONObject("geometry").getJSONArray("coordinates")
            fun m(k: Int) = (c.getJSONArray(k).getDouble(0) - line.first().lon) / (line.last().lon - line.first().lon) * length
            val cell = trail.cells[f.getJSONObject("properties").getInt(RouteLevels.CELL)]
            assertTrue(m(0) >= cell.start - 0.5 && m(c.length() - 1) <= cell.end + 0.5)
            assertTrue(cell.level != RouteLevel.RAISED)
        }
        // Their colours, in the cell, from where each starts.
        val first = trail.cells.first()
        assertEquals(0x35A46B, first.xrayColor.single())
        assertTrue(trail.cells.filter { it.level == RouteLevel.RAISED }.all { it.xrayAt.isEmpty() })
    }

    @Test
    fun cellAtFindsTheCarsCell() {
        assertEquals(0, trail.cellAt(-5.0))
        assertEquals(0, trail.cellAt(0.0))
        assertEquals(1, trail.cellAt(trail.cells[1].start))
        assertEquals(trail.cells.size - 1, trail.cellAt(length))
        assertEquals(trail.cells.size - 1, trail.cellAt(length + 50))
        assertEquals(-1, RouteTrail.EMPTY.cellAt(10.0))
        assertEquals(0.25, TrailCell(100.0, 200.0, RouteLevel.GROUND, DoubleArray(0), IntArray(0)).progress(125.0), 1e-12)
    }

    // ---- The plan ----------------------------------------------------------------
    // Here the map draws every change at once (TrailHandoverTest plays it MapLibre's delays).

    /** [d] to the plan, given to the map and drawn by it at once. */
    private fun TrailPlan.drive(d: Double): Boolean {
        val changed = update(d)
        sent(0)
        repeat(TrailPlan.FULL_FRAMES) { if (rendered(true, 0)) sent(0) }
        return changed
    }

    /** How far the plan draws grey, and whether all of [0, that] is grey: the cells before [TrailPlan.done] and the slots' grey. */
    private fun greyReach(p: TrailPlan): Pair<Double, Boolean> {
        val spans = ArrayList<Pair<Double, Double>>()
        if (p.done > 0) spans.add(0.0 to trail.cells[p.done - 1].end)
        for (s in 0 until TrailPlan.SLOTS) {
            val c = trail.cells.getOrNull(p.slotCell[s]) ?: continue
            if (p.greyTo[s] > c.start) spans.add(c.start to minOf(p.greyTo[s], c.end))
        }
        var reach = 0.0
        var whole = true
        for ((a, b) in spans.sortedBy { it.first }) {
            if (a > reach + 1e-6) whole = false
            reach = maxOf(reach, b)
        }
        return reach to whole
    }

    @Test
    fun theGreyEndsExactlyUnderTheCarFrameByFrame() {
        val p = TrailPlan(trail)
        // Before the trip: nothing grey, every see-through stretch.
        assertEquals(0, p.done)
        assertEquals(-1, p.ahead)
        assertEquals(0.0, greyReach(p).first, 0.0)
        var d = 0.0
        // 22 km/h at 30 frames a second, the whole route.
        while (d < length) {
            p.drive(d)
            val (reach, whole) = greyReach(p)
            assertEquals("grey at $d m", d, reach, TrailPlan.MIN_STEP_M)
            assertTrue("never past the car at $d m", reach <= d + 1e-9)
            assertTrue("no gap behind the car at $d m", whole)
            // The see-through line: its own stretches after the car's cell, the car's cell from the car on.
            assertEquals(trail.cellAt(d), p.ahead)
            d += 22 / 3.6 / 30
        }
    }

    @Test
    fun theCellsAheadAreArmedSoEnteringOneChangesNoFilter() {
        val p = TrailPlan(trail)
        p.drive(10.0)
        // Armed with the next cells, drawing nothing: no grey, no see-through.
        for (k in 1..2) {
            val s = p.slotCell.indexOf(k)
            assertTrue(s >= 0)
            assertEquals(trail.cells[k].start, p.greyTo[s], 0.0)
            assertEquals(trail.cells[k].end, p.xrayFrom[s], 0.0)
        }
        // Into the next: the same slots hold the same cells, only where their grey ends moved.
        val before = p.slotCell.toList()
        assertTrue(p.update(trail.cells[1].start + 1))
        assertEquals(before, p.slotCell.toList())
        assertEquals(1, p.done)
        assertEquals(trail.cells[1].start + 1, p.greyTo[p.slotCell.indexOf(1)], 0.0)
        assertEquals(trail.cells[0].end, p.greyTo[p.slotCell.indexOf(0)], 0.0)
    }

    @Test
    fun aCarStandingStillChangesNothing() {
        val p = TrailPlan(trail)
        assertTrue(p.drive(123.0))
        assertTrue(p.drive(123.4)) // 0.4 m on
        assertFalse(p.update(123.4))
        assertFalse(p.update(123.4 + TrailPlan.MIN_STEP_M / 2))
        assertFalse(p.update(Double.NaN))
        assertTrue(p.update(124.0))
        assertFalse(TrailPlan(RouteTrail.EMPTY).update(10.0))
        // No filter waits: frames cost nothing.
        assertFalse(p.rendered(true, 0))
    }

    @Test
    fun aJumpOrAStepBackNeverGreysAhead() {
        val rnd = Random(7)
        val p = TrailPlan(trail)
        var d = 300.0
        repeat(2_000) {
            d = (d + rnd.nextDouble(-40.0, 60.0)).coerceIn(0.0, length)
            p.drive(d)
            val (reach, whole) = greyReach(p)
            assertTrue("never past the car at $d m", reach <= d + 1e-9)
            assertEquals(d, reach, TrailPlan.MIN_STEP_M)
            assertTrue(whole)
            assertEquals(d, p.greyEnd, TrailPlan.MIN_STEP_M)
        }
        // Back to the start (a new trip on this route): nothing grey.
        p.drive(0.0)
        assertEquals(0, p.done)
        assertEquals(0.0, greyReach(p).first, 0.0)
        // To the very end: all of it.
        p.drive(length + 10)
        assertEquals(length, greyReach(p).first, 1e-9)
    }

    @Test
    fun theSeeThroughLineInTheCarsCellStartsAtTheCar() {
        val p = TrailPlan(trail)
        val d = trail.cells[3].start + 30
        p.drive(d)
        val s = p.slotCell.indexOf(3)
        assertEquals(d, p.xrayFrom[s], 0.0)
        assertEquals(3, p.ahead)
    }

    // ---- Gradients -----------------------------------------------------------------

    private val cell = TrailCell(1_000.0, 1_100.0, RouteLevel.GROUND, doubleArrayOf(1_000.0, 1_040.0, 1_080.0), intArrayOf(0x111111, 0x222222, 0x333333))
    private val grey = 0xFF4B5563.toInt()

    @Test
    fun theGreyStepsToNothingAtTheCar() {
        val g = TrailGradient.grey(cell, 1_025.0, grey)
        assertEquals(grey, g.first)
        assertArrayEquals(doubleArrayOf(0.25), g.at, 1e-12)
        assertArrayEquals(intArrayOf(TrailGradient.CLEAR), g.colors)
        // Nothing yet, all of it, no cell: one colour, still with a step.
        for ((to, c) in listOf(1_000.0 to TrailGradient.CLEAR, 900.0 to TrailGradient.CLEAR, 1_100.0 to grey, 5_000.0 to grey)) {
            val f = TrailGradient.grey(cell, to, grey)
            assertEquals(c, f.first)
            assertEquals(1, f.at.size)
            assertEquals(c, f.colors.single())
        }
        assertEquals(TrailGradient.CLEAR, TrailGradient.grey(null, 0.0, grey).first)
    }

    @Test
    fun whileNavigatingTheSeeThroughIsTheOneRouteColourFromTheCar() {
        val ink = 0x4A3AFF
        // Mid-cell: nothing up to the car, then the route colour to the cell's end (no speed colours).
        val x = TrailGradient.xray(cell, 1_050.0, ink)
        assertEquals(TrailGradient.CLEAR, x.first)
        assertArrayEquals(doubleArrayOf(0.5), x.at, 1e-12)
        assertArrayEquals(intArrayOf(0xFF4A3AFF.toInt()), x.colors)
        // From the cell's start: all of it in the route colour; past its end or on a bridge: nothing.
        assertEquals(0xFF4A3AFF.toInt(), TrailGradient.xray(cell, 990.0, ink).first)
        assertEquals(TrailGradient.CLEAR, TrailGradient.xray(cell, 1_100.0, ink).first)
        assertEquals(TrailGradient.CLEAR, TrailGradient.xray(TrailCell(0.0, 10.0, RouteLevel.RAISED, DoubleArray(0), IntArray(0)), 0.0, ink).first)
        // The driven grey ends where the route colour starts: the split is the same, only the colour ahead differs.
        val g = TrailGradient.grey(cell, 1_050.0, grey)
        assertArrayEquals(g.at, x.at, 1e-12)
    }

    @Test
    fun theSeeThroughStepsFromNothingToItsColoursAtTheCar() {
        // In the second colour: nothing, then the second and third colours.
        val x = TrailGradient.xray(cell, 1_050.0)
        assertEquals(TrailGradient.CLEAR, x.first)
        assertArrayEquals(doubleArrayOf(0.5, 0.8), x.at, 1e-12)
        assertArrayEquals(intArrayOf(0xFF222222.toInt(), 0xFF333333.toInt()), x.colors)
        // From the cell's start: all its colours.
        val all = TrailGradient.xray(cell, 1_000.0)
        assertEquals(0xFF111111.toInt(), all.first)
        assertArrayEquals(doubleArrayOf(0.4, 0.8), all.at, 1e-12)
        // At its end, or a raised cell (no see-through line): nothing.
        assertEquals(TrailGradient.CLEAR, TrailGradient.xray(cell, 1_100.0).first)
        assertEquals(TrailGradient.CLEAR, TrailGradient.xray(TrailCell(0.0, 10.0, RouteLevel.RAISED, DoubleArray(0), IntArray(0)), 0.0).first)
        // Always a step, ascending, inside the cell.
        for (from in listOf(990.0, 1_000.0, 1_039.9, 1_040.0, 1_079.0, 1_099.0)) {
            val s = TrailGradient.xray(cell, from)
            assertTrue(s.at.isNotEmpty())
            assertTrue(s.at.toList().zipWithNext().all { (a, b) -> a < b })
            assertTrue(s.at.all { it > 0 && it <= 1 })
        }
    }
}
