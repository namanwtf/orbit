package org.orbitmaps.app.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The HUD layout rules on many screens (dp, inside the system bars): no two
 * parts overlap, nothing leaves the screen, and the parts a driver needs are
 * there on common phones in both orientations.
 */
class HudLayoutTest {
    private val layout = HudLayout(1f)

    // Measured sizes of the real composables (dp): pill, speed circle (and its over-limit pill with
    // the average speed and distance-left rows), the limit and road pill, two map buttons.
    private val pillH = 64f
    private val speedW = 64f
    private val speedH = 64f
    private val overSpeedW = 76f
    private val overSpeedH = 170f
    private val roadLimitW = 190f
    private val roadLimitH = 44f
    private val buttonsW = 48f
    private val buttonsH = 106f

    /** Usable area after status and navigation bars, portrait and landscape. */
    private val screens = listOf(
        320f to 544f, // small old phone
        360f to 568f, // 360x640 dp minus bars
        360f to 640f,
        393f to 803f, // Pixel 7-class
        411f to 843f,
        480f to 800f,
        600f to 912f, // small tablet
        800f to 1232f,
    ).flatMap { (w, h) -> listOf(w to h, h to w) }

    /** Turn card heights: plain, with a lane strip, with lanes and a "Then" row, and absurdly tall. */
    private val turnHeights = listOf(80f, 132f, 170f, 600f)

    private fun frame(
        w: Float,
        h: Float,
        turnH: Float,
        speed: Boolean = true,
        buttons: Boolean = true,
        roadLimit: Boolean = true,
        expanded: Boolean = false,
        stackContent: Float = 0f,
        stackLow: Float = 0f,
    ) = layout.frame(
        w, h, turnH, pillH,
        if (!speed) 0f else if (expanded) overSpeedW else speedW, if (!speed) 0f else if (expanded) overSpeedH else speedH,
        if (buttons) buttonsW else 0f, if (buttons) buttonsH else 0f,
        if (roadLimit) roadLimitW else 0f, if (roadLimit) roadLimitH else 0f,
        stackContentHeight = stackContent, stackLowHeight = stackLow,
    )

    @Test
    fun zonePanelAndOverviewSheetFitWithoutOverlap() {
        // In an average-speed zone the speed slot holds the zone panel (at most 190 dp wide, about
        // 90 dp tall); in the overview the pill's place holds the taller overview sheet.
        for ((w, h) in screens) for ((pill, speedSlotW, speedSlotH) in listOf(Triple(64f, 190f, 90f), Triple(210f, 64f, 160f))) {
            val f = layout.frame(w, h, 132f, pill, speedSlotW, speedSlotH, buttonsW, buttonsH, roadLimitW, roadLimitH)
            val slots = f.slots
            for (s in slots) assertTrue("$s off a ${w}x$h screen", s.inside(w, h))
            for (i in slots.indices) for (j in i + 1 until slots.size) {
                assertFalse("${slots[i]} overlaps ${slots[j]} on ${w}x$h", slots[i].overlaps(slots[j]))
            }
            // Driving through a zone on any phone from 360 dp wide: the panel is on screen.
            if (pill == 64f && minOf(w, h) >= 360f) assertNotNull("zone panel on ${w}x$h", f.speed)
        }
    }

    @Test
    fun nothingOverlapsAndEverythingIsOnScreen() {
        for ((w, h) in screens) for (t in turnHeights) for (speed in listOf(true, false)) for (buttons in listOf(true, false)) for (roadLimit in listOf(true, false)) for (expanded in listOf(true, false)) for (content in listOf(0f, 36f, 150f, 300f)) for (low in listOf(0f, 90f)) {
            val f = frame(w, h, t, speed, buttons, roadLimit, expanded, content, low)
            val slots = f.slots
            for (s in slots) assertTrue("$s off a ${w}x$h screen", s.inside(w, h))
            for (i in slots.indices) for (j in i + 1 until slots.size) {
                assertFalse("${slots[i]} overlaps ${slots[j]} on ${w}x$h, turn $t, stack $content/$low", slots[i].overlaps(slots[j]))
            }
            // The overview fits the route into the free area: no card or rail may cover it.
            for (s in listOfNotNull(f.turn, f.pill, f.rail)) assertFalse("free map area under $s", f.free.overlaps(s))
        }
    }

