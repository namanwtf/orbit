package org.orbitmaps.app.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.orbitmaps.app.geo.LngLat
import org.orbitmaps.app.map.LabelKeepOut

/** What the map's names keep off on the drive screen: the car's ring and the panels, in dp from the car. */
class DriveKeepOutTest {
    private val car = LngLat(77.35, 28.57)

    // A 1080 × 2400 px phone at 2.75 px per dp, the car low in the middle.
    private val d = 2.75f
    private val mapW = 1080f
    private val mapH = 2400f
    private val carX = 540f
    private val carY = 1700f

    private fun of(panels: List<Slot>, pitch: Double = 45.0, at: LngLat? = car) =
        DriveKeepOut.of(at, pitch, carX, carY, mapW, mapH, panels, d)

    @Test
    fun noFollowCarNoKeepOut() {
        assertNull(of(emptyList(), at = null))
        assertNull(DriveKeepOut.of(car, 45.0, carX, carY, 0f, 0f, emptyList(), d))
    }

    @Test
    fun theRingComesFirstSizedForThePitch() {
        val k = of(emptyList())!!
        assertEquals(car, k.position)
        assertEquals(listOf(LabelKeepOut.ring(45.0, COMPASS_RING_DP.toDouble())), k.boxes)
        assertEquals(LabelKeepOut.ring(0.0, COMPASS_RING_DP.toDouble()), of(emptyList(), pitch = 0.0)!!.boxes.single())
    }

    @Test
    fun aPanelIsMeasuredFromTheCarInWholeDpWithItsMargin() {
        // The buttons' column at the right edge, above the car: 48 dp wide, 200 dp tall.
        val buttons = Slot(mapW - 12 * d - 48 * d, carY - 400 * d, 48 * d, 200 * d)
        val k = of(listOf(buttons))!!
        val b = k.boxes[1]
        val m = LabelKeepOut.PANEL_MARGIN_DP
        assertEquals(540 / d - 12 - 48 - m, b.x, 0.5 + 1e-9)
        assertEquals(-400.0 - m, b.y, 1e-9)
        assertEquals(48.0 + 2 * m, b.w, 1.0 + 1e-9)
        assertEquals(200.0 + 2 * m, b.h, 1e-9)
        // Widened to whole dp: never short of the panel.
        assertTrue(b.x <= (buttons.x - carX) / d - m && b.right >= (buttons.right - carX) / d + m)
        assertEquals(Math.floor(b.x + m), b.x + m, 1e-9)
    }

    @Test
    fun pagesAndPanelsOffTheMapAreLeftOut() {
        val sheet = Slot(0f, 0f, mapW, mapH * 0.6f)
        val gone = Slot(-500f, 100f, 200f, 200f)
        val chip = Slot(mapW - 300f, 0f, 300f, 120f)
        val k = of(listOf(sheet, gone, chip, Slot(10f, 10f, 0f, 50f)))!!
        assertEquals(2, k.boxes.size)
        // The chip, at the top right: from the car, up and right.
        assertEquals(Math.floor(-carY / d.toDouble()) - LabelKeepOut.PANEL_MARGIN_DP, k.boxes[1].y, 1e-9)
        assertEquals(Math.floor((mapW - 300f - carX) / d.toDouble()) - LabelKeepOut.PANEL_MARGIN_DP, k.boxes[1].x, 1e-9)
    }

    @Test
    fun theRingsBoxCoversTheCarsWayToTheNextFix() {
        // Navigating, the camera runs on up to 1.25 fix intervals ahead (nav/FollowGlide); with
        // animations off it jumps to the fix; a free drive eases up to it from behind.
        assertEquals(1.25, DriveKeepOut.aheadS(navActive = true, reducedMotion = false, navIntervalMs = 1000, driveIntervalMs = 1000), 1e-9)
        assertEquals(2.5, DriveKeepOut.aheadS(navActive = true, reducedMotion = false, navIntervalMs = 5000, driveIntervalMs = 1000), 1e-9)
        assertEquals(0.0, DriveKeepOut.aheadS(navActive = true, reducedMotion = true, navIntervalMs = 1000, driveIntervalMs = 1000), 1e-9)
        assertEquals(-1.05, DriveKeepOut.aheadS(navActive = false, reducedMotion = false, navIntervalMs = 1000, driveIntervalMs = 1000), 1e-9)
        // The ring's box, stretched up the screen; the panels as they are.
        val panel = Slot(0f, 0f, 300f, 120f)
        val plain = DriveKeepOut.of(car, 45.0, carX, carY, mapW, mapH, listOf(panel), d)!!
        val k = DriveKeepOut.of(car, 45.0, carX, carY, mapW, mapH, listOf(panel), d, travelDp = doubleArrayOf(0.0, -14.0))!!
        assertEquals(LabelKeepOut.swept(plain.boxes[0], 0.0, -14.0), k.boxes[0])
        assertEquals(plain.boxes[0].h + 20.0, k.boxes[0].h, 1e-9)
        assertEquals(plain.boxes[1], k.boxes[1])
    }

    @Test
    fun theNavigationHudsPanelsAreItsFrameMovedToTheRoot() {
        val g = HudGeometry()
        assertTrue(DriveKeepOut.hudPanels(g).isEmpty())
        val frame = HudLayout(d).frame(1080f, 2200f, 300f, 160f, 200f, 120f, 140f, 400f)
        g.frame = frame
        g.origin = Offset(0f, 100f)
        val panels = DriveKeepOut.hudPanels(g)
        assertTrue(frame.slots.isNotEmpty())
        assertEquals(frame.slots.map { it.copy(y = it.y + 100f) }, panels)
    }

    @Test
    fun freeDrivesPanelsAreTheirLayoutMovedToTheRootAndTheButtons() {
        val p = DrivePanels()
        p.origin = Offset(33f, 99f)
        p.laidOut = listOf(Slot(0f, 0f, 100f, 50f))
        p.put("buttons", Rect(900f, 1000f, 1032f, 1132f))
        p.put("buttons", Rect(900f, 1100f, 1032f, 1232f))
        assertEquals(setOf(Slot(900f, 1100f, 132f, 132f), Slot(33f, 99f, 100f, 50f)), p.all().toSet())
    }
}
