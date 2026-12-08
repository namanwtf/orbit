package org.orbitmaps.app.map

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.orbitmaps.app.geo.LngLat
import org.orbitmaps.app.geo.cumulative
import org.orbitmaps.app.lanes.BrunnelRun
import org.orbitmaps.app.lanes.Brunnels
import kotlin.random.Random

/**
 * The hand-over of the car's cell between the driven part's slots ([TrailPlan]) against MapLibre's
 * delays ([LaggyMap]): a filter shows frames after it is set, a gradient at once. Whatever the
 * delay, no frame may show a stretch behind the car that is neither grey whole nor grey in a
 * slot, nor grey past the car. Seen on the emulator at 4x, animations off (one update per fix),
 * just after the night to day style reload: a short stretch behind the car not grey.
 */
class TrailHandoverTest {
    /** A straight line east, 6 km, a point every 100 m: ground, a bridge, ground, a tunnel, ground. */
    private val line = (0..60).map { LngLat(4.85 + it * 0.0014735, 52.37) }
    private val cum = cumulative(line)
    private val length = cum.last()
    private val levels = RouteLevels.runs(Brunnels(listOf(BrunnelRun(15, 19, true), BrunnelRun(32, 35, false)), 60), cum)
    private val trail = RouteTrail.of(cum, levels) { m -> if (m < 3_000) 0x35A46B else 0xDD7C3C }

    /** The car as drawn may be this far ahead of where the plan last moved the grey (TrailPlan.MIN_STEP_M). */
    private val tol = TrailPlan.MIN_STEP_M + 1e-6

    /** A drive played frame by frame (30 a second) to a [LaggyMap], with the worst it drew. */
    private inner class Drive(val port: LaggyMap.Port, val lag: Int, val stale: Int = 0) {
        val map = LaggyMap(trail, port, lag, stale)

        /** Checked from this frame on: the trip's start, before its first filters can have been drawn, is not a hand-over. */
        private var from = Int.MAX_VALUE
        var car = 0.0
            private set
        var gapFrames = 0
        var worstGap = 0.0
        var worstPast = 0.0
        var first: String? = null

        val nowMs: Long get() = map.nowMs

        /** One frame; [to]: the car moved there (a fix, or a frame of the gliding camera). */
        fun frame(to: Double? = null) {
            if (to != null) {
                if (from == Int.MAX_VALUE) from = map.frame + lag + stale + TrailPlan.FULL_FRAMES + 1
                car = to.coerceIn(0.0, length)
                if (port.update(car, nowMs)) map.apply()
            }
            map.render()
            if (!map.drawsRoute || map.frame <= from) return
            val gap = LaggyMap.gap(map.renderedSpans, car - tol)
            val past = LaggyMap.past(map.renderedSpans, car + tol)
            if (gap > 0) {
                gapFrames++
                if (first == null) first = "frame ${map.frame - 1}: ${"%.1f".format(gap)} m not grey behind the car at ${"%.1f".format(car)} m (cell ${trail.cellAt(car)})"
            }
            worstGap = maxOf(worstGap, gap)
            worstPast = maxOf(worstPast, past)
        }

        /** Drives on, one fix every 250 ms of [step] metres, for [frames] frames (or to the end). */
        fun fixes(frames: Int, step: () -> Double) {
            repeat(frames) {
                val fix = (map.frame * 1000 / 30) / 250 != ((map.frame + 1) * 1000 / 30) / 250
                frame(if (fix) car + step() else null)
            }
        }

        fun assertClean(what: String) {
            assertEquals("$what: frames with a stretch behind the car not grey (first: $first)", 0, gapFrames)
            assertEquals("$what: grey past the car", 0.0, worstPast, 0.0)
        }
    }

    @Test
    fun aDriveAt4xOneUpdatePerFixNeverLeavesAStretchBehindTheCarUncovered() {
        // 4x simulated on a motorway: 30-36 m per fix, four fixes a second, the whole route.
        for (stale in 0..2) {
            for (lag in listOf(1, 2, 4)) {
                val rnd = Random(lag * 10 + stale)
                val drive = Drive(CurrentPlan(trail), lag, stale)
                drive.fixes(1_600) { rnd.nextDouble(30.0, 36.0) }
                assertTrue(drive.car >= length)
                drive.assertClean("lag $lag, stale $stale")
            }
        }
    }

