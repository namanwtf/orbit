package org.orbitmaps.app.e2e

import android.graphics.Bitmap
import android.graphics.Rect
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SmallTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.orbitmaps.app.map.LookPalette
import org.orbitmaps.app.map.MapLooks
import org.orbitmaps.app.map.MapWorlds

/** The colour figures and the look rules of the styles scenario, on small maps painted from the looks' palettes. */
@RunWith(AndroidJUnit4::class)
@SmallTest
class ScreenColoursTest {
    /** 100 × 100 px: 80 rows of land, 10 of landuse, 5 of minor streets, 3 of primary roads, 2 of motorway. */
    private fun paint(p: LookPalette): Bitmap {
        val b = Bitmap.createBitmap(100, 100, Bitmap.Config.ARGB_8888)
        val rows = listOf(80 to p.land, 10 to p.landuse, 5 to p.minor, 3 to p.primary, 2 to p.motorway)
        var y = 0
        for ((n, rgb) in rows) {
            repeat(n) {
                for (x in 0 until 100) b.setPixel(x, y, 0xFF000000.toInt() or rgb)
                y++
            }
        }
        return b
    }

    private fun figures(p: LookPalette): Patch = paint(p).let { b -> ScreenColours.measure(b, Rect(0, 0, 100, 100), step = 1).also { b.recycle() } }

    private fun passes(lookId: String, p: LookPalette): Boolean = figures(p).let { LookOnScreen.WANT.getValue(lookId).ok(it, it) }

    @Test
    fun figuresOfPlainColours() {
        val b = Bitmap.createBitmap(10, 10, Bitmap.Config.ARGB_8888)
        b.eraseColor(0xFFFFFFFF.toInt())
        val white = ScreenColours.measure(b, Rect(0, 0, 10, 10), step = 1)
        assertEquals(1.0, white.luminance, 1e-6)
        assertEquals(0.0, white.cast, 1e-6)
        assertEquals(0.0, white.yellow, 1e-6)
        assertEquals(100, white.pixels)
        b.eraseColor(0xFF0000FF.toInt())
        val blue = ScreenColours.measure(b, Rect(0, 0, 10, 10), step = 1)
        assertEquals(0.0722, blue.luminance, 1e-6)
        assertEquals(1.0, blue.cast, 1e-6)
        // An area partly off the bitmap is clipped to it.
        assertEquals(25, ScreenColours.measure(b, Rect(5, 5, 20, 20), step = 1).pixels)
        b.recycle()
    }

    @Test
    fun yellowIsTheHighContrastRoadsOnly() {
        fun yellow(rgb: Int) = ScreenColours.isYellow(((rgb shr 16) and 0xFF) / 255.0, ((rgb shr 8) and 0xFF) / 255.0, (rgb and 0xFF) / 255.0)
        val hc = MapLooks.HIGH_CONTRAST.palette
        assertTrue(yellow(hc.motorway))
        assertTrue(yellow(hc.primary))
        assertTrue(yellow(hc.secondary))
        for (rgb in listOf(0xFFFFFF, 0x000000, 0x8F8F8F, hc.water, hc.park, MapLooks.NIGHT_PALETTE.motorway, MapLooks.BLUEPRINT.palette.primary)) {
            assertFalse("%06x".format(rgb), yellow(rgb))
        }
    }

    @Test
    fun eachLookPassesItsOwnRule() {
        for (id in LookOnScreen.WANT.keys) {
            assertTrue(id, passes(id, MapLooks.byId(id).palette))
        }
    }

    /** 100 × 100 px of a world's map: land, land use, road edges and fills (edges show beside each fill). */
    private fun paintWorld(p: LookPalette): Bitmap {
        val b = Bitmap.createBitmap(100, 100, Bitmap.Config.ARGB_8888)
        val rows = listOf(70 to p.land, 10 to p.landuse, 6 to p.casing, 5 to p.minor, 3 to p.casingMajor, 3 to p.primary, 1 to p.casingHighway, 2 to p.motorway)
        var y = 0
        for ((n, rgb) in rows) {
            repeat(n) {
                for (x in 0 until 100) b.setPixel(x, y, 0xFF000000.toInt() or rgb)
                y++
            }
        }
        return b
    }

