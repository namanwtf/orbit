package org.orbitmaps.app.e2e

import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SmallTest
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.orbitmaps.app.map.MapController

/**
 * The browse dots as the phone draws them (map/MapController.puckDot and puckDotStale, on an
 * Android canvas at this screen's density), on the day and the night map's ground colour, read
 * back by the same pixel check the stale position scenario uses on the screen ([StaleDotCheck]):
 * the old-position dot reads grey with no blue on both, the live dot blue on both.
 */
@RunWith(AndroidJUnit4::class)
@SmallTest
class StaleDotPixelTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    private fun on(ground: Int, dot: Bitmap): StaleDotCheck.Result {
        val pic = Bitmap.createBitmap(dot.width * 3, dot.height * 3, Bitmap.Config.ARGB_8888)
        Canvas(pic).apply {
            drawColor(ground)
            drawBitmap(dot, dot.width.toFloat(), dot.height.toFloat(), null)
        }
        return StaleDotCheck.measure(pic, pic.width / 2f, pic.height / 2f, StaleDotCheck.coreRadiusPx())
    }

    @Test
    fun theOldDotReadsGreyAndTheLiveDotBlueByDayAndByNight() {
        for (ground in listOf(DAY_GROUND, NIGHT_GROUND)) {
            val stale = on(ground, MapController.puckDotStale(context))
            assertTrue(stale.describe(), stale.stale)
            assertFalse(stale.describe(), stale.live)
            val live = on(ground, MapController.puckDot(context))
            assertTrue(live.describe(), live.live)
            assertFalse(live.describe(), live.stale)
        }
    }

    @Test
    fun theGroundItselfIsNeitherDot() {
        assertEquals(StaleDotCheck.Kind.OTHER, StaleDotCheck.classify(DAY_GROUND))
        assertEquals(StaleDotCheck.Kind.OTHER, StaleDotCheck.classify(NIGHT_GROUND))
        assertEquals(StaleDotCheck.Kind.OTHER, StaleDotCheck.classify(0xFFFFFFFF.toInt()))
        assertEquals(StaleDotCheck.Kind.GREY, StaleDotCheck.classify(MapController.STALE_CORE))
        assertEquals(StaleDotCheck.Kind.BLUE, StaleDotCheck.classify(0xFF3B82F6.toInt()))
    }

    private companion object {
        /** The day and night styles' background colours (assets/styles/orbit-day.json, orbit-night.json). */
        const val DAY_GROUND = 0xFFF4F2EC.toInt()
        const val NIGHT_GROUND = 0xFF121826.toInt()
    }
}
