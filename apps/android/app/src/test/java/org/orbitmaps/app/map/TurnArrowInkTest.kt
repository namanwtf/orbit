package org.orbitmaps.app.map

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The turn arrow's colours ([TurnArrowInk]) and proportions ([TurnArrowLayers]): the route's own, on every style. */
class TurnArrowInkTest {
    /** Each style and world with the themes it is drawn in, as RouteInkTest. */
    private val drawn: List<Pair<MapLook, MapTheme>> = MapLooks.ALL.flatMap { look ->
        if (look.auto) listOf(look to MapTheme.DAY, look to MapTheme.NIGHT) else listOf(look to look.base)
    }

    private fun lum(rgb: Int) = TurnArrowInk.luminance(rgb)

    @Test
    fun theFillIsALightTintOfTheRouteColour() {
        // By day the indigo goes to a soft periwinkle, near the night route colour.
        val day = TurnArrowInk.of(RouteInk.DAY, MapTheme.DAY)
        assertEquals("#897fff", TurnArrowInk.hex(day.fill))
        assertTrue(RouteInk.deltaE(day.fill, RouteInk.NIGHT) < 6.0)
        // At night the lighter indigo goes to a pale lavender.
        val night = TurnArrowInk.of(RouteInk.NIGHT, MapTheme.NIGHT)
        assertEquals("#d8d5ff", TurnArrowInk.hex(night.fill))
        // Both still the route's hue, bluish violet.
        for (c in listOf(day.fill, night.fill)) assertTrue(TurnArrowInk.hex(c), (c and 0xFF) >= (c shr 16 and 0xFF) && (c and 0xFF) > (c shr 8 and 0xFF))
    }

    @Test
    fun onEveryStyleAndWorldTheFillIsClearOfTheRouteAndKeeps3To1OnItsRim() {
        for ((look, theme) in drawn) {
            val route = RouteInk.fill(look, theme)
            val ink = TurnArrowInk.of(route, theme)
            val name = "${look.id}/${theme.id} ${TurnArrowInk.hex(ink.fill)}"
            // Lighter than the route, and clearly another colour (CIE ΔE).
            assertTrue(name, lum(ink.fill) > lum(route))
            assertTrue("$name differs from the route", RouteInk.deltaE(ink.fill, route) >= 25.0)
            // Its rim is the route's own, and the fill stands off it.
            assertEquals(name, RouteInk.driving(look, theme, motorised = true).casing, ink.rim)
            assertTrue("$name on its rim", TurnArrowInk.contrast(ink.fill, ink.rim) >= 3.0)
            // The glow is in the route's colour.
            assertEquals(name, route and 0xFFFFFF, ink.glow)
        }
    }

    @Test
    fun theShadowIsTheChevronsSoftDarkEdge() {
        val ink = TurnArrowInk.of(RouteInk.DAY, MapTheme.DAY)
        assertEquals(0x000000, ink.shadow)
        assertEquals(0x4d / 255f, ink.shadowOpacity, 1e-6f)
    }

    @Test
    fun theGlowCarriesAtNightAndStaysFaintByDay() {
        val day = TurnArrowInk.of(RouteInk.DAY, MapTheme.DAY)
        val night = TurnArrowInk.of(RouteInk.NIGHT, MapTheme.NIGHT)
        assertTrue(night.glowOpacity > day.glowOpacity)
        assertTrue(day.glowOpacity <= 0.2f)
        assertTrue(night.glowOpacity in 0.3f..0.6f)
    }

    @Test
    fun aWalkingRouteIsTintedTheSameWayAndStaysClearOfItsRim() {
        val plain = (org.orbitmaps.app.nav.SpeedRun.PLAIN and 0xFFFFFF).toInt()
        for (theme in listOf(MapTheme.DAY, MapTheme.NIGHT)) {
            val ink = TurnArrowInk.of(plain, theme)
            assertTrue(TurnArrowInk.contrast(ink.fill, ink.rim) >= 3.0)
            assertTrue(lum(ink.fill) >= lum(plain))
        }
        // A colour already too light for a white rim is deepened instead.
        val pale = TurnArrowInk.tint(0xC8C4FF, 0xFFFFFF, 0.35)
        assertTrue(TurnArrowInk.contrast(pale, 0xFFFFFF) >= TurnArrowInk.MIN_RIM_CONTRAST)
    }

    @Test
    fun theBodyCoversTheRouteAndTheHeadIsABigArrowhead() {
        for (i in TurnArrowLayers.ZOOMS.indices) {
            val route = TurnArrowLayers.ROUTE_W[i]
            val body = TurnArrowLayers.bodyWidth(i)
            assertTrue("zoom ${TurnArrowLayers.ZOOMS[i]}", body > route)
            // Its rim is wider than the route's own rim (OrbitStyle.casingWidth: 6, 16, 38), so none of the route shows past it.
            assertTrue(TurnArrowLayers.rimWidth(i) > doubleArrayOf(6.0, 16.0, 38.0)[i])
            assertTrue(TurnArrowLayers.headWidth(i) >= 2 * body)
        }
        assertTrue(TurnArrowLayers.HEAD_WIDTH in 2.2..2.5)
        assertTrue(TurnArrowLayers.HEAD_LENGTH in 1.4..1.8)
        // About the maneuver glyph's head: some 36°-40° each side of its point.
        val half = Math.toDegrees(Math.atan((TurnArrowLayers.HEAD_WIDTH / 2 - TurnArrowLayers.HEAD_ROUND) / (TurnArrowLayers.HEAD_LENGTH - 2 * TurnArrowLayers.HEAD_ROUND)))
        assertTrue("$half", half in 34.0..42.0)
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
