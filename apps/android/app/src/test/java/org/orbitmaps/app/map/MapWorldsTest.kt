package org.orbitmaps.app.map

import androidx.compose.ui.graphics.Color
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.orbitmaps.app.ui.theme.Contrast
import org.orbitmaps.app.ui.theme.DayColors
import org.orbitmaps.app.ui.theme.NightColors
import kotlin.math.cbrt
import kotlin.math.pow
import kotlin.math.sqrt

/**
 * The worlds keep the map usable: while navigating the route must stay as
 * easy to see as on the plain map, on the ground and on every texture, glow
 * and overlay a world paints under it; labels stay readable on the textures.
 * (MapLookTest's checks of every look's palette hold for the worlds too.)
 */
class MapWorldsTest {
    private fun col(argb: Int) = Color(0xFF000000.toInt() or (argb and 0xFFFFFF))

    /** [top] (ARGB, its own alpha times [alpha]) over the opaque [under] (RGB). */
    private fun over(top: Int, under: Int, alpha: Double = 1.0): Int {
        val a = ((top ushr 24) / 255.0) * alpha
        fun ch(s: Int) = (((top shr s) and 0xFF) * a + ((under shr s) and 0xFF) * (1 - a)).toInt().coerceIn(0, 255)
        return (ch(16) shl 16) or (ch(8) shl 8) or ch(0)
    }

    private fun accent(look: MapLook) = (if (look.base == MapTheme.NIGHT) NightColors else DayColors).accent

    private fun casing(look: MapLook) = col(OrbitStyle.routeCasing(look.base).removePrefix("#").toInt(16))

    /**
     * Can the route be seen on [ground]? Its blue fill or its dark rim must
     * stand out at 3:1 (WCAG graphics), as on the plain map's land.
     */
    private fun routeSeenOn(look: MapLook, ground: Int): Double =
        maxOf(Contrast.ratio(accent(look), col(ground)), Contrast.ratio(casing(look), col(ground)))

    /** Every colour a world paints on the ground under the route, with what it is. */
    private fun groundColours(look: MapLook): List<Pair<String, Int>> {
        val p = look.palette
        val w = look.world!!
        val out = ArrayList<Pair<String, Int>>()
        val patterns = w.patterns.associateBy { it.id }
        val landuse = over(0xFF000000.toInt() or p.landuse, p.land, w.landuseOpacity ?: 1.0)
        val areas = listOf("land" to p.land, "landuse" to landuse, "park" to p.park, "wood" to p.wood, "sand" to p.sand, "water" to p.water, "building" to p.building)
        out += areas
        // Textures: every pixel, see-through ones over the land.
        for (id in listOfNotNull(w.ground) + w.fills.values) {
            for (px in patterns.getValue(id).draw().colours) out += "$id %08x".format(px) to over(px, p.land)
        }
        // The overlay over every area.
        w.overlay?.let { o ->
            for (px in patterns.getValue(o.pattern).draw().colours) for ((what, under) in areas) out += "${o.pattern} over $what" to over(px, under, o.opacity)
        }
        // Glows at their full opacity (their blurred edges are fainter) over the land.
        w.glow?.let { g -> for (c in listOf(g.highway, g.major)) out += "glow %06x".format(c) to over(0xFF000000.toInt() or c, p.land, g.opacity) }
        // Outlines of areas.
        for (o in w.outlines) out += "outline of ${o.of}" to o.colour
        return out
    }

    @Test
    fun theRouteIsSeenOnEverythingAWorldPaintsUnderIt() {
        val bad = ArrayList<String>()
        for (look in MapLooks.WORLDS) {
            for ((what, c) in groundColours(look)) {
                val r = routeSeenOn(look, c)
                if (r < Contrast.GRAPHIC) bad += "${look.id}: route on $what (%06x) %.2f".format(c, r)
            }
        }
        assertTrue(bad.joinToString("\n"), bad.isEmpty())
    }

    /** A texture's average is what the eye sees at a glance: the route's own blue stands out on it, as on a plain land. */
    @Test
    fun theRouteStandsOutOnTheGroundsTexture() {
        for (look in MapLooks.WORLDS) {
            val ground = look.world!!.ground ?: continue
            val mean = mean(look.world!!.patterns.single { it.id == ground }.draw(), look.palette.land)
            val r = Contrast.ratio(accent(look), col(mean))
            assertTrue("${look.id}: route on its ground %.2f".format(r), r >= Contrast.GRAPHIC)
            // Names on the textured ground, as on the plain land.
            for ((what, fg) in listOf("label" to look.palette.label, "strong label" to look.palette.labelStrong)) {
                val t = Contrast.ratio(col(fg), col(mean))
                assertTrue("${look.id}: $what on its ground %.2f".format(t), t >= 3.0)
            }
        }
    }

