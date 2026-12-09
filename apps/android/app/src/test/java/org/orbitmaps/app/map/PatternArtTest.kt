package org.orbitmaps.app.map

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The procedural images of the map worlds ([PatternSpec], [PatternArt]): sizes, seams and the pixels each draws. */
class PatternArtTest {
    private fun isPowerOfTwo(n: Int) = n > 0 && n and (n - 1) == 0

    private val every: List<PatternSpec> = MapWorlds.ALL.flatMap { it.world!!.patterns }

    @Test
    fun everyPatternMeetsItselfAtEveryTileEdge() {
        assertTrue(every.isNotEmpty())
        for (spec in every) {
            val art = spec.draw()
            // A repeat of a power of two style pixels divides the 512 px vector tile: no seam at its edges.
            assertTrue(spec.id, isPowerOfTwo(art.width) && isPowerOfTwo(art.height) && isPowerOfTwo(art.tile) && isPowerOfTwo(art.tileHeight))
            assertTrue(spec.id, art.tile in 16..128)
            assertEquals(spec.id, art.width * art.height, art.pixels.size)
        }
        assertEquals("pattern ids are unique", every.size, every.map { it.id }.toSet().size)
    }

    @Test
    fun theSameArtOnEveryPhone() {
        for (spec in every) assertTrue(spec.id, spec.draw().pixels.contentEquals(spec.draw().pixels))
    }

    @Test
    fun grainScattersItsSpecksAtItsDensity() {
        val g = PatternSpec.Grain("g", 0x101010, listOf(0x202020, 0x303030), density = 0.25, seed = 3)
        val art = g.draw()
        val specks = art.pixels.count { it != (0xFF101010).toInt() }
        assertEquals(0.25, specks / art.pixels.size.toDouble(), 0.05)
        assertEquals(setOf(0xFF101010, 0xFF202020, 0xFF303030).map { it.toInt() }.toSet(), art.colours)
        // Another seed, another scatter.
        assertFalse(art.pixels.contentEquals(PatternSpec.Grain("g", 0x101010, listOf(0x202020, 0x303030), 0.25, seed = 4).draw().pixels))
    }

    @Test
    fun hatchLinesRunOnAcrossTheEdge() {
        val art = PatternSpec.Hatch("h", 0xFFFFFF, 0x000000, spacing = 8, size = 32, tile = 32).draw()
        val ink = 0xFF000000.toInt()
        for (y in 0 until 32) for (x in 0 until 32) {
            assertEquals("$x,$y", (x + y) % 8 == 0, art.at(x, y) == ink)
            // A line leaving the right edge comes back on the left one row on.
            if (art.at(x, y) == ink) assertEquals(ink, art.at(x + 1, y - 1))
        }
        val cross = PatternSpec.Hatch("c", 0xFFFFFF, 0x000000, spacing = 8, cross = true).draw()
        assertEquals(ink, cross.at(3, 3))
        assertEquals(ink, cross.at(5, 3))
    }

    @Test
    fun ripplesAreWaveMarksOnTheWater() {
        val art = PatternSpec.Ripples("r", 0xC6DCD3, 0x8DB3AC).draw()
        val ink = 0xFF8DB3AC.toInt()
        val n = art.pixels.count { it == ink }
        // Two marks of 7 pixels in each of 4 rows.
        assertEquals(56, n)
        assertEquals(setOf(0xFFC6DCD3.toInt(), ink), art.colours)
    }

    @Test
    fun gridLinesAndScanLinesAreSeeThrough() {
        val line = PatternSpec.argb(0x00FF00, 0.2)
        val major = PatternSpec.argb(0x00FF00, 0.4)
        val scan = PatternSpec.argb(0x00FF00, 0.05)
        val art = PatternSpec.Grid("g", line, every = 32, major = major, scan = scan, scanEvery = 4, size = 64, tile = 64).draw()
        assertEquals(major, art.at(0, 17))
        assertEquals(major, art.at(17, 0))
        assertEquals(line, art.at(32, 17))
        assertEquals(scan, art.at(17, 4))
        assertEquals(PatternSpec.CLEAR, art.at(17, 5))
        assertTrue(art.colours.all { (it ushr 24) < 0x80 })
    }

    @Test
    fun stripesAlternateAlongTheLine() {
        val art = PatternSpec.Stripes("s", listOf(0xC8102E, 0xF2F2F2), run = 8).draw()
        assertEquals(16, art.width)
        assertEquals(4, art.height)
        assertEquals(4, art.tileHeight)
        for (y in 0 until 4) {
            assertEquals(0xFFC8102E.toInt(), art.at(7, y))
            assertEquals(0xFFF2F2F2.toInt(), art.at(8, y))
        }
    }

    @Test
    fun pixelArtIsDrawnFromItsRows() {
        val art = PatternSpec.Pixels("p", listOf("ab..", "....", "....", "...b"), mapOf('a' to 0x112233, 'b' to 0x445566), tile = 16).draw()
        assertEquals(0xFF112233.toInt(), art.at(0, 0))
        assertEquals(0xFF445566.toInt(), art.at(1, 0))
        assertEquals(PatternSpec.CLEAR, art.at(2, 0))
        assertEquals(0xFF445566.toInt(), art.at(-1, -1))
        assertFalse(art.smooth)
    }

    @Test(expected = IllegalArgumentException::class)
    fun raggedPixelArtIsRefused() {
        PatternSpec.Pixels("p", listOf("aa", "a"), mapOf('a' to 0), tile = 16)
    }

    @Test
    fun noiseStaysInRange() {
        val n = PatternSpec.Noise(42)
        repeat(10_000) { val v = n.next(); assertTrue(v >= 0.0 && v < 1.0) }
        assertEquals(PatternSpec.Noise(42).next(), PatternSpec.Noise(42).next(), 0.0)
    }

    @Test
    fun argbKeepsTheColourAndSetsTheAlpha() {
        assertEquals(0x80123456.toInt(), PatternSpec.argb(0x123456, 128 / 255.0 + 1e-9))
        assertEquals(0xFF123456.toInt(), PatternSpec.argb(0x123456, 1.0))
        // Never fully clear: 0 alpha would read as an opaque colour in a raster.
        assertEquals(0x01123456, PatternSpec.argb(0x123456, 0.0))
    }
}
