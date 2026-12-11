package org.orbitmaps.app.map

import androidx.compose.ui.graphics.Color
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.orbitmaps.app.nav.SpeedRun
import org.orbitmaps.app.ui.theme.Contrast

/**
 * The route's one colour while navigating ([RouteInk]): for every built-in
 * map style and world, in each theme it is drawn in, no road class looks
 * like it (on the browse map and on the quieter driving map, [DrivingMap]),
 * it is none of the preview's speed colours, and it stands out on the ground.
 */
class RouteInkTest {
    private fun col(rgb: Int) = Color(0xFF000000.toInt() or (rgb and 0xFFFFFF))

    /** Each style with the themes it is drawn in: Auto and its classics follow the day/night switch. */
    private val drawn: List<Pair<MapLook, MapTheme>> = MapLooks.ALL.flatMap { look ->
        if (look.auto) listOf(look to MapTheme.DAY, look to MapTheme.NIGHT) else listOf(look to look.base)
    }

    @Test
    fun thereAreEighteenStylesAndWorlds() {
        assertEquals(18, MapLooks.ALL.size)
    }

    @Test
    fun indigoByDayALighterIndigoOnDarkStyles() {
        assertEquals(0x4A3AFF, RouteInk.driving(MapLooks.AUTO, MapTheme.DAY, motorised = true).fill)
        assertEquals(0x8F86FF, RouteInk.driving(MapLooks.AUTO, MapTheme.NIGHT, motorised = true).fill)
        assertEquals(0x4A3AFF, RouteInk.fill(MapLooks.PAPER, MapTheme.DAY))
        assertEquals(0x8F86FF, RouteInk.fill(MapLooks.INK, MapTheme.NIGHT))
        // A white rim by day, the dark one at night.
        assertEquals(0xFFFFFF, RouteInk.driving(MapLooks.AUTO, MapTheme.DAY, motorised = true).casing)
        assertEquals(OrbitStyle.routeCasing(MapTheme.NIGHT), LookPalette.hex(RouteInk.driving(MapLooks.AUTO, MapTheme.NIGHT, motorised = true).casing))
        // Walking and cycling keep their own colour (the plain one they are drawn in).
        assertNull(RouteInk.driving(MapLooks.AUTO, MapTheme.DAY, motorised = false).fill)
    }

    /** While driving a car route, the expected-speed colours are still shown (a band down the route's middle). */
    @Test
    fun theSpeedColoursStillShowWhileDriving() {
        for ((look, theme) in drawn) assertTrue(look.id, RouteInk.driving(look, theme, motorised = true).speedBand)
        // A walking or cycling route is in its one plain colour, as before: nothing to band.
        assertTrue(!RouteInk.driving(MapLooks.AUTO, MapTheme.DAY, motorised = false).speedBand)
        // The band's layers: on the ground and over the bridges (the whole line and its coloured pieces), and in tunnels.
        assertEquals(5, RouteExtras.SPEED_BAND_IDS.toSet().size)
        assertTrue(RouteExtras.SPEED_BAND_IDS.containsAll(RouteExtras.SPEED_BAND_WHOLE))
        assertTrue(RouteExtras.SPEED_BAND_OPACITY >= 0.9f)
    }

    /** The straight line to the destination is still drawn while driving: thin, dashed and faint, never gone. */
    @Test
    fun theStraightLineIsQuietButVisible() {
        assertTrue(RouteExtras.CROW_FLY_OPACITY in 0.3f..0.7f)
        assertTrue(RouteExtras.CROW_FLY_WIDTH >= 1f)
        assertEquals(2, RouteExtras.CROW_FLY_DASH.size)
    }

    /** The trip bar's progress line (ui/DriveTripBar) is drawn in the same route colours. */
    @Test
    fun theTripBarsProgressLineMatchesTheRoute() {
        assertEquals(col(RouteInk.DAY), org.orbitmaps.app.ui.TripProgressInk.DAY)
        assertEquals(col(RouteInk.NIGHT), org.orbitmaps.app.ui.TripProgressInk.NIGHT)
    }

    @Test
    fun noRoadOfAnyStyleLooksLikeTheRoute() {
        val bad = ArrayList<String>()
        for ((look, theme) in drawn) {
            val fill = RouteInk.fill(look, theme)
            for ((what, road) in RouteInk.roadColours(look, theme)) {
                for ((map, c) in listOf("browse" to road, "driving" to DrivingMap.quiet(road))) {
                    if (RouteInk.looksLike(fill, c)) bad += "${look.id}/${theme.id}: $map $what %06x like the route %06x".format(c, fill)
                }
            }
        }
        assertTrue(bad.joinToString("\n"), bad.isEmpty())
    }

    /** The worlds with their own route colour need it: the plain indigo would look like one of their roads. */
    @Test
    fun aStyleGetsItsOwnColourOnlyWhereTheIndigoWouldClash() {
        val clash = RouteInk.roadColours(MapLooks.BLUEPRINT, MapTheme.NIGHT).values.any { RouteInk.looksLike(RouteInk.NIGHT, it) }
        assertTrue("Blueprint's pale blue roads are like the light indigo", clash)
        assertEquals(setOf("blueprint", "neon-night", "neon-grid"), RouteInk.OWN.keys)
        for (id in RouteInk.OWN.keys) assertTrue(id, MapLooks.ALL.any { it.id == id })
    }

    @Test
    fun theRouteIsNoneOfThePreviewsSpeedColours() {
        val speed = listOf(SpeedRun.FAST, SpeedRun.GOOD, SpeedRun.SLOW, SpeedRun.CRAWL).map { (it and 0xFFFFFFL).toInt() }
        for ((look, theme) in drawn) {
            val fill = RouteInk.fill(look, theme)
            for (s in speed) assertTrue("${look.id}: %06x like speed colour %06x".format(fill, s), !RouteInk.looksLike(fill, s))
        }
    }

    /**
     * On the land the colour itself stands out (3:1, WCAG graphics); over residential areas and parks
     * the colour or its rim does. (A route crosses water only on a bridge, whose deck is drawn under it.)
     */
    @Test
    fun theRouteStandsOutOnTheGround() {
        for ((look, theme) in drawn) {
            val p = RouteInk.palette(look, theme)
            val ink = RouteInk.driving(look, theme, motorised = true)
            val fill = col(ink.fill!!)
            val land = Contrast.ratio(fill, col(p.land))
            assertTrue("${look.id}/${theme.id}: route on the land %.2f".format(land), land >= Contrast.GRAPHIC)
            for ((what, ground) in listOf("residential" to p.landuse, "park" to p.park)) {
                val r = maxOf(Contrast.ratio(fill, col(ground)), Contrast.ratio(col(ink.casing), col(ground)))
                assertTrue("${look.id}/${theme.id}: route on $what %.2f".format(r), r >= Contrast.GRAPHIC)
            }
        }
    }

    @Test
    fun alikeMeansCloseOrTheSameHueAndLightness() {
        assertTrue(RouteInk.looksLike(0x4A3AFF, 0x4A3AFF))
        assertTrue(RouteInk.looksLike(0x4A3AFF, 0x5040F0)) // nearly the same
        assertTrue(!RouteInk.looksLike(0x4A3AFF, 0xFFD484)) // the day map's motorway yellow
        assertTrue(!RouteInk.looksLike(0x8F86FF, 0x28303F)) // a dark grey street at night
        // Same hue and lightness, far apart in colourfulness: still alike.
        assertTrue(RouteInk.looksLike(0x8F86FF, 0x8F9AC0))
    }
}
