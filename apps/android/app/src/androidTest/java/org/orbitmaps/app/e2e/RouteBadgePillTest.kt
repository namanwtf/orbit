package org.orbitmaps.app.e2e

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.Typeface
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SmallTest
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.orbitmaps.app.map.BadgePill
import org.orbitmaps.app.map.MapTheme
import org.orbitmaps.app.map.RouteExtras
import kotlin.math.roundToInt

/**
 * The route preview's time badge pill as the phone draws it (RouteExtras.badge, on an Android
 * canvas), stretched round a "+3 min" the way MapLibre does with its stretch zones (the flat
 * middle widened, the ends at their size), read back by the same pixel check the route badge
 * scenario uses on the screen ([PillShape]): it must pass by day and by night, and the fault
 * (the same sprite scaled whole round the text, a squashed oval) must fail it.
 */
@RunWith(AndroidJUnit4::class)
@SmallTest
class RouteBadgePillTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val density = context.resources.displayMetrics.density
    private val g = BadgePill.of(density)

    /** A map-coloured picture with the badge on it; returns it and the badge's centre. */
    private fun picture(night: Boolean, wholeScaled: Boolean): Triple<Bitmap, Float, Float> {
        val sprite = RouteExtras.badge(context, if (night) MapTheme.NIGHT else MapTheme.DAY)
        val src = sprite.bitmap
        val text = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = if (night) 0xFFE5E7EB.toInt() else 0xFF111827.toInt()
            typeface = Typeface.DEFAULT_BOLD
            textSize = BadgePill.TEXT_SIZE * density
        }
        val label = "+3 min"
        val flat = text.measureText(label) + (BadgePill.TEXT_PADDING_DP[1] + BadgePill.TEXT_PADDING_DP[3]) * density
        val (a, b) = g.stretch
        val width = (a + flat + (g.size - b)).roundToInt()
        val out = Bitmap.createBitmap(width + 200, g.size * 3 + 100, Bitmap.Config.ARGB_8888)
        val c = Canvas(out)
        c.drawColor(if (night) 0xFF121826.toInt() else 0xFFF4F2EC.toInt())
        val x0 = 100
        val y0 = 50 + g.size
        val paint = Paint(Paint.FILTER_BITMAP_FLAG)
        val cy: Float
        if (wholeScaled) {
            // The fault: the 24 dp square scaled whole to the text box plus the old padding and content inset.
            val h = ((BadgePill.LINE_BOX_DP + 6 + 10) * density).roundToInt()
            val top = y0 + g.size / 2 - h / 2
            c.drawBitmap(src, null, Rect(x0, top, x0 + width, top + h), paint)
            cy = top + h / 2f
        } else {
            val sa = a.roundToInt()
            val sb = b.roundToInt()
            val mid = (flat).roundToInt()
            c.drawBitmap(src, Rect(0, 0, sa, g.size), Rect(x0, y0, x0 + sa, y0 + g.size), paint)
            c.drawBitmap(src, Rect(sa, 0, sb, g.size), Rect(x0 + sa, y0, x0 + sa + mid, y0 + g.size), paint)
            c.drawBitmap(src, Rect(sb, 0, g.size, g.size), Rect(x0 + sa + mid, y0, x0 + sa + mid + g.size - sb, y0 + g.size), paint)
            cy = y0 + g.size / 2f
        }
        val cx = x0 + width / 2f
        // The text centred on the badge, as MapLibre centres both on the point.
        val bounds = Rect()
        text.getTextBounds(label, 0, label.length, bounds)
        c.drawText(label, cx - text.measureText(label) / 2, cy - bounds.exactCenterY(), text)
        return Triple(out, cx, cy)
    }

    @Test
    fun thePillPassesByDayAndNight() {
        for (night in listOf(false, true)) {
            val (bmp, cx, cy) = picture(night, wholeScaled = false)
            val r = PillShape.measure(bmp, cx, cy, g, night)
            assertTrue("night=$night: ${r.detail}", r.ok)
        }
    }

    @Test
    fun theSpriteScaledWholeFails() {
        for (night in listOf(false, true)) {
            val (bmp, cx, cy) = picture(night, wholeScaled = true)
            val r = PillShape.measure(bmp, cx, cy, g, night)
            assertFalse("night=$night should fail: ${r.detail}", r.ok)
        }
    }

    @Test
    fun fillRimAndMapAreToldApart() {
        for (night in listOf(false, true)) {
            val (fill, rim) = PillShape.colours(night)
            assertTrue(PillShape.classify(fill, fill, rim) == PillShape.Kind.FILL)
            assertTrue(PillShape.classify(rim, fill, rim) == PillShape.Kind.RIM)
            val bg = if (night) 0xFF121826.toInt() else 0xFFF4F2EC.toInt()
            // The map's own background is neither: the corners outside the arcs read as the map.
            assertTrue("night=$night background", PillShape.classify(bg, fill, rim) == PillShape.Kind.OTHER)
        }
    }
}
