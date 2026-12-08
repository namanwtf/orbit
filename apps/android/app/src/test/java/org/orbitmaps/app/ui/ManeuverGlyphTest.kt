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
            if (ManeuverGlyph.isRoundabout(t)) for (exit in 1..8) add(Maneuver(t, m, lht, exit))
        }
    }

    @Test
    fun everyGlyphStaysInsideTheGridWithPadding() {
        val lo = ManeuverGlyph.PADDING
        val hi = ManeuverGlyph.GRID - ManeuverGlyph.PADDING
        for (m in all()) {
            val b = ManeuverGlyph.bounds(ManeuverGlyph.parts(m))
            assertTrue("$m left ${b.left}", b.left >= lo)
            assertTrue("$m top ${b.top}", b.top >= lo)
            assertTrue("$m right ${b.right}", b.right <= hi)
            assertTrue("$m bottom ${b.bottom}", b.bottom <= hi)
        }
    }

    @Test
    fun straightOnRoundaboutExitNoLongerLeavesTheTop() {
        // The exit arm used to end at y = 1 with a 4.5 wide stroke: ink above the bitmap.
        val b = ManeuverGlyph.bounds(ManeuverGlyph.parts(Maneuver("roundabout", "straight")))
        assertEquals(2.75f, b.top, 0.01f)
    }

    @Test
    fun keepRightArrowIsUnchangedAndInside() {
        val parts = ManeuverGlyph.parts(Maneuver("fork", "slight right"))
        // The faint branch straight on reaches y = 8; the arrow itself is the last two strokes.
        assertEquals(8f - 2.25f, ManeuverGlyph.bounds(parts).top, 0.01f)
        val arrow = ManeuverGlyph.bounds(parts.takeLast(2))
        // Tip at 40° from straight up, 14 units from the elbow at (24, 24).
        assertEquals(24 - 14 * kotlin.math.cos(Math.toRadians(40.0)).toFloat() - 2.25f, arrow.top, 0.5f)
        assertTrue(arrow.right < 40f)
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