    @Test
    fun railNeverMeetsTheTurnCardOrThePill() {
        for ((w, h) in screens) for (t in turnHeights) {
            val f = frame(w, h, t)
            val rail = f.rail ?: continue
            assertFalse(rail.overlaps(f.turn))
            assertFalse(rail.overlaps(f.pill))
            if (!f.landscape) {
                assertTrue(rail.y >= f.turn.bottom)
                assertTrue(rail.bottom <= f.pill.y)
            }
        }
    }

    @Test
    fun smallPhoneKeepsTheEssentials() {
        // 360x640 dp phone, 24 dp status bar and 48 dp navigation bar: 360x568 for the HUD.
        val portrait = frame(360f, 568f, 170f)
        assertFalse(portrait.landscape)
        assertNotNull("rail", portrait.rail)
        assertNotNull("speed", portrait.speed)
        assertNotNull("road limit", portrait.roadLimit)
        assertNotNull("buttons", portrait.buttons)
        assertTrue("room for a chip above the speed circle", portrait.stackBox.h >= 40f + layout.gap + speedH)
        assertEquals(portrait.turn.bottom + layout.gap, portrait.stackBox.y, 0.01f)

        val landscape = frame(640f, 336f, 170f)
        assertTrue(landscape.landscape)
        assertNotNull("rail", landscape.rail)
        assertNotNull("speed", landscape.speed)
        assertNotNull("road limit", landscape.roadLimit)
        assertNotNull("buttons", landscape.buttons)
        // Landscape keeps the cards in a left column, leaving the right of the map free.
        assertTrue(landscape.turn.right < 640f / 2)
        assertTrue(landscape.free.w > 200f)
    }

    @Test
    fun turnCardIsCappedSoThePillAlwaysFits() {
        for ((w, h) in screens) {
            val f = frame(w, h, 10_000f)
            assertTrue(f.turn.bottom + layout.gap <= f.pill.y + 0.5f)
        }
    }

    @Test
    fun landscapeSpeedCircleAndLimitPillStayClearOfTheCar() {
        // The follow camera puts the car at 68 % of the height, horizontally centred.
        for ((w, h) in screens) {
            val f = frame(w, h, 132f)
            if (!f.landscape) continue
            val car = Slot(w / 2 - 32f, h * 0.68f - 32f, 64f, 64f)
            f.speed?.let { assertFalse("speed circle covers the car on ${w}x$h", it.overlaps(car)) }
            f.roadLimit?.let { assertFalse("limit pill covers the car on ${w}x$h", it.overlaps(car)) }
        }
    }

    @Test
    fun stackSitsUnderTheTurnCardAndTheSpeedCircleBelowItsContent() {
        // The resting signal pill (about 36 dp): the circle is just below it, near the top.
        val pillOnly = frame(393f, 803f, 132f, stackContent = 36f)
        val speed = pillOnly.speed!!
        assertEquals(layout.margin, speed.x, 0.01f)
        assertEquals(pillOnly.turn.bottom + layout.gap, pillOnly.stack.y, 0.01f)
        assertEquals(36f, pillOnly.stack.h, 0.01f)
        assertEquals(pillOnly.stack.bottom + layout.gap, speed.y, 0.01f)
        // A big panel (satellites, 260 dp) open: the circle moves below it; the panel is first.
        val panel = frame(393f, 803f, 132f, stackContent = 260f)
        assertEquals(pillOnly.stack.y, panel.stack.y, 0.01f)
        assertEquals(panel.stack.bottom + layout.gap, panel.speed!!.y, 0.01f)
        assertTrue(panel.speed.y > speed.y)
        // Over the limit the circle grows downward, never upward: its top stays below the content.
        val grown = frame(393f, 803f, 132f, expanded = true, stackContent = 36f)
        assertEquals(speed.y, grown.speed!!.y, 0.01f)
        assertTrue(grown.speed.bottom > speed.bottom)
        // An empty column: the circle sits right under the turn card.
        val none = frame(393f, 803f, 132f)
        assertEquals(none.turn.bottom + layout.gap, none.speed!!.y, 0.01f)
        assertEquals(0f, none.stack.h, 0.01f)
    }

    @Test
    fun speedCircleStaysAboveTheBottomPinnedPanelAndTheLimitPill() {
        for ((w, h) in screens) {
            val f = frame(w, h, 132f, stackContent = 100f, stackLow = 90f)
            if (f.landscape) {
                assertNull("no bottom-pinned part in landscape", f.stackLow)
                continue
            }
            val low = f.stackLow ?: continue
            assertEquals("pinned panel sits just above the limit pill on ${w}x$h", f.roadLimit!!.y - layout.gap, low.bottom, 0.01f)
            f.speed?.let {
                assertTrue("speed circle over the pinned panel on ${w}x$h", it.bottom + layout.gap <= low.y + 0.01f)
                assertTrue("speed circle above the stack content on ${w}x$h", it.y >= f.stack.bottom + layout.gap - 0.01f)
            }
        }
    }

