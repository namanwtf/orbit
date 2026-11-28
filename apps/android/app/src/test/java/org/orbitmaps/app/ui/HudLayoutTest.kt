package org.orbitmaps.app.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The HUD layout rules on many screens (dp, inside the system bars): no two
 * parts overlap, nothing leaves the screen, and the parts a driver needs are
 * there on common phones in both orientations.
 */
class HudLayoutTest {
    private val layout = HudLayout(1f)

    // Measured sizes of the real composables (dp): pill, speed bubble with a limit sign, two map buttons.
    private val pillH = 64f
    private val speedW = 64f
    private val speedH = 122f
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

    private fun frame(w: Float, h: Float, turnH: Float, speed: Boolean = true, buttons: Boolean = true) = layout.frame(
        w, h, turnH, pillH,
        if (speed) speedW else 0f, if (speed) speedH else 0f,
        if (buttons) buttonsW else 0f, if (buttons) buttonsH else 0f,
    )

    @Test
    fun nothingOverlapsAndEverythingIsOnScreen() {
        for ((w, h) in screens) for (t in turnHeights) for (speed in listOf(true, false)) for (buttons in listOf(true, false)) {
            val f = frame(w, h, t, speed, buttons)
            val slots = f.slots
            for (s in slots) assertTrue("$s off a ${w}x$h screen", s.inside(w, h))
            for (i in slots.indices) for (j in i + 1 until slots.size) {
                assertFalse("${slots[i]} overlaps ${slots[j]} on ${w}x$h, turn $t", slots[i].overlaps(slots[j]))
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
        assertNotNull("buttons", portrait.buttons)
        assertTrue("room for a chip above the speed bubble", portrait.stack.h >= 40f)

        val landscape = frame(640f, 336f, 170f)
        assertTrue(landscape.landscape)
        assertNotNull("rail", landscape.rail)
        assertNotNull("speed", landscape.speed)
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
    fun landscapeSpeedBubbleStaysAboveTheCar() {
        // The follow camera puts the car at 68 % of the height, horizontally centred.
        for ((w, h) in screens) {
            val f = frame(w, h, 132f)
            if (!f.landscape) continue
            val speed = f.speed ?: continue
            val car = Slot(w / 2 - 32f, h * 0.68f - 32f, 64f, 64f)
            assertFalse("speed bubble covers the car on ${w}x$h", speed.overlaps(car))
        }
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
}
