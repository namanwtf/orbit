package org.orbitmaps.app.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.orbitmaps.app.map.FollowFocus
import org.orbitmaps.app.nav.CameraModel

/**
 * The speed pill top-left and the along-the-route callout bottom-left (dp, inside the system bars):
 * where the follow car and its compass ring are, the callout never covering them on a tall phone, a
 * narrow one, a short one or in landscape, and the pill compacting rather than leaving.
 */
class DrivePlacementTest {
    private val layout = HudLayout(1f)
    private val pillH = 64f

    /** The highway card: [natural] dp wide, 92 dp tall, taller when narrowed (its name, icons and unit wrap). */
    private fun card(natural: Float = 200f) = CalloutSize(natural) { w -> if (w >= 150f) 92f else 92f + (150f - w) }

    private fun car(w: Float, h: Float, turnH: Float, top: Float = 24f, bottom: Float = 48f, right: Float = 0f, headingUp: Boolean = true): Slot =
        layout.carKeepOut(layout.frame(w, h, turnH, pillH, 0f, 0f, 48f, 222f).free, w, h, top, bottom, 0f, right, headingUp)

    private fun frame(w: Float, h: Float, turnH: Float, card: CalloutSize?, car: Slot?, speedH: Float = 173f, content: Float = 0f) =
        layout.frame(w, h, turnH, pillH, 72f, speedH, 48f, 222f, stackContentHeight = content, callout = card, car = car)

    @Test
    fun theKeepOutIsWhereTheCameraDrawsTheCarAndItsRing() {
        // 411x843 inside a 24 dp status bar and a 48 dp navigation bar; heading-up, the car sits low.
        val f = layout.frame(411f, 843f, 170f, pillH, 0f, 0f, 48f, 222f)
        val car = layout.carKeepOut(f.free, 411f, 843f, 24f, 48f, 0f, 0f, headingUp = true)
        val focal = CameraModel.headingUpFocalY((24f + f.free.y).toDouble(), (24f + f.free.bottom).toDouble(), 915.0, CameraModel.CAR_CLEAR_DP)
        assertEquals(FollowFocus.px(focal.toFloat(), 915) - 24f, car.y + car.h / 2, 0.01f)
        assertEquals(411f / 2, car.x + car.w / 2, 0.01f)
        assertEquals(COMPASS_RING_DP.toFloat(), car.w, 0f)
        assertEquals(COMPASS_RING_DP.toFloat(), car.h, 0f)
        // North-up (or on foot) the car sits higher in the band, as the camera puts it.
        val northUp = layout.carKeepOut(f.free, 411f, 843f, 24f, 48f, 0f, 0f, headingUp = false)
        assertTrue(northUp.y < car.y)
        // The speed pill does not move the car: the free band is the same with or without it.
        val withPill = layout.frame(411f, 843f, 170f, pillH, 72f, 265f, 48f, 222f)
        assertEquals(f.free, withPill.free)
    }

    @Test
    fun withoutACarInTheWayTheCalloutSitsBottomLeftJustAboveTheTripPill() {
        val f = frame(411f, 843f, 170f, card(), car = null)
        val c = f.callout!!
        assertEquals(layout.margin, c.x, 0.01f)
        assertEquals(f.pill.y - layout.gap, c.bottom, 0.01f)
        assertEquals(200f, c.w, 0.01f)
        // The alert column ends above it; it stops short of the map buttons.
        assertEquals(c.y - layout.gap, f.stackBox.bottom, 0.01f)
        assertFalse(c.overlaps(f.buttons!!))
    }

    @Test
    fun onAPhoneTheCalloutNarrowsToEndLeftOfTheRingAndStaysAtTheBottom() {
        for (natural in listOf(200f, 220f)) { // a short name, and a long one at the card's widest
            val car = car(411f, 843f, 170f)
            val f = frame(411f, 843f, 170f, card(natural), car)
            val c = f.callout!!
            assertEquals(f.pill.y - layout.gap, c.bottom, 0.01f)
            assertEquals(layout.margin, c.x, 0.01f)
            assertEquals("ends a gap left of the ring", car.x - layout.gap, c.right, 0.01f)
            assertTrue(c.w < natural)
            // Narrower, it is taller: measured at that width, not cut.
            assertEquals(92f + (150f - c.w), c.h, 0.01f)
            assertFalse(c.overlaps(car))
            assertFalse(c.overlaps(f.speed!!))
        }
    }

