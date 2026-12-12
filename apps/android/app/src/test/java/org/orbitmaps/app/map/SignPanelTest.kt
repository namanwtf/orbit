package org.orbitmaps.app.map

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** The signboard panel's sprite geometry ([SignPanel]) at the densities phones have. */
class SignPanelTest {
    private val densities = listOf(0.75f, 1f, 1.5f, 2f, 2.625f, 2.75f, 3f, 3.5f, 4f)

    @Test
    fun pixelRatioIsTheScreensSoTheSpriteIsNeverUpscaled() {
        for (d in densities) {
            val g = SignPanel.of(d)
            assertEquals("density $d", d * 160, g.densityDpi.toFloat(), 0.5f)
            assertEquals("density $d", g.densityDpi / 160f, g.pixelRatio, 1e-6f)
        }
        // A 2.75 phone (440 dpi): 2.75 sprite pixels per dp, as the screen.
        assertEquals(440, SignPanel.of(2.75f).densityDpi)
        assertEquals(2.75f, SignPanel.of(2.75f).pixelRatio, 1e-6f)
    }

    @Test
    fun linesAreWholePixelsAndShowAtTheirSizeInDp() {
        for (d in densities) {
            val g = SignPanel.of(d)
            for ((name, v) in listOf("keyline" to g.keylineWidth, "edge" to g.edgeWidth, "keyline inset" to g.keylineInset, "radius" to g.radius)) {
                assertEquals("$name at $d", Math.round(v).toFloat(), v, 0f)
            }
            assertTrue("keyline at $d", g.keylineWidth >= 1f)
        }
        // At 2.75: a thin keyline (about 1 dp), set about 2 dp in, and about 6 dp corners.
        val g = SignPanel.of(2.75f)
        assertEquals(1.1f, g.keylineWidth / g.pixelRatio, 0.2f)
        assertEquals(2f, g.keylineInset / g.pixelRatio, 0.2f)
        assertEquals(6f, g.radius / g.pixelRatio, 0.2f)
        assertEquals(68, g.size)
    }

    @Test
    fun theContentBoxLiesInsideTheKeyline() {
        for (d in densities) {
            val g = SignPanel.of(d)
            val k = g.content
            for ((x, y) in listOf(k.left to k.top, k.right to k.top, k.left to k.bottom, k.right to k.bottom)) {
                assertTrue("content corner $x,$y at $d", g.insideKeyline(x, y))
            }
            // At least a pixel of sign colour between the keyline and the text box, on every side.
            assertTrue(k.left - g.keylineInner.left >= 1f && g.keylineInner.right - k.right >= 1f)
            assertTrue(k.top - g.keylineInner.top >= 1f && g.keylineInner.bottom - k.bottom >= 1f)
            // The keyline lies inside the panel, the panel inside the bitmap with room for its shadow.
            assertTrue(g.keylineInner.left > g.panel.left + g.keylineInset)
            assertTrue(g.panel.left >= g.shadowBlur && g.size - g.panel.bottom >= g.shadowBlur + g.shadowDy - 1)
        }
    }

    @Test
    fun outsideTheKeylineIsNotInside() {
        val g = SignPanel.of(2.75f)
        val i = g.keylineInner
        assertFalse(g.insideKeyline(i.left - 1, (i.top + i.bottom) / 2))
        // The very corner of the inner box is cut by the keyline's arc.
        assertFalse(g.insideKeyline(i.left + 0.5f, i.top + 0.5f))
        assertTrue(g.insideKeyline((i.left + i.right) / 2, (i.top + i.bottom) / 2))
    }

    @Test
    fun theStretchBandAvoidsTheCornersKeylineAndShadow() {
        for (d in densities) {
            val g = SignPanel.of(d)
            val (a, b) = g.stretch
            assertTrue("stretch at $d", b > a)
            // Every corner arc (panel, edge, keyline) ends at panel edge + radius; the shadow blurs it further.
            assertTrue("start at $d", a >= g.panel.left + g.radius + g.shadowBlur)
            assertTrue("end at $d", b <= g.panel.right - g.radius - g.shadowBlur)
            assertEquals("symmetric at $d", a, g.size - b, 0f)
            // The band is inside the content box, so MapLibre maps the content box to the text box.
            assertTrue(a >= g.content.left && b <= g.content.right)
        }
    }

    @Test
    fun theFixedPartOfTheContentBoxFitsTheSmallestSign() {
        // MapLibre draws the content box's unstretched part at its size; the smallest fitted box (one
        // line of the side branch's 12 px text, plus padding) must be larger or the stretch would go negative.
        val p = SignPanel.TEXT_PADDING_DP
        val smallest = 12 * 1.2 + p[0] + p[2]
        for (d in densities) {
            val g = SignPanel.of(d)
            val fixedInContentDp = (g.content.height - (g.stretch.second - g.stretch.first)) / g.pixelRatio
            assertTrue("density $d: $fixedInContentDp dp", fixedInContentDp < smallest)
        }
    }

    @Test
    fun edgeColourIsTheSignColourDarker() {
        assertEquals(0xFF004E34, SignPanel.edgeColor(0xFF00704A))
        assertEquals(0xFF000000, SignPanel.edgeColor(0xFF000000))
        assertEquals(0xFFB3B3B3, SignPanel.edgeColor(0xFFFFFFFF))
    }

    @Test
    fun theSignLayerUsesThePanelsPadding() {
        val candidates = listOf(File("src/main/assets/styles/orbit-night.json"), File("app/src/main/assets/styles/orbit-night.json"))
        val style = JSONObject(candidates.first { it.isFile }.readText())
        LaneLayers.insert(style, MapTheme.NIGHT)
        val layers = style.getJSONArray("layers")
        val sign = (0 until layers.length()).map { layers.getJSONObject(it) }.first { it.getString("id") == LaneLayers.SIGN }
        val layout = sign.getJSONObject("layout")
        assertEquals("both", layout.getString("icon-text-fit"))
        val pad = layout.getJSONArray("icon-text-fit-padding")
        assertEquals(SignPanel.TEXT_PADDING_DP, (0 until pad.length()).map { pad.getDouble(it) })
        assertEquals("Noto Sans Bold", layout.getJSONArray("text-font").getString(0))
    }
}
