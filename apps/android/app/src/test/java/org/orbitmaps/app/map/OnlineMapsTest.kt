package org.orbitmaps.app.map

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Online glyphs: one flag per map (the phone's and the car screen's), not one the last map to apply a stack overwrites. */
class OnlineMapsTest {
    private val phone = Any()
    private val car = Any()

    @Test
    fun onlineWhileAnyMapHasAnOnlineSource() {
        val maps = OnlineMaps()
        assertFalse(maps.any())
        maps.set(car, true)
        assertTrue(maps.any())
        // The phone's map, inside a downloaded region, does not take the car's online map away.
        maps.set(phone, false)
        assertTrue(maps.any())
        maps.set(phone, true)
        maps.set(car, false)
        assertTrue(maps.any())
        maps.set(phone, false)
        assertFalse(maps.any())
    }

    @Test
    fun settingTheSameFlagTwiceIsHarmless() {
        val maps = OnlineMaps()
        maps.set(phone, true)
        maps.set(phone, true)
        maps.set(phone, false)
        assertFalse(maps.any())
        maps.set(phone, false)
        assertFalse(maps.any())
    }

    @Test
    fun theBundledGlyphRouteFollowsTheFlag() {
        val maps = OnlineMaps()
        val bundled = setOf("Noto Sans Regular/0-255")
        val devanagari = OrbitStyle.OPENFREEMAP_GLYPHS.replace("{fontstack}", "Noto%20Sans%20Regular").replace("{range}", "2304-2559")
        assertTrue(BundledGlyphs.route(devanagari, bundled, maps.any()) == BundledGlyphs.Route.Withheld)
        maps.set(car, true)
        assertTrue(BundledGlyphs.route(devanagari, bundled, maps.any()) == BundledGlyphs.Route.Network)
    }
}
