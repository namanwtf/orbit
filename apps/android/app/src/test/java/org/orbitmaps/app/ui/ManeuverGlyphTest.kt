package org.orbitmaps.app.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.orbitmaps.app.nav.Maneuver
import kotlin.math.abs

class ManeuverGlyphTest {

    private val types = listOf(
        "turn", "new name", "depart", "arrive", "merge", "on ramp", "off ramp", "fork",
        "end of road", "continue", "roundabout", "rotary", "roundabout turn", "notification",
        "exit roundabout", "exit rotary",
    )
    private val modifiers = listOf(
        null, "uturn", "sharp right", "right", "slight right", "straight", "slight left", "left", "sharp left",
    )

    private fun all(): List<Maneuver> = buildList {
        for (t in types) for (m in modifiers) for (lht in listOf(false, true)) {
            add(Maneuver(t, m, lht))
            if (ManeuverGlyph.isRoundabout(t)) {
                for (exit in 1..8) add(Maneuver(t, m, lht, exit))
                // The exit at the route's real angle, all the way round.
                for (a in -180..180 step 15) add(Maneuver(t, m, lht, exit = 12, exitAngle = a.toDouble()))
            }
        }
    }

    @Test
    fun everyGlyphStaysInsideTheGridWithPadding() {
        val lo = ManeuverGlyph.PADDING
        val hi = ManeuverGlyph.GRID - ManeuverGlyph.PADDING
        for (m in all()) for (numbered in listOf(false, true)) {
            val b = ManeuverGlyph.bounds(ManeuverGlyph.parts(m, numbered = numbered))
            assertTrue("$m left ${b.left}", b.left >= lo)
            assertTrue("$m top ${b.top}", b.top >= lo)
            assertTrue("$m right ${b.right}", b.right <= hi)
            assertTrue("$m bottom ${b.bottom}", b.bottom <= hi)
        }
    }

    @Test
    fun eachManeuverGetsItsOwnShape() {
        assertEquals(GlyphShape.FORK, ManeuverGlyph.shape(Maneuver("fork", "slight left")))
        assertEquals(GlyphShape.FORK, ManeuverGlyph.shape(Maneuver("fork", "straight")))
        assertEquals(GlyphShape.EXIT, ManeuverGlyph.shape(Maneuver("off ramp", "slight right")))
        assertEquals(GlyphShape.EXIT, ManeuverGlyph.shape(Maneuver("on ramp", "left")))
        assertEquals(GlyphShape.EXIT, ManeuverGlyph.shape(Maneuver("off ramp")))
        for (t in listOf("roundabout", "rotary", "roundabout turn", "exit roundabout")) {
            assertEquals(t, GlyphShape.ROUNDABOUT, ManeuverGlyph.shape(Maneuver(t, "right", exit = 2)))
        }
        // A U-turn is a U-turn whatever the step's type says, but a roundabout stays a roundabout.
        assertEquals(GlyphShape.UTURN, ManeuverGlyph.shape(Maneuver("turn", "uturn")))
        assertEquals(GlyphShape.UTURN, ManeuverGlyph.shape(Maneuver("continue", "uturn")))
        assertEquals(GlyphShape.TURN, ManeuverGlyph.shape(Maneuver("turn", "left")))
        assertEquals(GlyphShape.TURN, ManeuverGlyph.shape(Maneuver("merge", "slight left")))
        assertEquals(GlyphShape.TURN, ManeuverGlyph.shape(Maneuver("end of road", "right")))
        assertEquals(GlyphShape.ARRIVE, ManeuverGlyph.shape(Maneuver("arrive")))
        assertEquals(GlyphShape.DEPART, ManeuverGlyph.shape(Maneuver("depart")))
    }

    private fun ghosts(parts: List<GlyphPart>) = parts.filterIsInstance<GlyphPart.Stroke>().filter { it.alpha == ManeuverGlyph.GHOST_ALPHA }
    private fun bold(parts: List<GlyphPart>) = parts.filterIsInstance<GlyphPart.Stroke>().filter { it.alpha == null }

    @Test
    fun aForkDrawsBothBranchesWithTheOtherOneFaint() {
        val right = ManeuverGlyph.parts(Maneuver("fork", "slight right"))
        // One faint branch, on the left; the bold way ends to the right of the stem.
        assertEquals(1, ghosts(right).size)
        assertTrue(ManeuverGlyph.bounds(ghosts(right)).right <= 24f + 2.25f + 0.01f)
        assertTrue(ManeuverGlyph.bounds(bold(right)).right > 32f)
        // Keep left: the mirror image.
        val left = ManeuverGlyph.parts(Maneuver("fork", "slight left"))
        assertTrue(ManeuverGlyph.bounds(ghosts(left)).left >= 24f - 2.25f - 0.01f)
        assertTrue(ManeuverGlyph.bounds(bold(left)).left < 16f)
        // Keep straight on at a fork: faint branches on both sides.
        assertEquals(2, ghosts(ManeuverGlyph.parts(Maneuver("fork", "straight"))).size)
        // Not a plain turn arrow any more.
        assertNotEquals(ManeuverGlyph.parts(Maneuver("turn", "slight right")), right)
    }

