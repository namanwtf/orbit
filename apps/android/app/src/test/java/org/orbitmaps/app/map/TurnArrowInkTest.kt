package org.orbitmaps.app.map

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The turn arrow's colours and glow ([TurnArrowInk]) and proportions ([TurnArrowLayers]): the route's own, on every style. */
class TurnArrowInkTest {
    /** Each style and world with the themes it is drawn in, as RouteInkTest. */
    private val drawn: List<Pair<MapLook, MapTheme>> = MapLooks.ALL.flatMap { look ->
        if (look.auto) listOf(look to MapTheme.DAY, look to MapTheme.NIGHT) else listOf(look to look.base)
    }

    private fun lum(rgb: Int) = TurnArrowInk.luminance(rgb)

    @Test
    fun theCoreIsANearWhiteLavenderTintOfTheRouteColour() {
        // At night a pale lavender off white.
        val night = TurnArrowInk.of(RouteInk.NIGHT, MapTheme.NIGHT)
        assertEquals("#f2f0ff", TurnArrowInk.hex(night.core))
        // By day a touch deeper, so it holds on the light map.
        val day = TurnArrowInk.of(RouteInk.DAY, MapTheme.DAY)
        assertEquals("#dbd8ff", TurnArrowInk.hex(day.core))
        assertTrue(lum(day.core) < lum(night.core))
        // Both near white, and still the route's hue, bluish violet.
        for (c in listOf(day.core, night.core)) {
            assertTrue(TurnArrowInk.hex(c), lum(c) > 0.65)
            assertTrue(TurnArrowInk.hex(c), (c and 0xFF) >= (c shr 16 and 0xFF) && (c and 0xFF) > (c shr 8 and 0xFF))
        }
    }

    @Test
    fun onEveryStyleAndWorldTheEdgeAndGlowAreTheRoutesColourAndTheCoreKeeps3To1OnItsEdge() {
        for ((look, theme) in drawn) {
            val route = RouteInk.fill(look, theme)
            val ink = TurnArrowInk.of(route, theme)
            val name = "${look.id}/${theme.id} core ${TurnArrowInk.hex(ink.core)} edge ${TurnArrowInk.hex(ink.edge)}"
            // A light tint of the route: far lighter, clearly another colour (CIE ΔE).
            assertTrue(name, lum(ink.core) > lum(route))
            assertTrue("$name differs from the route", RouteInk.deltaE(ink.core, route) >= 40.0)
            // The edge stands off the core...
            assertTrue("$name on its edge", TurnArrowInk.contrast(ink.core, ink.edge) >= 3.0)
            // ...and is the route's own colour, at most a little deepened (a light world colour, the neon lime).
            assertTrue("$name edge is the route's", (0..40).any { TurnArrowInk.mix(route and 0xFFFFFF, 0x000000, it / 100.0) == ink.edge })
            // The glow is the route's colour, the sweep's halo the route's lightened.
            assertEquals(name, route and 0xFFFFFF, ink.glow)
            assertTrue(name, lum(ink.flare) > lum(route))
            assertEquals(name, 0xFFFFFF, ink.shine)
        }
        // On the indigo routes the edge is the route's colour, all but unchanged.
        for ((route, theme) in listOf(RouteInk.DAY to MapTheme.DAY, RouteInk.NIGHT to MapTheme.NIGHT)) {
            val ink = TurnArrowInk.of(route, theme)
            assertTrue(TurnArrowInk.hex(ink.edge), RouteInk.deltaE(ink.edge, route) <= 6.0)
        }
        assertEquals(RouteInk.DAY, TurnArrowInk.of(RouteInk.DAY, MapTheme.DAY).edge)
    }

    @Test
    fun theGlowIsWideAndSoftAtNightAndSubtleByDay() {
        val day = TurnArrowInk.of(RouteInk.DAY, MapTheme.DAY)
        val night = TurnArrowInk.of(RouteInk.NIGHT, MapTheme.NIGHT)
        assertTrue(night.glowOpacity > day.glowOpacity)
        assertTrue(night.glowShare > day.glowShare)
        assertTrue(night.glowBlurShare > day.glowBlurShare)
        assertTrue(day.glowOpacity <= 0.35f)
        assertTrue(night.glowOpacity in 0.6f..0.9f)
        // Round the whole arrow: wider than its edge.
        for (ink in listOf(day, night)) assertTrue(ink.glowShare > TurnArrowLayers.EDGE_SHARE)
        // The sweep's halo blooms past the glow, so the light shows passing even on the night glow.
        assertTrue(TurnArrowLayers.FLARE_SHARE > night.glowShare)
    }