    /** The route's blue is not a road colour of any world: a road crossing it is never mistaken for it. */
    @Test
    fun noRoadLooksLikeTheRoute() {
        val bad = ArrayList<String>()
        for (look in MapLooks.WORLDS) {
            val a = accent(look).let { (((it.red * 255).toInt()) shl 16) or (((it.green * 255).toInt()) shl 8) or (it.blue * 255).toInt() }
            val p = look.palette
            val roads = listOf(p.motorway, p.trunk, p.primary, p.secondary, p.minor, p.service) + listOfNotNull(look.world!!.glow?.highway, look.world!!.glow?.major)
            for (c in roads) {
                val d = deltaE(a, c)
                if (d < 20) bad += "${look.id}: road %06x vs route ΔE %.1f".format(c, d)
            }
        }
        assertTrue(bad.joinToString("\n"), bad.isEmpty())
    }

    /**
     * Roads never look like water: each road fill, and each road edge that
     * shows (not the land's own colour), differs by ΔE ≥ 20 from each colour
     * water is drawn in at a city overview (its fill, its texture's average,
     * its waterway lines, its outline when drawn there).
     */
    @Test
    fun roadsAndWaterAreToldApart() {
        val bad = ArrayList<String>()
        for (look in MapLooks.WORLDS) {
            val p = look.palette
            val w = look.world!!
            val edges = listOf(p.casing, p.casingMajor, p.casingHighway).filter { deltaE(it, p.land) > 5 }
            val roads = listOf(p.motorway, p.trunk, p.primary, p.secondary, p.minor) + edges + listOfNotNull(w.kerb?.colour)
            val texture = w.fills[MapWorld.Area.WATER]?.let { id -> mean(w.patterns.single { it.id == id }.draw(), p.water) }
            val outlines = w.outlines.filter { it.of == "water" && (it.minZoom ?: 0.0) <= CITY_ZOOM }.map { it.colour }
            val water = listOf(p.water, p.waterLine) + listOfNotNull(texture) + outlines
            for (r in roads) for (wc in water) {
                val d = deltaE(r, wc)
                if (d < 20) bad += "${look.id}: road %06x vs water %06x ΔE %.1f".format(r, wc, d)
            }
        }
        assertTrue(bad.joinToString("\n"), bad.isEmpty())
    }

    @Test
    fun worldsAreOriginalAndNamedPlainly() {
        assertEquals(listOf("quest-map", "neon-grid", "tactical", "cartoon", "pixel-land", "rally"), MapWorlds.ALL.map { it.id })
        for (look in MapWorlds.ALL) {
            assertTrue(look.id, look.description.isNotBlank() && look.description.length <= 60)
            // Every texture is drawn in code: ids name the world they belong to.
            for (spec in look.world!!.patterns) assertTrue(spec.id, spec.id.startsWith(look.id.substringBefore('-')))
        }
    }

    @Test
    fun aWorldsLabelsKeepTheirHalo() {
        for (look in MapLooks.WORLDS) {
            val l = look.world!!.labels
            l.haloWidth?.let { assertTrue(look.id, it >= 1.2) }
            l.spacing?.let { assertTrue(look.id, it in 0.0..0.35) }
        }
    }

    private companion object {
        /** The city overview the e2e frames show (ScenarioE2ETest.WORLD_CITY_ZOOM). */
        const val CITY_ZOOM = 12.0
    }

    private fun mean(art: PatternArt, under: Int): Int {
        var r = 0L
        var g = 0L
        var b = 0L
        for (px in art.pixels) {
            val c = over(px, under)
            r += (c shr 16) and 0xFF
            g += (c shr 8) and 0xFF
            b += c and 0xFF
        }
        val n = art.pixels.size
        return ((r / n).toInt() shl 16) or ((g / n).toInt() shl 8) or (b / n).toInt()
    }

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

    private fun deltaE(a: Int, b: Int): Double {
        val p = lab(a)
        val q = lab(b)
        return sqrt((p[0] - q[0]).pow(2) + (p[1] - q[1]).pow(2) + (p[2] - q[2]).pow(2))
    }
}
