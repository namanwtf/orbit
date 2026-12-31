package org.orbitmaps.app.map

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.orbitmaps.app.geo.LngLat
import org.orbitmaps.app.geo.cumulative
import org.orbitmaps.app.map.TurnArrowSweep.Shot

/** The turn arrow's light sweep ([TurnArrowSweep]): when it runs (twice per turn at most, never a loop) and what it draws. */
class TurnArrowSweepTest {
    /** A line due east from the origin, a point every metre. */
    private val line = List(401) { LngLat(77.2 + it / 97_700.0, 28.6) }
    private val cum = cumulative(line)
    private fun plan() = TurnArrowPlan(line, cum, listOf(ArrowManeuver(200.0, turn = true)), listOf(LevelRun(0.0, cum.last(), RouteLevel.GROUND)))

    /** The sweeps a drive asks for: the car at each of [alongs] metres, the turn at [turnAt]. */
    private fun drive(s: TurnArrowSweep, p: TurnArrowPlan, head: Int, turnAt: Double, alongs: List<Double>) =
        alongs.map { s.next(p, head, turnAt - it) }.filter { it != Shot.NONE }

    @Test
    fun aTurnGetsExactlyTwoSweepsAsItShowsAndWhenNear() {
        val s = TurnArrowSweep()
        val p = plan()
        // The car drives up from 150 m out, a fix every metre, and waits at the turn for a long while.
        val fixes = (0..149).map { it.toDouble() } + List(5_000) { 150.0 }
        assertEquals(listOf(Shot.APPEAR, Shot.NEAR), drive(s, p, 0, 200.0, fixes))
        // Where they fire: the first fix, then the first fix within 60 m.
        val s2 = TurnArrowSweep()
        val at = fixes.withIndex().filter { (_, d) -> s2.next(p, 0, 200.0 - d) != Shot.NONE }.map { it.value }
        assertEquals(listOf(0.0, 140.0), at)
    }

    @Test
    fun itNeverLoopsWhateverTheDistanceDoes() {
        val s = TurnArrowSweep()
        val p = plan()
        // GPS jitter round 60 m, the car stopped there, then backing off and coming on again: still two.
        val jitter = List(2_000) { i -> 200.0 - 60.0 + if (i % 2 == 0) 0.4 else -0.4 }
        val back = (0..100).map { 140.0 - it } + (0..100).map { 40.0 + it }
        assertEquals(listOf(Shot.APPEAR, Shot.NEAR), drive(s, p, 0, 200.0, listOf(100.0) + jitter + back + jitter))
        // A position not known (NaN) asks for nothing.
        assertEquals(Shot.NONE, s.next(p, 0, Double.NaN))
    }

    @Test
    fun anArrowFirstSeenNearGetsOneSweep() {
        val s = TurnArrowSweep()
        assertEquals(listOf(Shot.APPEAR), drive(s, plan(), 0, 200.0, (150..199).map { it.toDouble() }))
    }

    @Test
    fun theNextTurnOrANewRouteStartsAgain() {
        val s = TurnArrowSweep()
        val p = plan()
        assertEquals(2, drive(s, p, 0, 200.0, (0..199).map { it.toDouble() }).size)
        // The next arrow: two more.
        assertEquals(listOf(Shot.APPEAR, Shot.NEAR), drive(s, p, 1, 400.0, (200..399).map { it.toDouble() }))
        // The same turn on a new route (a reroute): two more.
        assertEquals(listOf(Shot.APPEAR, Shot.NEAR), drive(s, plan(), 1, 400.0, (200..399).map { it.toDouble() }))
        // No arrow (past the last turn): nothing; the same arrow seen again after it is new to the schedule.
        assertEquals(Shot.NONE, s.next(null, 1, 10.0))
        assertEquals(Shot.NONE, s.next(p, -1, 10.0))
    }

    @Test
    fun aSweepIsAShortBurstOfFramesEndingEmpty() {
        val p = plan()
        val a = TurnArrows.arrow(p, 0)!!
        val n = TurnArrows.frameCount(TurnArrowSweep.SWEEP_MS, TurnArrowDrawer.FPS) + 1
        val frames = TurnArrowSweep.frames(p, a, a.start, n)
        assertEquals(22, frames.size)
        assertEquals(TurnArrows.EMPTY, frames.last())
        // The band moves from the tail to the head, faint on the fading tail, full on the body; the head lights up at the end.
        val mids = frames.dropLast(1).map { f ->
            val band = features(f).filter { kind(it) == TurnArrowSweep.BAND }
            if (band.isEmpty()) Double.NaN else band.first().getJSONObject("geometry").getJSONArray("coordinates").let { c -> (c.getJSONArray(0).getDouble(0) + c.getJSONArray(c.length() - 1).getDouble(0)) / 2 }
        }
        val seen = mids.filter { it.isFinite() }
        assertTrue(seen.size >= 15)
        assertEquals(seen.sorted(), seen)
        val opacities = frames.dropLast(1).flatMap { f -> features(f).filter { kind(it) == TurnArrowSweep.BAND }.map { it.getJSONObject("properties").getDouble(TurnArrowSweep.OPACITY) } }
        assertTrue(opacities.first() < 0.3)
        assertEquals(1.0, opacities.max(), 1e-9)
        val lit = frames.map { f -> features(f).filter { kind(it) == TurnArrows.HEAD }.maxOfOrNull { it.getJSONObject("properties").getDouble(TurnArrowSweep.LIT) } ?: 0.0 }
        assertEquals(0.0, lit.first(), 1e-9)
        assertTrue(lit.max() > 0.9)
        // The middle of the sweep lights nothing behind the car's cut.
        val cut = TurnArrowSweep.geoJson(p, a, 0.3, from = a.start + 20)
        for (f in features(cut).filter { kind(it) == TurnArrowSweep.BAND }) {
            val x0 = f.getJSONObject("geometry").getJSONArray("coordinates").getJSONArray(0).getDouble(0)
            assertTrue(x0 >= line[(a.start + 20).toInt()].lon - 1e-6)
        }
    }

    private fun features(json: String): List<JSONObject> = JSONObject(json).getJSONArray("features").let { a -> (0 until a.length()).map { a.getJSONObject(it) } }

    private fun kind(f: JSONObject) = f.getJSONObject("properties").getString(TurnArrows.KIND)
}