    @Test
    fun aFaintDarkShadowLiftsIt() {
        // The route chevrons' own soft dark edge: black at 0x4d.
        val ink = TurnArrowInk.of(RouteInk.DAY, MapTheme.DAY)
        assertEquals(0x000000, ink.shadow)
        assertEquals(0x4d / 255f, ink.shadowOpacity, 1e-6f)
        assertTrue(TurnArrowLayers.SHADOW_SHARE > TurnArrowLayers.EDGE_SHARE)
    }

    @Test
    fun aWalkingRouteIsLitTheSameWay() {
        val plain = (org.orbitmaps.app.nav.SpeedRun.PLAIN and 0xFFFFFF).toInt()
        for (theme in listOf(MapTheme.DAY, MapTheme.NIGHT)) {
            val ink = TurnArrowInk.of(plain, theme)
            assertTrue(TurnArrowInk.contrast(ink.core, ink.edge) >= 3.0)
            assertTrue(lum(ink.core) > lum(plain))
            assertEquals(plain, ink.glow)
        }
        // A route colour too light to edge a near-white core is deepened just enough.
        val core = TurnArrowInk.mix(0xE6FF3B, 0xFFFFFF, TurnArrowInk.NIGHT_LIGHT)
        val edge = TurnArrowInk.edge(0xE6FF3B, core)
        assertTrue(TurnArrowInk.contrast(core, edge) >= TurnArrowInk.MIN_EDGE_CONTRAST)
        assertTrue(TurnArrowInk.contrast(core, TurnArrowInk.mix(edge, 0xE6FF3B, 0.1)) < TurnArrowInk.MIN_EDGE_CONTRAST)
    }

    @Test
    fun theBodyCoversTheRouteAndTheHeadIsABigArrowhead() {
        for (i in TurnArrowLayers.ZOOMS.indices) {
            val route = TurnArrowLayers.ROUTE_W[i]
            val body = TurnArrowLayers.bodyWidth(i)
            assertTrue("zoom ${TurnArrowLayers.ZOOMS[i]}", body > route)
            // Its edge is wider than the route's own rim (OrbitStyle.casingWidth: 6, 16, 38), so none of the route shows past it; and thin.
            assertTrue(TurnArrowLayers.edgeWidth(i) > doubleArrayOf(6.0, 16.0, 38.0)[i])
            assertTrue((TurnArrowLayers.edgeWidth(i) - body) / 2 <= 0.15 * body)
            assertTrue(TurnArrowLayers.headWidth(i) >= 2 * body)
        }
        assertTrue(TurnArrowLayers.HEAD_WIDTH in 2.2..2.5)
        assertTrue(TurnArrowLayers.HEAD_LENGTH in 1.4..1.8)
        // About the maneuver glyph's head: some 36°-40° each side of its point.
        val half = Math.toDegrees(Math.atan((TurnArrowLayers.HEAD_WIDTH / 2 - TurnArrowLayers.HEAD_ROUND) / (TurnArrowLayers.HEAD_LENGTH - 2 * TurnArrowLayers.HEAD_ROUND)))
        assertTrue("$half", half in 34.0..42.0)
    }

    @Test
    fun batterySaverDropsEveryGlowLayer() {
        for (level in listOf(RouteLevel.GROUND, RouteLevel.RAISED, RouteLevel.TUNNEL)) {
            assertTrue(TurnArrowLayers.glow(level) in TurnArrowLayers.GLOW_IDS)
            assertTrue(TurnArrowLayers.glowTail(level) in TurnArrowLayers.GLOW_IDS)
        }
        assertEquals(6, TurnArrowLayers.GLOW_IDS.size)
    }

    @Test
    fun mixingAndHex() {
        assertEquals(0x000000, TurnArrowInk.mix(0x000000, 0xFFFFFF, 0.0))
        assertEquals(0xFFFFFF, TurnArrowInk.mix(0x000000, 0xFFFFFF, 1.0))
        assertEquals(0x808080, TurnArrowInk.mix(0x000000, 0xFFFFFF, 0.5))
        assertEquals("#05041a", TurnArrowInk.hex(0x05041A))
        assertEquals(21.0, TurnArrowInk.contrast(0x000000, 0xFFFFFF), 0.01)
    }
}
