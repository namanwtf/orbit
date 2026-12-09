package org.orbitmaps.app.map

import androidx.compose.ui.graphics.Color
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.orbitmaps.app.settings.OrbitSettings
import org.orbitmaps.app.settings.ThemeMode
import org.orbitmaps.app.ui.theme.Contrast
import org.orbitmaps.app.ui.theme.DayColors
import org.orbitmaps.app.ui.theme.NightColors
import kotlin.math.cbrt
import kotlin.math.pow
import kotlin.math.sqrt

/**
 * The built-in map styles: the list, how a saved id resolves, which theme a
 * look follows, and that every look stays readable (WCAG contrast of its own
 * colours, and the route's accent on its land).
 */
class MapLookTest {
    private fun col(rgb: Int) = Color(0xFF000000.toInt() or (rgb and 0xFFFFFF))

    private fun ratio(a: Int, b: Int) = Contrast.ratio(col(a), col(b))

    /** CIE L*a*b* (D65) of an sRGB colour. */
    private fun lab(rgb: Int): DoubleArray {
        fun lin(v: Int): Double = (v / 255.0).let { if (it <= 0.04045) it / 12.92 else ((it + 0.055) / 1.055).pow(2.4) }
        val r = lin(rgb shr 16 and 0xFF)
        val g = lin(rgb shr 8 and 0xFF)
        val b = lin(rgb and 0xFF)
        val x = (0.4124 * r + 0.3576 * g + 0.1805 * b) / 0.95047
        val y = 0.2126 * r + 0.7152 * g + 0.0722 * b
        val z = (0.0193 * r + 0.1192 * g + 0.9505 * b) / 1.08883
        fun f(t: Double) = if (t > 0.008856) cbrt(t) else 7.787 * t + 16.0 / 116
        return doubleArrayOf(116 * f(y) - 16, 500 * (f(x) - f(y)), 200 * (f(y) - f(z)))
    }

    /** CIE76 colour difference: about 2 is just noticeable, 5 or more is seen at a glance. */
    private fun deltaE(a: Int, b: Int): Double {
        val p = lab(a)
        val q = lab(b)
        return sqrt((p[0] - q[0]).pow(2) + (p[1] - q[1]).pow(2) + (p[2] - q[2]).pow(2))
    }

    @Test
    fun twelveColourLooksAndSixWorldsWithUniqueIdsAndNamesAutoFirst() {
        assertEquals(12, MapLooks.COLOURS.size)
        assertEquals(6, MapLooks.WORLDS.size)
        assertEquals(MapLooks.COLOURS + MapLooks.WORLDS, MapLooks.ALL)
        assertTrue(MapLooks.COLOURS.all { it.world == null })
        assertTrue(MapLooks.WORLDS.all { it.world != null && !it.ownColours && !it.auto })
        assertEquals(18, MapLooks.ALL.size)
        assertEquals(MapLooks.ALL.size, MapLooks.ALL.map { it.id }.toSet().size)
        assertEquals(MapLooks.ALL.size, MapLooks.ALL.map { it.name }.toSet().size)
        assertEquals(MapLooks.AUTO, MapLooks.ALL.first())
        assertTrue(MapLooks.ALL.single { it.auto } == MapLooks.AUTO)
        for (look in MapLooks.ALL) {
            assertTrue(look.id, look.id.matches(Regex("[a-z][a-z-]*")))
            assertTrue(look.id, look.description.isNotBlank() && look.description.length <= 60)
        }
    }

    @Test
    fun defaultIsAuto() {
        assertEquals(MapLooks.AUTO_ID, OrbitSettings().mapLook)
        assertEquals(MapLooks.AUTO, MapLooks.byId(OrbitSettings().mapLook))
    }

    @Test
    fun unknownOrMissingIdIsAuto() {
        assertEquals(MapLooks.AUTO, MapLooks.byId(null))
        assertEquals(MapLooks.AUTO, MapLooks.byId(""))
        assertEquals(MapLooks.AUTO, MapLooks.byId("a-look-that-was-removed"))
        assertEquals(MapLooks.AUTO, MapLooks.byId("INK"))
        for (look in MapLooks.ALL) assertEquals(look, MapLooks.byId(look.id))
    }

