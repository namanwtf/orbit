package org.orbitmaps.app.map

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The turn arrow's colours ([TurnArrowInk]): the route's own ink, brighter, on every style. */
class TurnArrowInkTest {
    /** Each style with the themes it is drawn in, as RouteInkTest. */
    private val drawn: List<Pair<MapLook, MapTheme>> = MapLooks.ALL.flatMap { look ->
        if (look.auto) listOf(look to MapTheme.DAY, look to MapTheme.NIGHT) else listOf(look to look.base)
    }

    private fun lum(rgb: Int) = TurnArrowInk.luminance(rgb)

    @Test
    fun theTailIsTheRouteColourAndTheHeadAPaleTintOfIt() {
        val day = TurnArrowInk.of(RouteInk.DAY, MapTheme.DAY)
        assertEquals(RouteInk.DAY, day.tail)
        assertEquals(RouteInk.DAY, day.glow)
        // Indigo brightened most of the way to white: a pale lavender, still bluish.
        val h = day.head
        assertTrue(Integer.toHexString(h), (h and 0xFF) >= (h shr 16 and 0xFF) && lum(h) > 0.8)
        val night = TurnArrowInk.of(RouteInk.NIGHT, MapTheme.NIGHT)
        assertEquals(RouteInk.NIGHT, night.tail)
        assertTrue(lum(night.head) > 0.85)
    }

    @Test
    fun onEveryStyleTheHeadIsBrighterThanTheRouteAndStandsOffItsRim() {
        for ((look, theme) in drawn) {
            val fill = RouteInk.fill(look, theme)
            val ink = TurnArrowInk.of(fill, theme)
            val name = "${look.id}/${theme.id}"
            assertTrue(name, lum(ink.head) > lum(ink.tail))
            assertTrue("$name head on its rim", TurnArrowInk.contrast(ink.head, ink.casing) >= 10.0)
            assertTrue("$name tail on its rim", TurnArrowInk.contrast(ink.tail, ink.casing) >= 2.5)
            // The rim is darker than the route's own (white by day, near black at night), so the arrow separates from it.
            val routeRim = RouteInk.driving(look, theme, motorised = true).casing
            assertTrue("$name rim", lum(ink.casing) < lum(routeRim))
            // And darker than the route line itself, which it lies on.
            assertTrue("$name rim on the line", TurnArrowInk.contrast(fill, ink.casing) >= 2.5)
        }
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
    fun aWalkingRouteKeepsItsOwnPlainColour() {
        val plain = (org.orbitmaps.app.nav.SpeedRun.PLAIN and 0xFFFFFF).toInt()
        val ink = TurnArrowInk.of(plain, MapTheme.DAY)
        assertEquals(plain, ink.tail)
        assertTrue(TurnArrowInk.contrast(ink.head, ink.casing) >= 10.0)
    }

    @Test
    fun mixingAndHex() {
        assertEquals(0x000000, TurnArrowInk.mix(0x000000, 0xFFFFFF, 0.0))
        assertEquals(0xFFFFFF, TurnArrowInk.mix(0x000000, 0xFFFFFF, 1.0))
        assertEquals(0x808080, TurnArrowInk.mix(0x000000, 0xFFFFFF, 0.5))
        assertEquals("#05041a", TurnArrowInk.hex(TurnArrowInk.CASING_NIGHT))
        assertEquals(21.0, TurnArrowInk.contrast(0x000000, 0xFFFFFF), 0.01)
    }
}