    @Test
    fun aMapThatDrawsOnlyAtFixesAndNeverFullyStillGreysUpToTheCarFromTheStart() {
        // The emulator with animations off at 4x: one frame per fix, tiles always on their way.
        for ((lag, reloadAt) in listOf(1 to -1, 2 to -1, 1 to 30, 2 to 41)) {
            val rnd = Random(lag + reloadAt)
            val drive = Drive(CurrentPlan(trail), lag)
            drive.map.msPerFrame = 250.0
            drive.map.neverFully = true
            // From the trip's start: the car's cell grey up to the car once its slot is drawn.
            drive.frame(10.0)
            repeat(lag) { drive.frame() }
            assertEquals(0.0, LaggyMap.gap(drive.map.renderedSpans, drive.car - tol), 1e-9)
            repeat(200) {
                if (it == reloadAt) drive.map.reload(dataFrames = 4)
                drive.frame(drive.car + rnd.nextDouble(30.0, 36.0))
            }
            drive.assertClean("one frame per fix, lag $lag, reload at $reloadAt")
        }
    }

    @Test
    fun aStyleReloadMidDriveLeavesNoStretchBehindTheCarUncovered() {
        // The night to day switch: new layers, the route's data laid out again for up to a second
        // (no route drawn), then MapLibre busy with the new style's tiles, filters 400 ms late, for
        // five seconds; or the route's data 1.5 s, then filters 200 ms late. At 4x on a motorway
        // the car crosses a cell in 0.7 s. (Should MapLibre take longer than the car needs to cross
        // about two cells to show a filter, the car's cell can still miss its grey for a moment.)
        for (stale in 0..2) {
            for ((data, busy) in listOf(15 to 12, 30 to 12, 45 to 6)) {
                for (at in 80..200 step 7) {
                    val rnd = Random(at * 7 + data + stale)
                    val drive = Drive(CurrentPlan(trail), lag = 2, stale = stale)
                    drive.fixes(at) { rnd.nextDouble(30.0, 36.0) }
                    drive.map.reload(dataFrames = data)
                    drive.map.lag = busy
                    drive.fixes(150) { rnd.nextDouble(30.0, 36.0) }
                    drive.map.lag = 2
                    drive.fixes(600) { rnd.nextDouble(30.0, 36.0) }
                    drive.assertClean("reload at frame $at, data $data frames, busy $busy, stale $stale")
                }
            }
        }
    }

    @Test
    fun aFixThatCrossesIntoTheNextCellSoonAfterTheLastChangesOnlyGradients() {
        val port = CurrentPlan(trail)
        val drive = Drive(port, lag = 3)
        val c = trail.cells
        drive.frame(c[2].start + 5)
        repeat(8) { drive.frame() }
        drive.frame(c[3].start + 5) // into cell 3
        repeat(8) { drive.frame() } // 270 ms
        val before = port.plan.slotCell.toList()
        drive.frame(c[3].start + 45) // not half way
        repeat(8) { drive.frame() }
        drive.frame(c[4].start + 20) // into cell 4, 540 ms after entering cell 3
        // Cell 4 was armed ahead of time: the slots hold the cells they held.
        assertTrue(before.contains(4))
        repeat(20) { drive.frame() }
        drive.assertClean("one boundary")
    }

    @Test
    fun aFixThatJumpsOverACellGreysItAtOnce() {
        for (lag in listOf(2, 6)) {
            val port = CurrentPlan(trail)
            val drive = Drive(port, lag)
            val c = trail.cells
            drive.frame(c[5].start + 10)
            repeat(30) { drive.frame() }
            // Straight from cell 5 into cell 7: cell 6, armed, turns all grey in the next frame.
            drive.frame(c[7].start + 10)
            assertEquals(7, port.plan.done)
            repeat(30) { drive.frame() }
            drive.frame(c[9].start + 30)
            repeat(30) { drive.frame() }
            drive.assertClean("two boundaries, lag $lag")
        }
    }

    @Test
    fun filtersThatShowFramesLateNeverLeaveAStretchUncoveredWhileTheCameraGlides() {
        // Animations on: the grey follows the car every frame, 4x on a motorway (4.8 m a frame).
        for (lag in listOf(1, 2, 4, 8, 12)) {
            val drive = Drive(CurrentPlan(trail), lag, stale = 2)
            while (drive.car < length) drive.frame(drive.car + 4.8)
            repeat(30) { drive.frame() }
            drive.assertClean("lag $lag frames")
        }
    }