    @Test
    fun speedCircleWaitsWhenTheColumnLeavesNoRoomForIt() {
        val f = frame(360f, 568f, 132f, stackContent = 400f)
        assertNull(f.speed)
    }

    @Test
    fun limitPillSitsBottomLeftJustAboveTheTripPill() {
        val f = frame(393f, 803f, 132f)
        val limit = f.roadLimit!!
        assertEquals(layout.margin, limit.x, 0.01f)
        assertEquals(f.pill.y - layout.gap, limit.bottom, 0.01f)
        assertEquals(roadLimitW, limit.w, 0.01f)
        // The alert column ends above it.
        assertEquals(limit.y - layout.gap, f.stackBox.bottom, 0.01f)
        // It stops short of the map buttons.
        assertFalse(limit.overlaps(f.buttons!!))
    }

    @Test
    fun limitPillWidthLeavesRoomForTheButtonsAndTheRail() {
        for ((w, h) in screens) {
            val max = layout.roadLimitMaxWidth(w, h, buttonsW)
            if (max < 1f) continue
            val f = layout.frame(w, h, 132f, pillH, speedW, speedH, buttonsW, buttonsH, max, roadLimitH)
            val limit = f.roadLimit
            // A pill as wide as the layout allows never overlaps anything and stays on screen.
            if (limit != null) {
                for (other in listOfNotNull(f.buttons, f.rail, f.speed, f.turn, f.pill, f.stack, f.stackLow)) assertFalse("$limit overlaps $other on ${w}x$h", limit.overlaps(other))
                assertTrue(limit.inside(w, h))
            }
            if (minOf(w, h) >= 360f) assertNotNull("limit pill on ${w}x$h", limit)
        }
    }

    @Test
    fun speedMaxHeightLeavesRoomForTheExpandedCircleOnCommonPhones() {
        for ((w, h) in listOf(360f to 568f, 393f to 803f, 411f to 843f)) {
            val max = layout.speedMaxHeight(w, h, 132f, pillH, roadLimitH)
            assertTrue("room for the rows on ${w}x$h: $max", max >= overSpeedH)
            // A circle as tall as the cap is placed and clear of the limit pill.
            val f = layout.frame(w, h, 132f, pillH, overSpeedW, max, buttonsW, buttonsH, roadLimitW, roadLimitH)
            assertNotNull("speed on ${w}x$h", f.speed)
            assertFalse(f.speed!!.overlaps(f.roadLimit!!))
        }
        // On a small phone with a tall turn card the cap shrinks below the expanded size: the circle only turns red.
        val tight = layout.speedMaxHeight(320f, 544f, 600f, pillH, roadLimitH)
        assertTrue(tight < overSpeedH)
    }

    @Test
    fun priorityFitDropsTheLeastImportantPanels() {
        // camera chip (0), satellites (2), junction (1), highway (3)
        val heights = listOf(40, 150, 140, 90)
        val prio = listOf(0, 2, 1, 3)
        assertEquals(setOf(0, 1, 2, 3), PriorityFit.pick(heights, prio, 1000, 8))
        assertEquals(setOf(0, 2), PriorityFit.pick(heights, prio, 200, 8))
        // A low-priority panel still shows when it is the only thing that fits besides the top one.
        assertEquals(setOf(0, 3), PriorityFit.pick(heights, prio, 140, 8))
        assertEquals(emptySet<Int>(), PriorityFit.pick(heights, prio, 10, 8))
    }

    /**
     * Font size at 200 %: the turn card, the pill (time left wrapped under the
     * distance), the speed bubble and the 48 dp chips all grow. The layout
     * still keeps every part on screen and apart, and the pill whole.
     */
    @Test
    fun largeTextStillFitsWithoutOverlaps() {
        val bigPill = 150f // distance, time left on its own line, "Arrive …" wrapped
        val bigSpeedW = 76f * 1.3f
        val bigSpeedH = 170f * 1.3f
        val bigButtonsH = 2 * 48f + 10f
        for ((w, h) in screens) for (t in listOf(160f, 260f, 420f, 2_000f)) {
            val f = layout.frame(w, h, t, bigPill, bigSpeedW, bigSpeedH, 48f, bigButtonsH, 190f * 1.3f, 60f, stackContentHeight = 120f, stackLowHeight = 60f)
            val slots = f.slots
            for (s in slots) assertTrue("$s off a ${w}x$h screen at 200 %", s.inside(w, h))
            for (i in slots.indices) for (j in i + 1 until slots.size) {
                assertFalse("${slots[i]} overlaps ${slots[j]} on ${w}x$h at 200 %, turn $t", slots[i].overlaps(slots[j]))
            }
            // The pill (time left, arrival) is never squeezed: it gets its measured height.
            assertEquals(bigPill, f.pill.h, 0.01f)
            // The turn card keeps at least the room of a plain card (distance and road) on a phone.
            if (h >= 540f) assertTrue("turn card too short on ${w}x$h", f.turn.h >= minOf(t, 150f))
        }
    }

