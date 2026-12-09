package org.orbitmaps.app.ui

import org.junit.Assert.assertTrue
import org.junit.Test

/** The night check on the map copy behind frosted panels (Frost.kt, MapBackdrop.fits). */
class MapBackdropFitTest {
    private fun lum(rgb: Int) = MapBackdrop.luminance(0xFF000000.toInt() or rgb)

    @Test
    fun theNightMapIsUnderTheLimitAndTheDayMapIsFarAbove() {
        // Night land and water colours of the Orbit night style.
        assertTrue(lum(0x101624) < MapBackdrop.NIGHT_MAX_LUMINANCE)
        assertTrue(lum(0x0C2136) < MapBackdrop.NIGHT_MAX_LUMINANCE)
        // Day land and water: a day copy is never used at night.
        assertTrue(lum(0xF2EFE9) > MapBackdrop.NIGHT_MAX_LUMINANCE)
        assertTrue(lum(0xAAD0EC) > MapBackdrop.NIGHT_MAX_LUMINANCE)
    }

    /**
     * By day a dark copy is refused too: a night map still on screen, or a map
     * not drawn yet, behind the white day glass would turn the panels grey.
     * Every look's land is on its theme's side of the limits.
     */
    @Test
    fun aDarkCopyIsRefusedByDayAndEveryLooksLandFits() {
        assertTrue(!MapBackdrop.fits(0.0, night = false))
        assertTrue(!MapBackdrop.fits(lum(0x07060D), night = false))
        assertTrue(MapBackdrop.fits(lum(0xF4F2EC), night = false))
        assertTrue(MapBackdrop.NIGHT_MAX_LUMINANCE < MapBackdrop.DAY_MIN_LUMINANCE)
        for (look in org.orbitmaps.app.map.MapLooks.ALL) {
            val night = look.base == org.orbitmaps.app.map.MapTheme.NIGHT
            val land = lum(look.palette.land)
            assertTrue("${look.id}: land %.2f".format(land), MapBackdrop.fits(land, night))
            if (night) assertTrue("${look.id}: water", MapBackdrop.fits(lum(look.palette.water), night = true))
            // Never taken for the other theme's map.
            assertTrue("${look.id}: not the other theme's", !MapBackdrop.fits(land, !night))
        }
    }

    @Test
    fun luminanceRunsFromBlackToWhite() {
        assertTrue(lum(0x000000) == 0.0)
        assertTrue(lum(0xFFFFFF) > 0.999)
    }
}