    @Test
    fun autoKeepsTheThemeSettingAndAFixedLookPinsItsBase() {
        for (chosen in ThemeMode.entries) {
            assertEquals(chosen, MapLooks.themeMode(MapLooks.AUTO, chosen))
            for (look in MapLooks.ALL.filter { !it.auto }) {
                val want = if (look.base == MapTheme.NIGHT) ThemeMode.NIGHT else ThemeMode.DAY
                // The user's look wins over the Theme setting and the sunset switch (also while navigating).
                assertEquals(look.id, want, MapLooks.themeMode(look, chosen))
            }
        }
    }

    @Test
    fun theClassicsAndAutoDrawTheTemplatesOwnColours() {
        assertTrue(MapLooks.AUTO.ownColours)
        assertTrue(MapLooks.ORBIT_DAY.ownColours && MapLooks.ORBIT_DAY.base == MapTheme.DAY)
        assertTrue(MapLooks.ORBIT_NIGHT.ownColours && MapLooks.ORBIT_NIGHT.base == MapTheme.NIGHT)
        assertEquals("", MapLooks.AUTO.styleKey)
        for (look in MapLooks.ALL.filter { !it.ownColours }) assertEquals(look.id, look.styleKey)
    }

    @Test
    fun labelsStandOutFromTheirHalosAndTheLand() {
        val bad = ArrayList<String>()
        for (look in MapLooks.ALL) {
            val p = look.palette
            for ((what, fg) in listOf("label" to p.label, "strong label" to p.labelStrong, "water label" to p.waterLabel, "poi" to p.poi)) {
                val r = ratio(fg, p.halo)
                if (r < Contrast.TEXT) bad += "${look.id}: $what on halo %.2f".format(r)
            }
            for ((what, fg) in listOf("label" to p.label, "strong label" to p.labelStrong, "poi" to p.poi)) {
                val r = ratio(fg, p.land)
                if (r < 3.0) bad += "${look.id}: $what on land %.2f".format(r)
            }
        }
        assertTrue(bad.joinToString("\n"), bad.isEmpty())
    }

    /**
     * Major roads (motorway and trunk, the widest the style draws) read
     * against the land: a road is its edge with its fill inside, so the one
     * that stands out more counts.
     */
    @Test
    fun majorRoadsStandOutFromTheLand() {
        val bad = ArrayList<String>()
        for (look in MapLooks.ALL) {
            val p = look.palette
            for ((what, fill) in listOf("motorway" to p.motorway, "trunk" to p.trunk)) {
                val r = maxOf(ratio(fill, p.land), ratio(p.casingHighway, p.land))
                if (r < 1.5) bad += "${look.id}: $what %.2f".format(r)
            }
        }
        assertTrue(bad.joinToString("\n"), bad.isEmpty())
    }

    @Test
    fun waterIsTellableFromLand() {
        for (look in MapLooks.ALL) {
            val d = deltaE(look.palette.water, look.palette.land)
            assertTrue("${look.id}: water vs land ΔE %.1f".format(d), d >= 5.0)
        }
    }

    /** The route keeps its base theme's accent in every look: it must still stand out (WCAG graphics, 3:1). */
    @Test
    fun theRouteAccentStandsOutOnEveryLooksLand() {
        for (look in MapLooks.ALL) {
            val accent = (if (look.base == MapTheme.NIGHT) NightColors else DayColors).accent
            val r = Contrast.ratio(accent, col(look.palette.land))
            assertTrue("${look.id}: route on land %.2f".format(r), r >= Contrast.GRAPHIC)
        }
    }

    /** A night look must be dark and a day look light: the UI panels, the sprite and every overlay follow the base. */
    @Test
    fun aLooksLandMatchesItsBase() {
        for (look in MapLooks.ALL) {
            val l = Contrast.luminance(col(look.palette.land))
            if (look.base == MapTheme.NIGHT) assertTrue(look.id, l < 0.05) else assertTrue(look.id, l > 0.7)
        }
        assertFalse(MapLooks.ALL.none { it.base == MapTheme.NIGHT && !it.ownColours })
    }
}