    @Test
    fun aSlipRoadLeavesTheCarriagewayWhichGoesOnFaint() {
        val exit = ManeuverGlyph.parts(Maneuver("off ramp", "slight right"))
        val ghost = ghosts(exit)
        // The carriageway: one straight faint line up the whole glyph.
        assertEquals(1, ghost.size)
        val g = ManeuverGlyph.bounds(ghost)
        assertTrue(g.bottom - g.top > 36f)
        assertTrue(g.right - g.left < 5f)
        // The way out ends up and to the right of the carriageway.
        assertTrue(ManeuverGlyph.bounds(bold(exit)).right > g.right + 10f)
        // No side given: the driving side's (right, or left in left-hand traffic).
        assertTrue(ManeuverGlyph.bounds(bold(ManeuverGlyph.parts(Maneuver("off ramp")))).right > 32f)
        assertTrue(ManeuverGlyph.bounds(bold(ManeuverGlyph.parts(Maneuver("off ramp", null, leftHandTraffic = true)))).left < 16f)
    }

    @Test
    fun aRoundaboutWritesItsExitNumberOnTheTurnCardOnly() {
        val m = Maneuver("roundabout", "right", exit = 3)
        val label = ManeuverGlyph.parts(m, numbered = true).filterIsInstance<GlyphPart.Label>().single()
        assertEquals("3", label.text)
        // Inside the ring.
        assertEquals(24f, label.cx, 0f)
        assertEquals(ManeuverGlyph.RING_Y, label.cy, 0f)
        // The notification, the lanes and the "Then" line draw no number (their text says it).
        assertTrue(ManeuverGlyph.parts(m).none { it is GlyphPart.Label })
        // No exit count from the router: no number.
        assertTrue(ManeuverGlyph.parts(Maneuver("roundabout", "right"), numbered = true).none { it is GlyphPart.Label })
        // Two digits still fit inside the ring.
        val ring = ManeuverGlyph.parts(Maneuver("roundabout", "right", exit = 12), numbered = true).filterIsInstance<GlyphPart.Ring>().single()
        val twelve = ManeuverGlyph.bounds(listOf(GlyphPart.Label("12", 24f, ManeuverGlyph.RING_Y, ManeuverGlyph.LABEL_SIZE)))
        assertTrue(twelve.right - twelve.left < 2 * ring.r)
    }

    @Test
    fun aRoundaboutExitIsDrawnAtTheRoutesRealAngle() {
        // The modifier alone: "slight right" is drawn at 40°.
        assertEquals(40.0, ManeuverGlyph.roundaboutExitDeg(Maneuver("roundabout", "slight right", exit = 1)), 0.0)
        // The route's line says the exit is at 70°: that wins.
        assertEquals(70.0, ManeuverGlyph.roundaboutExitDeg(Maneuver("roundabout", "slight right", exit = 1, exitAngle = 70.0)), 0.0)
        assertNotEquals(
            ManeuverGlyph.parts(Maneuver("roundabout", "slight right", exit = 1)),
            ManeuverGlyph.parts(Maneuver("roundabout", "slight right", exit = 1, exitAngle = 70.0)),
        )
        // Nearly back the way the car came: beside the entry, on the side the traffic turns back on.
        assertEquals(-ManeuverGlyph.BACK_EXIT_DEG, ManeuverGlyph.roundaboutExitDeg(Maneuver("roundabout", "uturn", exitAngle = 178.0)), 0.0)
        assertEquals(ManeuverGlyph.BACK_EXIT_DEG, ManeuverGlyph.roundaboutExitDeg(Maneuver("roundabout", "uturn", leftHandTraffic = true, exitAngle = -178.0)), 0.0)
    }

    @Test
    fun aUturnTurnsTheWayTheRouteDoes() {
        val left = ManeuverGlyph.bounds(ManeuverGlyph.parts(Maneuver("turn", "uturn", uturnLeft = true)))
        val right = ManeuverGlyph.bounds(ManeuverGlyph.parts(Maneuver("turn", "uturn", uturnLeft = false)))
        assertEquals(GlyphShape.UTURN, ManeuverGlyph.shape(Maneuver("turn", "uturn", uturnLeft = true)))
        // The way back comes down on its side: left of the way in, or right of it.
        assertTrue(left.centerX < 24f)
        assertTrue(right.centerX > 24f)
    }

    @Test
    fun straightOnRoundaboutExitNoLongerLeavesTheTop() {
        // The exit arm used to end at y = 1 with a 4.5 wide stroke: ink above the bitmap.
        val b = ManeuverGlyph.bounds(ManeuverGlyph.parts(Maneuver("roundabout", "straight")))
        assertEquals(2.75f, b.top, 0.01f)
    }