    @Test
    fun onA360DpPhoneTheCalloutStillFitsBesideTheRing() {
        val car = car(360f, 568f, 132f)
        val f = frame(360f, 568f, 132f, card(), car)
        val c = f.callout
        assertNotNull(c)
        assertTrue(c!!.w >= CalloutPlacement.MIN_BESIDE_DP)
        assertFalse(c.overlaps(car))
        assertFalse(c.overlaps(f.speed!!))
    }

    @Test
    fun withoutRoomBesideTheRingTheCalloutRisesAboveIt() {
        // A 320 dp phone: 65 dp beside the ring is too narrow, so the card keeps its width above the ring.
        val car = car(320f, 760f, 132f)
        val col = Slot(12f, 140f, 220f, 540f)
        val c = CalloutPlacement.place(col, 200f, card().heightAt, car, 8f, CalloutPlacement.MIN_BESIDE_DP)!!
        assertEquals(car.y - 8f, c.bottom, 0.01f)
        assertEquals(200f, c.w, 0.01f)
        assertFalse(c.overlaps(car))
        // In the frame, with the speed pill under the turn card, it fits between the two.
        val f = layout.frame(320f, 760f, 132f, pillH, 72f, 173f, 48f, 222f, callout = card(), car = car)
        f.callout?.let { assertFalse(it.overlaps(car)); assertFalse(it.overlaps(f.speed!!)) }
    }

    @Test
    fun aCarLowOnAShortScreenNeverHasTheCalloutOverIt() {
        for ((w, h) in listOf(320f to 480f, 360f to 520f, 360f to 568f, 393f to 640f)) for (natural in listOf(150f, 200f, 220f)) for (turn in listOf(80f, 132f, 200f)) {
            val car = car(w, h, turn)
            val f = frame(w, h, turn, card(natural), car)
            f.callout?.let {
                assertFalse("callout $it over the car $car on ${w}x$h", it.overlaps(car))
                assertTrue(it.inside(w, h))
                assertTrue(it.bottom <= f.pill.y - layout.gap + 0.01f)
            }
            // The speed pill is there whatever the callout does.
            assertNotNull(f.speed)
            assertFalse(f.speed!!.overlaps(car))
        }
    }

    @Test
    fun inLandscapeTheCalloutStaysInTheLeftColumnAndOffTheCar() {
        for ((w, h) in listOf(803f to 393f, 866f to 411f, 640f to 336f, 568f to 360f)) for (natural in listOf(200f, 300f)) {
            val car = car(w, h, 132f, top = 24f, bottom = 0f, right = 48f)
            val f = layout.frame(w, h, 132f, pillH, 72f, 173f, 48f, 222f, callout = card(natural), car = car)
            assertTrue(f.landscape)
            f.callout?.let {
                assertFalse("callout over the car on ${w}x$h", it.overlaps(car))
                assertTrue("in the left column on ${w}x$h", it.right <= layout.margin + layout.columnWidth(w, h) + 0.01f)
                assertTrue(it.bottom <= f.pill.y - layout.gap + 0.01f)
            }
            assertFalse("speed pill over the car on ${w}x$h", f.speed!!.overlaps(car))
        }
    }

    @Test
    fun theCalloutWaitsWhileTheSpeedPillNeedsItsPlace() {
        val car = car(393f, 803f, 132f)
        val roomy = frame(393f, 803f, 132f, card(), car)
        assertNotNull(roomy.callout)
        // A tall column pushes the speed pill down to where the callout was: the callout waits, the pill stays whole.
        val crowded = frame(393f, 803f, 132f, card(), car, speedH = 265f, content = 260f)
        assertNull(crowded.callout)
        assertNotNull(crowded.speed)
        // The column's box does not depend on the speed pill (it was measured before the pill was placed).
        assertEquals(roomy.stackBox, crowded.stackBox)
    }

