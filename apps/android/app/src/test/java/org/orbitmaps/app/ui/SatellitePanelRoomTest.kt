package org.orbitmaps.app.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The satellite panel the user opens from the turn card's chip during a trip
 * ([PriorityFit.plan] with the panel as the column's fill child): it is shown
 * whenever there is a usable room under the turn card, at its own height when
 * that fits and scrolling in the room otherwise, never left out only because
 * the trip's turn card (distance, instruction, road, lanes, "Then") is taller
 * than the "Starting…" card before it. Sizes in dp, as measured on the real
 * composables (HudLayoutTest).
 */
class SatellitePanelRoomTest {
    private val layout = HudLayout(1f)
    private val gap = 8
    private val min = PriorityFit.MIN_FILL_DP

    // Pill, speed circle, limit pill with the next-limit callout above it, map buttons (HudLayoutTest).
    private val pillH = 64f
    private val speed = 64f
    private val roadLimitW = 190f
    private val roadLimitH = 86f

    /** The satellite panel with its sky plot, table and foot (HudLayoutTest's 260 dp). */
    private val panel = 260

    private val camera = 0
    private val junction = 1
    private val sat = 2
    private val highway = 3

    /** The alert column's box and the speed circle's reserve on a [w]x[h] portrait screen with a [turnH] turn card. */
    private fun column(w: Float, h: Float, turnH: Float): Pair<Int, Int> {
        val f = layout.frame(w, h, turnH, pillH, speed, speed, 48f, 106f, roadLimitW, roadLimitH, wideStack = true)
        return f.stackBox.h.toInt() to (speed + layout.gap).toInt()
    }

    /** Heights with the panel as the fill child (null); [fill] gives it min(natural, room) as a scrolling panel does. */
    private fun plan(fixed: Map<Int, Int>, box: Int, reserve: Int, natural: Int = panel): Map<Int, Int> {
        val prio = listOf(camera, sat, junction, highway)
        val heights = prio.map { p -> if (p == sat) null else fixed[p] ?: 0 }
        val shown = PriorityFit.plan(heights, prio, box, reserve, gap, min) { _, room -> minOf(natural, room) }
        // Back to priorities, for readable assertions.
        return shown.mapKeys { prio[it.key] }
    }

    @Test
    fun navigatingThePanelOpensWhereTheOldPickLeftItOut() {
        // 360x640 phone (568 dp inside the bars), a trip's turn card with lanes and a "Then" pill.
        val (box, reserve) = column(360f, 568f, 230f)
        // Before: the panel (260 dp) was left out of the room under the turn card, so a tap on the chip
        // only lit the chip up.
        assertFalse(PriorityFit.pick(listOf(panel), listOf(sat), box - reserve, gap).contains(0))
        // Now it is shown, scrolling in the room it has.
        val shown = plan(emptyMap(), box, reserve)
        val h = shown[sat]
        assertTrue("panel shown in a $box dp column", h != null && h >= min)
        assertTrue(h!! <= box)
    }

    @Test
    fun overTheLimitTheExpandedSpeedMeterNoLongerPushesThePanelOut() {
        // A 393x780 dp phone (inside the bars), a turn card with a "Then" pill, riding over an estimated
        // limit: the red speed meter with its average-speed and distance rows (148 dp, as on the emulator)
        // is the room kept below the column.
        val f = layout.frame(393f, 780f, 188f, pillH, 76f, 148f, 48f, 106f, roadLimitW, roadLimitH, wideStack = true)
        val box = f.stackBox.h.toInt()
        val reserve = 148 + layout.gap.toInt()
        assertTrue("room $box - $reserve dp is less than the panel", box - reserve < panel)
        assertFalse(PriorityFit.pick(listOf(panel), listOf(sat), box - reserve, gap).contains(0))
        val shown = plan(emptyMap(), box, reserve)
        assertEquals(box - reserve, shown[sat])
    }

    @Test
    fun beforeTheTripAndOnABigPhoneThePanelHasItsOwnHeight() {
        // "Starting…" card, then a Pixel-class phone with a full turn card: room enough, nothing scrolls.
        for ((w, hgt, turn) in listOf(Triple(393f, 803f, 80f), Triple(411f, 866f, 230f))) {
            val (box, reserve) = column(w, hgt, turn)
            assertEquals("on ${w}x$hgt with a $turn dp card", panel, plan(emptyMap(), box, reserve)[sat])
        }
    }

    @Test
    fun landscapeTripStillOpensThePanel() {
        // Landscape 866x411: the column under the turn card in the left column is short; no speed reserve there.
        val f = layout.frame(866f, 411f, 132f, pillH, speed, speed, 48f, 106f, roadLimitW, roadLimitH)
        assertTrue(f.landscape)
        val box = f.stackBox.h.toInt()
        assertTrue("landscape column $box dp is shorter than the panel", box < panel)
        assertEquals(box, plan(emptyMap(), box, 0)[sat])
    }

    @Test
    fun theCameraChipAndJunctionCardStayAndThePanelTakesWhatIsLeft() {
        val shown = plan(mapOf(camera to 72, junction to 150, highway to 90), 400, 72)
        assertEquals(72, shown[camera])
        assertEquals(150, shown[junction])
        // 400 - 72 (speed circle) - 72 - 8 - 150 - 8 = 90 < the minimum: the circle's room is used, the circle waits.
        assertEquals(400 - 72 - 8 - 150 - 8, shown[sat])
        // Nothing is left for the highway card, which comes back when the panel closes.
        assertNull(shown[highway])
    }

    @Test
    fun aShortPanelLeavesTheSpeedCircleItsRoom() {
        // The simulated drive's short note (100 dp) beside a junction card: offered the circle's room as well,
        // it takes only what it needs. A 60 dp note fits beside the circle and keeps its room free.
        val wide = plan(mapOf(junction to 165), 418, 156, natural = 100)
        assertEquals(100, wide[sat])
        val small = plan(mapOf(junction to 165, highway to 60), 418, 156, natural = 60)
        assertEquals(60, small[sat])
        // 418 - 156 - 165 - 8 - 60 - 8 = 21 left beside the circle: the highway card waits, the circle stays.
        assertNull(small[highway])
    }

    @Test
    fun withoutAUsableRoomThePanelWaits() {
        // Even without the speed circle's room there are less than the minimum: left out, as before.
        val shown = plan(mapOf(camera to 72), 72 + gap + min - 1, 0)
        assertEquals(setOf(camera), shown.keys)
    }

    @Test
    fun fixedChildrenAreChosenAsByPick() {
        val heights = listOf(40, 150, 140, 90)
        val prio = listOf(0, 2, 1, 3)
        for (room in listOf(1000, 200, 140, 10)) {
            val planned = PriorityFit.plan(heights, prio, room, 0, gap, min) { _, _ -> error("no fill child") }
            assertEquals("room $room", PriorityFit.pick(heights, prio, room, gap), planned.keys)
            for ((i, h) in planned) assertEquals(heights[i], h)
        }
        // A reserve is kept free as before.
        assertEquals(PriorityFit.pick(heights, prio, 200, gap), PriorityFit.plan(heights, prio, 272, 72, gap, min) { _, _ -> 0 }.keys)
    }
}