    @Test
    fun jumpsForwardOfAnyLengthNeverGreyPastTheCarAndAllIsGreyOnceItStands() {
        val rnd = Random(5)
        val drive = Drive(CurrentPlan(trail), lag = 3, stale = 1)
        var d = 300.0
        while (d < length - 400) {
            if (rnd.nextInt(4) == 0) d += rnd.nextDouble(0.0, 420.0)
            drive.map.lag = rnd.nextInt(1, 7)
            drive.frame(d)
            assertEquals("grey past the car at ${drive.car} m", 0.0, drive.worstPast, 0.0)
        }
        // Standing still, everything behind it ends up grey.
        repeat(80) { drive.frame() }
        assertEquals(0.0, LaggyMap.gap(drive.map.renderedSpans, drive.car - tol), 1e-9)
    }

    @Test
    fun goingBackTheSlotsNeverGreyPastTheCarAndAllIsGreyOnceItStands() {
        // A step back leaves the done filter's last cells grey until it shows (a filter); the slots,
        // whatever cell their layers still draw, never grey past the car.
        val rnd = Random(11)
        val drive = Drive(CurrentPlan(trail), lag = 3, stale = 1)
        var d = 600.0
        repeat(3_000) {
            if (rnd.nextInt(4) == 0) d = (d + rnd.nextDouble(-60.0, 150.0)).coerceIn(0.0, length)
            drive.map.lag = rnd.nextInt(1, 7)
            drive.frame(d)
            assertEquals("slot grey past the car at frame $it", 0.0, LaggyMap.past(drive.map.renderedSlotSpans, drive.car + tol), 0.0)
        }
        repeat(80) { drive.frame() }
        assertEquals(0.0, LaggyMap.gap(drive.map.renderedSpans, drive.car - tol), 1e-9)
        assertEquals(0.0, LaggyMap.past(drive.map.renderedSpans, drive.car + tol), 0.0)
    }

    // ---- The plan's bookkeeping, step by step ---------------------------------------

    private val n = TrailPlan.SLOTS

    /** The test's clock, in milliseconds. */
    private var t = 0L

    private fun TrailPlan.send() = sent(t)

    /** One frame reported, [ms] after the last ([fully] or not), as MapLibre's frame listener would. */
    private fun TrailPlan.frame(fully: Boolean, ms: Long = 33): Boolean {
        t += ms
        return rendered(fully, t)
    }

    /** Reports [n] frames to [plan] ([fully] or not), 33 ms apart. */
    private fun frames(plan: TrailPlan, n: Int, fully: Boolean): Boolean {
        var asked = false
        repeat(n) { if (plan.frame(fully)) asked = true }
        return asked
    }

    /** Frames 33 ms apart that take less than [TrailPlan.SETTLE_MS]. */
    private val framesUnderSettle = (TrailPlan.SETTLE_MS / 33 - 1).toInt()

    @Test
    fun aCellLeftBehindKeepsItsSlotAllGreyUntilTheMapHasDrawnItInTheDoneFilter() {
        val plan = TrailPlan(trail)
        val c = trail.cells
        plan.update(c[0].start + 10)
        plan.send()
        frames(plan, TrailPlan.FULL_FRAMES, fully = true)
        // The car's cell and the ones after it, armed.
        assertEquals((0 until n).toList(), plan.slotCell.sorted())
        val first = plan.slotCell.indexOf(0)
        assertEquals(c[0].start + 10, plan.greyTo[first], 0.0)

        // Into cell 1: gradients only.
        assertTrue(plan.update(c[1].start + 1))
        assertEquals((0 until n).toList(), plan.slotCell.sorted())
        assertEquals(1, plan.done)
        assertEquals(c[0].end, plan.greyTo[first], 0.0)
        plan.send()
        // While no frame shows the new done filter, cell 0 keeps its slot, all grey.
        assertFalse(frames(plan, framesUnderSettle, fully = false))
        assertEquals(0, plan.slotCell[first])
        assertEquals(c[0].end, plan.greyTo[first], 0.0)
        // A full frame: the slot takes the cell after the armed ones, drawing nothing yet.
        assertTrue(plan.frame(true))
        assertEquals(n, plan.slotCell[first])
        assertEquals(c[n].start, plan.greyTo[first], 0.0)
        assertEquals(c[n].end, plan.xrayFrom[first], 0.0)
    }