    @Test
    fun theSatellitePanelKeepsItsLeastRoomBeforeTheCallout() {
        val car = car(360f, 568f, 132f)
        val f = layout.frame(360f, 568f, 132f, pillH, 72f, 173f, 48f, 222f, wideStack = true, callout = card(), car = car)
        f.callout?.let { assertTrue(it.y - layout.gap - f.stackBox.y - (173f * SpeedCorner.MIN_SCALE + layout.gap) >= PriorityFit.MIN_FILL_DP) }
    }

    @Test
    fun theSpeedPillCompactsAboveTheCarWhenItWouldReachIt() {
        // Landscape-like: the pill's column crosses the ring, which starts 210 dp down.
        val car = Slot(358f, 230f, 150f, 150f)
        val p = SpeedCorner.place(384f, 12f, 76f, 265f, emptyList(), bottomLimit = 381f, rightLimit = 800f, obstacles = listOf(car), gap = 8f, noteGap = 6f)
        assertEquals((230f - 8f - 12f) / 265f, p.scale, 0.001f)
        assertFalse(p.overflow)
        assertFalse(p.pill.overlaps(car))
        assertEquals(12f, p.pill.y, 0f)
        // A narrow pill beside the ring keeps its full size and may go lower.
        val beside = SpeedCorner.place(12f, 300f, 72f, 173f, emptyList(), bottomLimit = 755f, rightLimit = 280f, obstacles = listOf(Slot(130f, 596f, 150f, 150f)), gap = 8f, noteGap = 6f)
        assertEquals(1f, beside.scale, 0f)
        // A short landscape: no room above the ring even compacted, so the pill goes past the ring, still at the top.
        val past = SpeedCorner.place(292f, 12f, 76f, 265f, emptyList(), bottomLimit = 348f, rightLimit = 464f, obstacles = listOf(Slot(209f, 193f, 150f, 150f)), gap = 8f, noteGap = 6f)
        assertFalse(past.overflow)
        assertEquals(359f + 8f, past.pill.x, 0.01f)
        assertEquals(12f, past.pill.y, 0f)
        assertEquals(1f, past.scale, 0f)
        // Nowhere to go: it stays at the smallest size and rises, never above minY.
        val stuck = SpeedCorner.place(12f, 300f, 72f, 265f, emptyList(), bottomLimit = 420f, rightLimit = 200f, obstacles = emptyList(), gap = 8f, noteGap = 6f, minY = 140f)
        assertTrue(stuck.overflow)
        assertEquals(SpeedCorner.MIN_SCALE, stuck.scale, 0f)
        assertEquals(420f - 265f * SpeedCorner.MIN_SCALE, stuck.pill.y, 0.01f)
    }

    @Test
    fun theNotesGoUnderThePillThenBesideItAndOtherwiseWait() {
        val car = Slot(80f, 400f, 150f, 150f)
        val p = SpeedCorner.place(12f, 150f, 72f, 173f, listOf(200f to 40f, 100f to 40f, 100f to 40f), bottomLimit = 700f, rightLimit = 290f, obstacles = listOf(car), gap = 8f, noteGap = 6f)
        // Under the pill the first note (329 to 369 dp) ends above the ring (grown by the gap, from 392); the
        // second (375 to 415) would reach it, so it and the rest go beside the pill.
        assertEquals(3, p.notes.size)
        assertEquals(Slot(12f, 329f, 200f, 40f), p.notes[0])
        assertEquals(12f + 72f + 6f, p.notes[1].x, 0f)
        assertEquals(150f, p.notes[1].y, 0f)
        assertEquals(196f, p.notes[2].y, 0f)
        for (n in p.notes) assertFalse(n.overlaps(car))
        // Wider than the room beside the pill: it waits.
        val waits = SpeedCorner.place(12f, 150f, 72f, 173f, listOf(250f to 40f, 250f to 40f), bottomLimit = 700f, rightLimit = 290f, obstacles = listOf(Slot(0f, 360f, 300f, 150f)), gap = 8f, noteGap = 6f)
        assertEquals(0, waits.notes.size)
    }
}