    @Test
    fun priorityFitKeepsTheCameraChipWhenTallTextCrowdsTheColumn() {
        // At 200 %: camera chip 72, satellites 260, junction 150, highway 210 in a 240 dp column.
        val keep = PriorityFit.pick(listOf(72, 260, 150, 210), listOf(0, 2, 1, 3), 240, 8)
        assertEquals(setOf(0, 2), keep)
    }

    @Test
    fun wideStackSpansTheScreenInPortraitAndLeavesLandscapeAlone() {
        val portrait = layout.frame(393f, 803f, 132f, pillH, speedW, speedH, buttonsW, buttonsH, wideStack = true)
        assertEquals(layout.margin, portrait.stack.x, 0.01f)
        assertEquals(393f - 2 * layout.margin, portrait.stack.w, 0.01f)
        assertTrue(portrait.stack.inside(393f, 803f))
        val normal = layout.frame(393f, 803f, 132f, pillH, speedW, speedH, buttonsW, buttonsH)
        assertTrue(normal.stack.w < portrait.stack.w)
        val land = layout.frame(803f, 393f, 132f, pillH, speedW, speedH, buttonsW, buttonsH, wideStack = true)
        assertEquals(layout.frame(803f, 393f, 132f, pillH, speedW, speedH, buttonsW, buttonsH).stack, land.stack)
    }

    @Test
    fun theTurnCardIsAnchoredEdgeToEdgeAtTheTopInPortrait() {
        val f = layout.frame(393f, 803f, 132f, pillH, speedW, speedH, buttonsW, buttonsH, wideStack = true)
        // The card runs the full width from the top edge (it draws behind the status bar itself).
        assertEquals(0f, f.turn.x, 0.01f)
        assertEquals(0f, f.turn.y, 0.01f)
        assertEquals(393f, f.turn.w, 0.01f)
        // The stack under it keeps the screen margins.
        assertEquals(393f - 2 * layout.margin, f.stack.w, 0.01f)
        assertEquals(layout.margin, f.stack.x, 0.01f)
        // In landscape the card stays in its column at the left.
        val land = layout.frame(803f, 393f, 132f, pillH, speedW, speedH, buttonsW, buttonsH)
        assertEquals(layout.margin, land.turn.x, 0.01f)
        assertEquals(0f, land.turn.y, 0.01f)
        assertEquals(layout.turnWidth(803f, 393f), land.turn.w, 0.01f)
    }

    /** The turn card's room as NavigationOverlay measures it: the pill first (at most a third of the height), then the card. */
    private fun turnRoom(w: Float, h: Float, fontScale: Float): Float {
        val pill = minOf(if (fontScale >= 2f) 150f else pillH, h / 3)
        return layout.turnMaxHeight(w, h, pill)
    }

    private fun fit(w: Float, h: Float, fontScale: Float) =
        TurnCardFit.shown(turnRoom(w, h, fontScale), fontScale, road = true, sub = true, lanes = true, then = true, notice = false)

    /** Which parts are shown, without the scroll flag. */
    private fun parts(s: TurnCardFit.Shown) = listOf(s.then, s.notice, s.lanes, s.sub)

    @Test
    fun turnCardKeepsEveryPartAtTheNormalFontSizeAndScrollsInstead() {
        // Landscape phones (usable area) at 100 % and 115 %: nothing is left out, as designed.
        for ((w, h) in listOf(640f to 360f, 544f to 320f)) for (scale in listOf(1f, 1.15f)) {
            val s = fit(w, h, scale)
            assertEquals("on ${w}x$h at $scale", listOf(true, false, true, true), parts(s))
            // The estimate is over the room there, so the card can scroll rather than cut the "Then" pill.
            assertTrue(s.scroll)
        }
    }

