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

    @Test
    fun luminanceRunsFromBlackToWhite() {
        assertTrue(lum(0x000000) == 0.0)
        assertTrue(lum(0xFFFFFF) > 0.999)
    }
}