    @Test
    fun slightTurnArrowIsUnchangedAndInside() {
        val parts = ManeuverGlyph.parts(Maneuver("turn", "slight right"))
        // Tip at 40° from straight up, 14 units from the elbow at (24, 24).
        assertEquals(24 - 14 * kotlin.math.cos(Math.toRadians(40.0)).toFloat() - 2.25f, ManeuverGlyph.bounds(parts).top, 0.5f)
        assertTrue(ManeuverGlyph.bounds(parts).right < 40f)
    }

    @Test
    fun arcBoundsIncludeTheTopOfTheUturn() {
        val b = ManeuverGlyph.bounds(ManeuverGlyph.parts(Maneuver("turn", "uturn")))
        assertEquals(12f - 2.25f, b.top, 0.01f)
        assertEquals(8f - 2.25f, b.left, 0.01f)
    }

    @Test
    fun junctionCrossUsesButtCapsAndFillsTheGrid() {
        val parts = ManeuverGlyph.parts(Maneuver("turn", "left"), junction = true)
        val cross = parts.filterIsInstance<GlyphPart.Stroke>().filter { !it.roundCap }
        assertEquals(2, cross.size)
        val b = ManeuverGlyph.bounds(cross)
        assertEquals(1f, b.left, 0.01f)
        assertEquals(47f, b.bottom, 0.01f)
        // No cross at roundabouts, arrivals or departures.
        for (t in listOf("roundabout", "arrive", "depart")) {
            assertTrue(ManeuverGlyph.parts(Maneuver(t, "left"), junction = true).none { it is GlyphPart.Stroke && !it.roundCap })
        }
    }

    @Test
    fun tileKeepsEveryGlyphCentredAndClearOfTheEdges() {
        for (size in listOf(96, 126, 144, 168, 192)) {
            for (m in all()) {
                val b = ManeuverGlyph.bounds(ManeuverGlyph.parts(m))
                val (scale, dx, dy) = ManeuverGlyph.tilePlacement(b, size, NotificationTile.GLYPH_FRACTION)
                val l = dx + b.left * scale
                val t = dy + b.top * scale
                val r = dx + b.right * scale
                val bt = dy + b.bottom * scale
                // At least a sixth of the tile clear on every side: past the rounded corners and any crop.
                val margin = size / 6f
                assertTrue("$m @$size left $l", l >= margin)
                assertTrue("$m @$size top $t", t >= margin)
                assertTrue("$m @$size right $r", r <= size - margin)
                assertTrue("$m @$size bottom $bt", bt <= size - margin)
                assertTrue("$m @$size centred x", abs((l + r) / 2 - size / 2f) <= 1f)
                assertTrue("$m @$size centred y", abs((t + bt) / 2 - size / 2f) <= 1f)
            }
        }
    }

    @Test
    fun tileKeyIgnoresTheExitNumberButNotTheGlyph() {
        val a = NotificationTile.key(Maneuver("roundabout", "right", exit = 2), 144)
        assertEquals(a, NotificationTile.key(Maneuver("roundabout", "right", exit = 3), 144))
        assertNotEquals(a, NotificationTile.key(Maneuver("roundabout", "left", exit = 2), 144))
        assertNotEquals(a, NotificationTile.key(Maneuver("roundabout", "right", true, 2), 144))
        assertNotEquals(a, NotificationTile.key(Maneuver("roundabout", "right", exit = 2), 168))
        assertNotEquals(a, NotificationTile.key(Maneuver("turn", "right"), 144))
    }

    @Test
    fun memoDrawsOncePerKeyAndDropsTheOldest() {
        val memo = LruMemo<String, Any>(2)
        var made = 0
        val first = memo.getOrPut("a") { made++; Any() }
        assertSame(first, memo.getOrPut("a") { made++; Any() })
        assertEquals(1, made)
        memo.getOrPut("b") { made++; Any() }
        memo.getOrPut("a") { made++; Any() } // "a" is now the most recent
        memo.getOrPut("c") { made++; Any() } // drops "b"
        assertEquals(3, made)
        assertEquals(2, memo.size())
        assertSame(first, memo.getOrPut("a") { made++; Any() })
        memo.getOrPut("b") { made++; Any() }
        assertEquals(4, made)
    }

    @Test
    fun laneManeuversAreUnchanged() {
        assertEquals(Maneuver("turn", "uturn", true), ManeuverGlyph.laneManeuver("reverse", true))
        assertEquals(Maneuver("continue", "straight"), ManeuverGlyph.laneManeuver("through", false))
        assertEquals(Maneuver("merge", "slight left"), ManeuverGlyph.laneManeuver("merge_to_left", false))
        assertEquals(Maneuver("turn", "slight right"), ManeuverGlyph.laneManeuver("slight_right", false))
    }
}
