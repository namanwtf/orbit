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
