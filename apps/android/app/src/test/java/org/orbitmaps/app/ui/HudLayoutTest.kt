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

    // Measured sizes of the real composables (dp): trip pill, the upright speed pill (and over the limit,
    // with the average speed and distance-left rows), two map buttons.
    private val pillH = 64f
    private val speedW = 72f
    private val speedH = 173f
    private val overSpeedW = 76f
    private val overSpeedH = 265f
    private val buttonsW = 48f
    private val buttonsH = 106f

    /** The highway card: 200 dp at its natural width, taller when narrowed (its name and icons wrap). */
    private val callout = CalloutSize(200f) { w -> if (w >= 150f) 92f else 92f + (150f - w) }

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

    /** The follow car with its ring, as the camera puts it: 24 dp status bar above, 48 dp navigation bar below (or beside). */
    private fun car(w: Float, h: Float, turnH: Float, headingUp: Boolean = true): Slot {
        val base = layout.frame(w, h, turnH, pillH, 0f, 0f, buttonsW, buttonsH)
        return if (layout.isLandscape(w, h)) {
            layout.carKeepOut(base.free, w, h, 24f, 0f, 0f, 48f, headingUp)
        } else {
            layout.carKeepOut(base.free, w, h, 24f, 48f, 0f, 0f, headingUp)
        }
    }

    private fun frame(
        w: Float,
        h: Float,
        turnH: Float,
        speed: Boolean = true,
        buttons: Boolean = true,
        expanded: Boolean = false,
        stackContent: Float = 0f,
        withCallout: Boolean = false,
        withCar: Boolean = false,
        notes: List<Pair<Float, Float>> = emptyList(),
        calloutPriority: Boolean = false,
    ) = layout.frame(
        w, h, turnH, pillH,
        if (!speed) 0f else if (expanded) overSpeedW else speedW, if (!speed) 0f else if (expanded) overSpeedH else speedH,
        if (buttons) buttonsW else 0f, if (buttons) buttonsH else 0f,
        stackContentHeight = stackContent,
        notes = notes,
        callout = if (withCallout) callout else null,
        calloutPriority = calloutPriority,
        car = if (withCar) car(w, h, turnH) else null,
    )

    private fun assertApart(f: HudFrame, what: String) {
        val slots = f.slots
        val (w, h) = what.substringBefore(' ').substringBefore(',').split('x').map { it.toFloat() }
        for (s in slots) assertTrue("$s off a $what screen", s.inside(w, h))
        for (i in slots.indices) for (j in i + 1 until slots.size) {
            // Only a pill that could not fit even compacted rises over the column's foot.
            if (f.speedOverflow && setOf(slots[i], slots[j]) == setOf(f.speed, f.stack)) continue
            assertFalse("${slots[i]} overlaps ${slots[j]} on $what", slots[i].overlaps(slots[j]))
        }
        // Nothing of the speed corner or the callout covers the car and its ring.
        f.car?.let { car -> for (s in listOfNotNull(f.speed, f.callout) + f.notes) assertFalse("$s covers the car $car on $what", s.overlaps(car)) }
    }

    @Test
    fun zonePanelAndOverviewSheetFitWithoutOverlap() {
        // In an average-speed zone the pill's small text holds the zone; in the overview the trip pill's
        // place holds the taller overview sheet.
        for ((w, h) in screens) for ((pill, speedSlotW, speedSlotH) in listOf(Triple(64f, 76f, 190f), Triple(210f, 72f, 173f))) {
            val f = layout.frame(w, h, 132f, pill, speedSlotW, speedSlotH, buttonsW, buttonsH, car = car(w, h, 132f))
            assertApart(f, "${w}x$h")
            assertNotNull("speed pill on ${w}x$h", f.speed)
        }
    }

    @Test
    fun nothingOverlapsAndEverythingIsOnScreen() {
        val twoNotes = listOf(220f to 40f, 180f to 58f)
        for ((w, h) in screens) for (t in turnHeights) for (speed in listOf(true, false)) for (buttons in listOf(true, false)) for (expanded in listOf(true, false)) for (content in listOf(0f, 36f, 150f, 300f)) for (withCallout in listOf(false, true)) for (withCar in listOf(false, true)) {
            val f = frame(w, h, t, speed, buttons, expanded, content, withCallout, withCar, if (speed) twoNotes else emptyList())
            assertApart(f, "${w}x$h, turn $t, stack $content, callout $withCallout, car $withCar")
            // The speed pill is never left out, only compacted.
            if (speed) assertNotNull("speed pill on ${w}x$h", f.speed)
            // The overview fits the route into the free area: no card or rail may cover it.
            for (s in listOfNotNull(f.turn, f.pill, f.rail)) assertFalse("free map area under $s", f.free.overlaps(s))
        }
    }

    @Test
    fun theMapButtonsGetTheBandAndStayOffTheCar() {
        // Four to six round buttons (Emergency, overview, search, compass, re-center, sound), measured in buttonsRoom.
        for ((w, h) in screens) for (t in turnHeights) for (count in 4..6) for (withCar in listOf(true, false)) {
            val what = "${w}x$h, turn $t, $count buttons, car $withCar"
            val free = layout.frame(w, h, t, pillH, 0f, 0f, 0f, 0f).free
            val car = if (withCar) car(w, h, t) else null
            val (roomW, roomH) = layout.buttonsRoom(free, car, w)
            assertTrue("one button wide at least on $what", roomW >= DriveButtonStack.BUTTON_DP)
            val grid = DriveButtonStack.grid(count, 48, 48, 10, roomW.toInt(), roomH.toInt())
            val f = layout.frame(w, h, t, pillH, speedW, speedH, grid.width.toFloat(), grid.height.toFloat(), car = car)
            assertApart(f, what)
            // Never left out as too tall when the band holds one button.
            if (roomH >= 48f) assertNotNull("buttons on $what", f.buttons)
            // A second column never reaches the car's ring.
            val b = f.buttons
            if (b != null && car != null && grid.width > 48) assertFalse("$b covers the car $car on $what", b.overlaps(car))
        }
    }

    @Test
    fun commonPhonesShowEveryMapButtonWhole() {
        // Following (Emergency, overview, search, compass, sound) and panned (re-center as well), the car in its place.
        for ((w, h) in listOf(360f to 568f, 393f to 803f, 411f to 843f, 568f to 360f, 803f to 393f, 843f to 411f)) for (count in 5..6) {
            val free = layout.frame(w, h, 132f, pillH, 0f, 0f, 0f, 0f).free
            val (roomW, roomH) = layout.buttonsRoom(free, car(w, h, 132f), w)
            val grid = DriveButtonStack.grid(count, 48, 48, 10, roomW.toInt(), roomH.toInt())
            assertTrue("all $count buttons on ${w}x$h", grid.cells.all { it != null })
            assertNotNull("buttons on ${w}x$h", layout.frame(w, h, 132f, pillH, speedW, speedH, grid.width.toFloat(), grid.height.toFloat(), car = car(w, h, 132f)).buttons)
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
        val portrait = frame(360f, 568f, 170f, withCallout = true, withCar = true)
        assertFalse(portrait.landscape)
        assertNotNull("rail", portrait.rail)
        assertNotNull("speed", portrait.speed)
        assertEquals("speed pill whole", 1f, portrait.speedScale, 0f)
        assertNotNull("buttons", portrait.buttons)
        assertEquals(portrait.turn.bottom + layout.gap, portrait.stackBox.y, 0.01f)

        val landscape = frame(640f, 336f, 170f, withCar = true)
        assertTrue(landscape.landscape)
        assertNotNull("rail", landscape.rail)
        assertNotNull("speed", landscape.speed)
        assertNotNull("buttons", landscape.buttons)
        // Landscape keeps the cards in a left column, leaving the right of the map free.
        assertTrue(landscape.turn.right < 640f / 2)
        assertTrue(landscape.free.w > 200f)
    }

    @Test
    fun priorityCalloutKeepsItsSlotWhenNotesWouldStarveIt() {
        // Final approach: the last-maneuver turn card is tall (junction picture + lanes), so the callout column
        // is short, and several hazard notes stack down the left column under the over-limit speed pill. Without
        // priority the parking callout is dropped (it comes and goes); with priority it keeps its bottom-left slot.
        val notes = listOf(200f to 40f, 200f to 40f, 200f to 40f)
        val plain = frame(393f, 803f, 340f, expanded = true, withCallout = true, withCar = true, notes = notes)
        assertNull("the callout is starved without priority", plain.callout)

        val priority = frame(393f, 803f, 340f, expanded = true, withCallout = true, withCar = true, notes = notes, calloutPriority = true)
        assertNotNull("the parking callout keeps its slot", priority.callout)
        // Nothing overlaps and the speed pill is still there; the car's ring stays clear.
        assertApart(priority, "393x803 priority callout")
        assertNotNull("speed pill still shown", priority.speed)
        // No functionality loss: every hazard note still has a place (below the pill or beside it).
        assertEquals("every note placed", notes.size, priority.notes.size)
    }

    @Test
    fun priorityCalloutNeverOverlapsAcrossScreens() {
        val someNotes = listOf(220f to 40f, 180f to 58f, 160f to 44f)
        for ((w, h) in screens) for (t in turnHeights) for (expanded in listOf(false, true)) for (withCar in listOf(false, true)) {
            val f = frame(w, h, t, expanded = expanded, withCallout = true, withCar = withCar, notes = someNotes, calloutPriority = true)
            assertApart(f, "${w}x$h, turn $t, priority callout")
            assertNotNull("speed pill on ${w}x$h", f.speed)
        }
    }

    @Test
    fun turnCardIsCappedSoThePillAlwaysFits() {
        for ((w, h) in screens) {
            val f = frame(w, h, 10_000f)
            assertTrue(f.turn.bottom + layout.gap <= f.pill.y + 0.5f)
        }
    }

    @Test
    fun landscapeSpeedPillSitsTopLeftOfTheMapBesideTheCardsAndClearOfTheCar() {
        for ((w, h) in screens) for (expanded in listOf(false, true)) {
            val f = frame(w, h, 132f, expanded = expanded, withCar = true, withCallout = true, notes = listOf(200f to 40f))
            if (!f.landscape) continue
            val speed = f.speed!!
            // Beside the card column; on a short screen with no room above the ring, past the ring.
            if (speed.x != f.free.x) assertEquals("past the ring on ${w}x$h", f.car!!.right + layout.gap, speed.x, 0.01f)
            assertEquals("at the top on ${w}x$h", layout.margin, speed.y, 0.01f)
            assertTrue(speed.x >= f.turn.right)
            assertApart(f, "${w}x$h")
        }
    }

    @Test
    fun stackSitsUnderTheTurnCardAndTheSpeedPillBelowItsContent() {
        // The resting signal pill (about 36 dp): the speed pill is just below it, near the top.
        val pillOnly = frame(393f, 803f, 132f, stackContent = 36f)
        val speed = pillOnly.speed!!
        assertEquals(layout.margin, speed.x, 0.01f)
        assertEquals(pillOnly.turn.bottom + layout.gap, pillOnly.stack.y, 0.01f)
        assertEquals(36f, pillOnly.stack.h, 0.01f)
        assertEquals(pillOnly.stack.bottom + layout.gap, speed.y, 0.01f)
        // A big panel (satellites, 260 dp) open: the pill moves below it; the panel is first.
        val panel = frame(393f, 803f, 132f, stackContent = 260f)
        assertEquals(pillOnly.stack.y, panel.stack.y, 0.01f)
        assertEquals(panel.stack.bottom + layout.gap, panel.speed!!.y, 0.01f)
        assertTrue(panel.speed.y > speed.y)
        // Over the limit the pill grows downward, never upward: its top stays below the content.
        val grown = frame(393f, 803f, 132f, expanded = true, stackContent = 36f)
        assertEquals(speed.y, grown.speed!!.y, 0.01f)
        assertTrue(grown.speed.bottom > speed.bottom)
        // An empty column: the pill sits right under the turn card (lanes, "Then", junction picture and all).
        for (turn in listOf(80f, 132f, 170f, 290f)) {
            val none = frame(393f, 803f, turn)
            assertEquals(none.turn.bottom + layout.gap, none.speed!!.y, 0.01f)
            assertEquals(0f, none.stack.h, 0.01f)
        }
    }

    @Test
    fun theJunctionPictureMovesThePillDownAndItsGoingMovesItBack() {
        // The turn card grows by the junction picture (TurnCardFit.JUNCTION_DP) and shrinks when it goes.
        val plain = frame(411f, 843f, 170f, withCar = true)
        val withPicture = layout.frame(411f, 843f, 170f + TurnCardFit.JUNCTION_DP, pillH, speedW, speedH, buttonsW, buttonsH, car = car(411f, 843f, 170f))
        // The turn card may be that much taller only with the picture (turnMaxHeight): the cap here is above both.
        assertTrue(layout.turnMaxHeight(411f, 843f, pillH, junction = true) >= 170f + TurnCardFit.JUNCTION_DP)
        assertEquals(TurnCardFit.JUNCTION_DP, withPicture.speed!!.y - plain.speed!!.y, 0.5f)
        assertEquals("still whole", 1f, withPicture.speedScale, 0f)
        assertApart(withPicture, "411x843")
    }

    @Test
    fun theSpeedPillCompactsRatherThanLeaveWhenTheColumnIsTall() {
        // 360x568: the box under a 132 dp card runs from 140 to 480 dp. A 120 dp column leaves 212 dp: the
        // over-limit pill (265 dp) is drawn at 80 %, every part still there.
        val f = frame(360f, 568f, 132f, expanded = true, stackContent = 120f)
        val speed = f.speed!!
        assertTrue("compacted", f.speedScale < 1f)
        assertTrue(f.speedScale >= SpeedCorner.MIN_SCALE)
        assertFalse(f.speedOverflow)
        assertEquals(overSpeedH * f.speedScale, speed.h, 0.01f)
        assertEquals(overSpeedW * f.speedScale, speed.w, 0.01f)
        assertEquals(f.stack.bottom + layout.gap, speed.y, 0.01f)
        assertTrue(speed.bottom <= f.pill.y - layout.gap + 0.01f)
        // With even less room it stays (at the smallest size) and rises to end above the trip pill.
        val tight = frame(360f, 568f, 132f, expanded = true, stackContent = 300f)
        assertTrue(tight.speedOverflow)
        assertEquals(SpeedCorner.MIN_SCALE, tight.speedScale, 0f)
        assertEquals(tight.pill.y - layout.gap, tight.speed!!.bottom, 0.01f)
        assertFalse(tight.speed.overlaps(tight.pill))
    }

    @Test
    fun theNotesFollowThePillAndTheFurthestWait() {
        val f = frame(393f, 803f, 132f, notes = listOf(240f to 40f, 200f to 40f), withCar = true)
        val speed = f.speed!!
        assertEquals(2, f.notes.size)
        assertEquals(speed.bottom + layout.noteGap, f.notes[0].y, 0.01f)
        assertEquals(layout.margin, f.notes[0].x, 0.01f)
        assertEquals(f.notes[0].bottom + layout.noteGap, f.notes[1].y, 0.01f)
        // A tall column puts the pill low: a note under it would cover the car's ring, so the notes go beside the pill.
        val low = frame(393f, 803f, 132f, stackContent = 230f, notes = listOf(180f to 40f, 180f to 40f), withCar = true)
        assertApart(low, "393x803")
        assertEquals(2, low.notes.size)
        for (n in low.notes) assertEquals(low.speed!!.right + layout.noteGap, n.x, 0.01f)
        assertEquals(low.speed!!.y, low.notes[0].y, 0.01f)
        // Too wide to go beside the pill as well: they wait (the pill stays).
        val wide = frame(393f, 803f, 132f, stackContent = 230f, notes = listOf(240f to 40f), withCar = true)
        assertEquals(0, wide.notes.size)
        assertNotNull(wide.speed)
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
        val bigSpeedH = 265f * 1.3f
        val bigButtonsH = 2 * 48f + 10f
        for ((w, h) in screens) for (t in listOf(160f, 260f, 420f, 2_000f)) {
            val f = layout.frame(w, h, t, bigPill, bigSpeedW, bigSpeedH, 48f, bigButtonsH, stackContentHeight = 120f, notes = listOf(260f to 70f), callout = CalloutSize(220f) { 150f }, car = car(w, h, t))
            assertApart(f, "${w}x$h at 200 %, turn $t")
            assertNotNull("speed pill at 200 % on ${w}x$h", f.speed)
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