    private fun worldPasses(worldId: String, p: LookPalette): Boolean {
        val b = paintWorld(p)
        val all = Rect(0, 0, 100, 100)
        val patch = ScreenColours.measure(b, all, step = 1)
        val shares = Shares.measure(b, all, MapWorlds.PIXEL_COLOURS, step = 1)
        b.recycle()
        return WorldOnScreen.WANT.getValue(worldId).ok(patch, patch, shares)
    }

    @Test
    fun eachWorldPassesItsOwnRuleAndThePlainMapsDoNot() {
        assertEquals(MapLooks.WORLDS.map { it.id }, WorldOnScreen.WANT.keys.toList())
        for (look in MapLooks.WORLDS) {
            assertTrue(look.id, worldPasses(look.id, look.palette))
            // What a world that did not apply would leave on screen.
            assertFalse("${look.id} on the day map", worldPasses(look.id, MapLooks.DAY_PALETTE))
            assertFalse("${look.id} on the night map", worldPasses(look.id, MapLooks.NIGHT_PALETTE))
        }
    }

    @Test
    fun sharesOfPlainColours() {
        val b = Bitmap.createBitmap(10, 10, Bitmap.Config.ARGB_8888)
        b.eraseColor(0xFFFF2BD6.toInt())
        val magenta = Shares.measure(b, Rect(0, 0, 10, 10), MapWorlds.PIXEL_COLOURS, step = 1)
        assertEquals(1.0, magenta.neon, 1e-9)
        assertEquals(0.0, magenta.palette, 1e-9)
        b.eraseColor(0xFF4FA34A.toInt())
        val green = Shares.measure(b, Rect(0, 0, 10, 10), MapWorlds.PIXEL_COLOURS, step = 1)
        assertEquals(1.0, green.palette, 1e-9)
        assertEquals(1.0, green.green, 1e-9)
        b.eraseColor(0xFF3B82F6.toInt())
        // The route's blue is not neon.
        assertEquals(0.0, Shares.measure(b, Rect(0, 0, 10, 10), MapWorlds.PIXEL_COLOURS, step = 1).neon, 1e-9)
        b.recycle()
    }

    @Test
    fun labelInkIsTheDayMapsNamesOnly() {
        fun ink(rgb: Int) = LabelInk.isInk(((rgb shr 16) and 0xFF) / 255.0, ((rgb shr 8) and 0xFF) / 255.0, (rgb and 0xFF) / 255.0)
        val day = MapLooks.DAY_PALETTE
        assertTrue(ink(day.label))
        assertTrue(ink(day.labelStrong))
        assertTrue(ink(day.poi))
        // The bridge shadow shares the labels' grey but is drawn at 30 % opacity: as shown it is light.
        val names = setOf(day.label, day.labelStrong, day.poi, day.shadow)
        for (c in day.all - names) assertFalse(String.format("#%06X", c), ink(c))
        assertFalse(ink(0x3B82F6)) // the route's blue
        // A day map without a single label has no ink; a few rows of names do.
        val b = paint(day)
        assertEquals(0.0, LabelInk.share(b, Rect(0, 0, 100, 100), step = 1), 1e-9)
        for (y in 10 until 12) for (x in 0 until 100) b.setPixel(x, y, 0xFF000000.toInt() or day.label)
        assertEquals(0.02, LabelInk.share(b, Rect(0, 0, 100, 100), step = 1), 1e-9)
        b.recycle()
    }

    @Test
    fun thePlainDayAndNightMapsFailTheLookRules() {
        // What a look that did not apply would leave on screen.
        assertFalse(passes("ink", MapLooks.NIGHT_PALETTE))
        assertFalse(passes("paper", MapLooks.DAY_PALETTE))
        assertFalse(passes("blueprint", MapLooks.NIGHT_PALETTE))
        assertFalse(passes("high-contrast", MapLooks.NIGHT_PALETTE))
        // And the looks are told apart from each other.
        assertFalse(passes("ink", MapLooks.PAPER.palette))
        assertFalse(passes("paper", MapLooks.INK.palette))
        assertFalse(passes("high-contrast", MapLooks.INK.palette))
        assertFalse(passes("blueprint", MapLooks.INK.palette))
    }
}