    @Test
    fun turnCardLeavesOutTheThenPillFirstThenTheLanesWithLargeTextInLandscape() {
        for ((w, h) in listOf(640f to 360f, 544f to 320f)) for (scale in listOf(1f, 1.3f, 2f)) {
            val room = turnRoom(w, h, scale)
            val s = fit(w, h, scale)
            // Priority: the "Then" pill goes before the lanes, the lanes before the landmark line.
            if (s.then) assertTrue("Then kept but lanes left out on ${w}x$h at $scale", s.lanes)
            if (s.lanes) assertTrue(s.sub)
            // Whatever could overflow scrolls, so nothing is out of reach.
            val height = TurnCardFit.heightDp(s, scale, road = true)
            if (!s.scroll) assertTrue("$height dp in $room dp on ${w}x$h at $scale", height <= room - TurnCardFit.MAY_OVERFLOW_DP)
            if (height > room) assertTrue(s.scroll)
        }
        // At 200 %: only the distance, maneuver and road, scrolling should they still not fit.
        for ((w, h) in listOf(640f to 360f, 544f to 320f)) {
            val s = fit(w, h, 2f)
            assertEquals("on ${w}x$h", listOf(false, false, false, false), parts(s))
            assertTrue(s.scroll)
        }
    }

    @Test
    fun turnCardShowsEverythingWithRoom() {
        // Portrait phones at 100 %, and an unbounded card.
        assertEquals(
            listOf(true, false, true, true),
            parts(TurnCardFit.shown(turnRoom(360f, 640f, 1f), 1f, road = true, sub = true, lanes = true, then = true, notice = false)),
        )
        assertEquals(
            TurnCardFit.Shown(then = true, notice = true, lanes = true, sub = true, scroll = false),
            TurnCardFit.shown(turnRoom(393f, 803f, 1f), 1f, road = true, sub = true, lanes = true, then = true, notice = true),
        )
        assertEquals(
            TurnCardFit.Shown(then = true, notice = false, lanes = true, sub = false, scroll = false),
            TurnCardFit.shown(Float.POSITIVE_INFINITY, 2f, road = true, sub = false, lanes = true, then = true, notice = false),
        )
        // Parts the card does not have are never "shown".
        assertEquals(
            TurnCardFit.Shown(then = false, notice = false, lanes = false, sub = false, scroll = false),
            TurnCardFit.shown(1_000f, 1f, road = false, sub = false, lanes = false, then = false, notice = false),
        )
    }

    @Test
    fun turnCardEstimatesGrowWithTheFontButTheBigNumbersStopAtTheirCap() {
        val normal = TurnCardFit.coreDp(1f, road = true, sub = true)
        val large = TurnCardFit.coreDp(2f, road = true, sub = true)
        assertTrue(large > normal)
        // Past the caps only the uncapped sub-line keeps growing.
        assertEquals(TurnCardFit.coreDp(3f, road = true, sub = false), TurnCardFit.coreDp(2f, road = true, sub = false), 0.01f)
    }

    @Test
    fun theJunctionPictureGetsTheRoomTheJunctionCardHadBelowTheCard() {
        val plain = layout.turnMaxHeight(393f, 803f, pillH)
        val withPicture = layout.turnMaxHeight(393f, 803f, pillH, junction = true)
        assertEquals(plain + TurnCardFit.JUNCTION_DP, withPicture, 0.01f)
        // A full card on a common phone keeps everything with the picture: landmark, lanes, "Then",
        // a notice and the GPS line; nothing is left out.
        val all = TurnCardFit.shown(withPicture, 1f, road = true, sub = true, lanes = true, then = true, notice = true, junction = true, gps = true)
        assertEquals(TurnCardFit.Shown(then = true, notice = true, lanes = true, sub = true, scroll = all.scroll, junction = true, gps = true), all)
        // Without the few-second notice it fits outright, nothing to scroll.
        val usual = TurnCardFit.shown(withPicture, 1f, road = true, sub = true, lanes = true, then = true, notice = false, junction = true, gps = true)
        assertEquals(TurnCardFit.Shown(then = true, notice = false, lanes = true, sub = true, scroll = false, junction = true, gps = true), usual)
        // Never past the room the screen has.
        val room = 500f - 2 * layout.margin - pillH
        assertTrue(layout.turnMaxHeight(393f, 500f, pillH, junction = true) <= room)
        // Landscape: the column's whole height, with or without it.
        assertEquals(layout.turnMaxHeight(803f, 393f, pillH), layout.turnMaxHeight(803f, 393f, pillH, junction = true), 0.01f)
    }
}
