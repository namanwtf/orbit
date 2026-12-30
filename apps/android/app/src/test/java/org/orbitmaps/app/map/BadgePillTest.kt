package org.orbitmaps.app.map

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.math.sqrt

/** The route preview's time badge sprite geometry ([BadgePill]) at the densities phones have. */
class BadgePillTest {
    private val densities = listOf(0.75f, 1f, 1.5f, 2f, 2.625f, 2.75f, 3f, 3.5f, 4f)

    @Test
    fun pixelRatioIsTheScreensSoThePillIsNeverScaled() {
        for (d in densities) {
            val g = BadgePill.of(d)
            assertEquals("density $d", d * 160, g.densityDpi.toFloat(), 0.5f)
            assertEquals("density $d", g.densityDpi / 160f, g.pixelRatio, 1e-6f)
        }
        // A 2.625 phone (the e2e emulator, 420 dpi): 26 px ends, a 3 px rim, a 63 px square.
        val g = BadgePill.of(2.625f)
        assertEquals(26f, g.radius, 0f)
        assertEquals(3f, g.rim, 0f)
        assertEquals(63, g.size)
    }

    @Test
    fun aSquareOfTwiceTheRadiusPlusFourDp() {
        for (d in densities) {
            val g = BadgePill.of(d)
            for ((name, v) in listOf("margin" to g.margin, "radius" to g.radius, "rim" to g.rim)) {
                assertEquals("$name at $d", Math.round(v).toFloat(), v, 0f)
                assertTrue("$name at $d", v >= 1f)
            }
            assertEquals("side at $d", 2 * g.radius + 4 * g.pixelRatio, g.size.toFloat(), 3f)
            assertEquals("radius at $d", BadgePill.RADIUS_DP * g.pixelRatio, g.radius, 0.5f)
            // The pill inside the bitmap, with its margin on every side.
            assertTrue(g.body.left >= 1f && g.body.top >= 1f && g.body.right <= g.size - 1f && g.body.bottom <= g.size - 1f)
            assertEquals(g.body.left, g.size - g.body.right, 0f)
        }
    }

    @Test
    fun theStretchZonesLeaveOutTheRoundEndsAndTheRimArcs() {
        for (d in densities) {
            val g = BadgePill.of(d)
            val (a, b) = g.stretch
            assertTrue("a band at $d", b - a >= 2f)
            assertTrue("inside the bitmap at $d", a > 0f && b < g.size)
            // Each arc (pill edge, rim) ends at the body's edge + the radius: the band starts there or later.
            assertTrue("start at $d", a >= g.body.left + g.radius)
            assertTrue("end at $d", b <= g.body.right - g.radius)
            assertTrue("rim arc at $d", a >= g.rimLine.left + g.rimRadius && b <= g.rimLine.right - g.rimRadius)
            assertEquals("symmetric at $d", a, g.size - b, 0f)
            // Every column of the band is the same: rim, fill, rim (so stretching it changes no shape).
            for (x in listOf(a, (a + b) / 2, b)) {
                assertTrue(g.onPill(x, g.body.top + 0.1f) && !g.insideRim(x, g.body.top + 0.1f))
                assertTrue(g.insideRim(x, g.inner.top + 0.1f))
                assertTrue(g.insideRim(x, g.size / 2f))
            }
        }
    }

    @Test
    fun theContentBoxIsTheFlatMiddleAndTheWholeHeight() {
        for (d in densities) {
            val g = BadgePill.of(d)
            val k = g.content
            val (a, b) = g.stretch
            // Across: exactly the flat middle, so the fitted text box never reaches a round end.
            assertEquals(a, k.left, 0f)
            assertEquals(b, k.right, 0f)
            assertTrue(k.left >= g.body.left + g.radius && k.right <= g.body.right - g.radius)
            // Down: the whole bitmap, so a width fit draws the pill at its own height (nothing stretched).
            assertEquals(0f, k.top, 0f)
            assertEquals(g.size.toFloat(), k.bottom, 0f)
            // Inside the bitmap.
            assertTrue(k.left >= 0f && k.right <= g.size && k.top >= 0f && k.bottom <= g.size)
        }
    }

    @Test
    fun thePillHasRoundEnds() {
        for (d in densities) {
            val g = BadgePill.of(d)
            val r = g.radius
            val half = g.body.height / 2
            // The ends' radius is (all but) half the pill's height: a pill, not a rounded box.
            assertTrue("radius $r of half-height $half at $d", r >= 0.85f * half && r <= half)
            // The cut-off corners are off the pill; the middle of each end is on it, and so is the rim there.
            val off = r * (1 - 1 / sqrt(2f)) * 0.6f
            for ((x, y) in listOf(
                g.body.left + off to g.body.top + off, g.body.right - off to g.body.top + off,
                g.body.left + off to g.body.bottom - off, g.body.right - off to g.body.bottom - off,
            )) {
                assertFalse("corner $x,$y at $d", g.onPill(x, y))
            }
            val cy = g.size / 2f
            assertTrue(g.onPill(g.body.left + 0.1f, cy) && !g.insideRim(g.body.left + 0.1f, cy))
            assertTrue(g.onPill(g.body.right - 0.1f, cy) && !g.insideRim(g.body.right - 0.1f, cy))
            assertFalse(g.onPill(g.body.left - 0.5f, cy))
        }
    }

    @Test
    fun theTextLineFitsInsideTheRimWithTheSameRoomAboveAndBelow() {
        for (d in densities) {
            val g = BadgePill.of(d)
            // MapLibre's line box for the badge text, centred on the pill (a width fit centres both on the anchor).
            val line = BadgePill.LINE_BOX_DP * g.pixelRatio
            val room = (g.inner.height - line) / 2
            assertTrue("room $room px at $d", room >= 0.5f * g.pixelRatio)
            // Centred: the line's middle is the pill's middle.
            assertEquals((g.inner.top + g.inner.bottom) / 2, g.size / 2f, 0.01f)
        }
    }

    @Test
    fun paddingIsEven() {
        val p = BadgePill.TEXT_PADDING_DP
        assertEquals(4, p.size)
        assertEquals("left and right", p[1], p[3], 0f)
        assertEquals("top and bottom", p[0], p[2], 0f)
        assertTrue(p.all { it >= 0f })
        assertEquals("width", BadgePill.TEXT_FIT)
    }

    @Test
    fun theBadgeLayerTakesTheGeometrysFitAndPadding() {
        // RouteExtras builds the layer from these (no literal fit or padding of its own).
        val src = listOf(File("src/main/java/org/orbitmaps/app/map/RouteExtras.kt"), File("app/src/main/java/org/orbitmaps/app/map/RouteExtras.kt")).first { it.isFile }.readText()
        assertTrue(src.contains("PropertyFactory.iconTextFit(BadgePill.TEXT_FIT)"))
        assertTrue(src.contains("PropertyFactory.iconTextFitPadding(BadgePill.TEXT_PADDING_DP.toTypedArray())"))
        // The stretchable pill is never given to the style builder (MapLibre 13.8 would drop its stretch there).
        val addImages = src.substringAfter("fun addImages(").substringBefore("\n    }")
        assertFalse(addImages.contains("badge("))
        assertTrue(src.substringAfter("fun install(").contains("style.addImage(BADGE_IMAGE, b.bitmap, b.stretchX, b.stretchY, b.content)"))
    }
}