    @Test
    fun aFullFrameCountsOnlyOnceTheFramesUnderWayBeforeTheChangeAreReported() {
        val plan = TrailPlan(trail)
        val c = trail.cells
        plan.update(c[0].start + 10)
        plan.send()
        frames(plan, TrailPlan.FULL_FRAMES, fully = true)
        plan.update(c[1].start + 1)
        plan.send()
        val first = plan.slotCell.indexOf(0)
        assertFalse(frames(plan, TrailPlan.FULL_FRAMES - 1, fully = true))
        assertEquals(0, plan.slotCell[first])
        assertTrue(plan.frame(true))
        assertEquals(n, plan.slotCell[first])
    }

    @Test
    fun withNoFrameRenderedFullyAFilterCountsAsShownAfterSettleMs() {
        val plan = TrailPlan(trail)
        val c = trail.cells
        plan.update(c[0].start + 10)
        plan.send()
        frames(plan, framesUnderSettle + 2, fully = false)
        plan.update(c[1].start + 1)
        plan.send()
        val first = plan.slotCell.indexOf(0)
        assertFalse(frames(plan, framesUnderSettle, fully = false))
        assertEquals(0, plan.slotCell[first])
        assertTrue(plan.frame(false, ms = TrailPlan.SETTLE_MS - framesUnderSettle * 33L))
        assertEquals(n, plan.slotCell[first])
    }

    @Test
    fun theClockAloneShowsNothingBeforeTheChangeHasBeenRendered() {
        // A map that drew no frame since the change (the screen held still): however long ago, not drawn.
        val plan = TrailPlan(trail)
        val c = trail.cells
        plan.update(c[0].start + 10)
        plan.send()
        frames(plan, TrailPlan.FULL_FRAMES, fully = true)
        plan.update(c[1].start + 1)
        plan.send()
        val first = plan.slotCell.indexOf(0)
        assertFalse(plan.frame(false, ms = 10 * TrailPlan.SETTLE_MS))
        assertFalse(plan.frame(false, ms = 10 * TrailPlan.SETTLE_MS))
        assertEquals(0, plan.slotCell[first])
        assertTrue(plan.frame(false))
        assertEquals(n, plan.slotCell[first])
    }

    @Test
    fun aNewStyleStartsFromLayersThatDrawNothing() {
        val plan = TrailPlan(trail)
        val c = trail.cells
        plan.update(c[0].start + 10)
        plan.send()
        frames(plan, TrailPlan.FULL_FRAMES, fully = true)
        plan.update(c[1].start + 1)
        plan.send()
        frames(plan, TrailPlan.FULL_FRAMES, fully = true)
        assertEquals((1..n).toList(), plan.slotCell.sorted())
        plan.update(c[2].start + 1)
        // The reload: the done filter the new layers draw is none until they have been given the plan
        // and drawn it, so cell 1 keeps its slot, all grey.
        plan.restyled()
        plan.send()
        val s1 = plan.slotCell.indexOf(1)
        assertTrue(s1 >= 0)
        assertEquals(c[1].end, plan.greyTo[s1], 0.0)
        assertFalse(frames(plan, TrailPlan.FULL_FRAMES - 1, fully = true))
        assertEquals(1, plan.slotCell[s1])
        assertTrue(plan.frame(true))
        assertEquals(n + 1, plan.slotCell[s1])
    }

    @Test
    fun aSlotThatMayStillDrawACellAheadGreysNothingUntilItsOwnCellIsDrawn() {
        val plan = TrailPlan(trail)
        val c = trail.cells
        plan.update(c[4].start + 10)
        plan.send()
        frames(plan, TrailPlan.FULL_FRAMES, fully = true)
        assertEquals((4 until 4 + n).toList(), plan.slotCell.sorted())
        // Back into cell 3: the slot of the last cell (out of reach now) takes it, but its layer draws that cell until then.
        val s = plan.slotCell.indexOf(3 + n)
        plan.update(c[3].start + 50)
        plan.send()
        assertEquals(3, plan.slotCell[s])
        assertEquals(c[3].start, plan.greyTo[s], 0.0)
        assertEquals(c[3].end, plan.xrayFrom[s], 0.0)
        // The cells after, ahead now, grey nothing.
        for (k in 4 until 3 + n) assertEquals(c[k].start, plan.greyTo[plan.slotCell.indexOf(k)], 0.0)
        frames(plan, TrailPlan.FULL_FRAMES, fully = true)
        assertEquals(c[3].start + 50, plan.greyTo[s], 0.0)
        assertEquals(c[3].start + 50, plan.xrayFrom[s], 0.0)
    }
}
