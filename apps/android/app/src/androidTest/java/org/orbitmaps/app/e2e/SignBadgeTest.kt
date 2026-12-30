package org.orbitmaps.app.e2e

import android.graphics.Bitmap
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SmallTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.orbitmaps.app.map.MapTheme
import org.orbitmaps.app.ui.FontScaleCap
import org.orbitmaps.app.ui.ParkingSign
import org.orbitmaps.app.ui.SignLetter
import org.orbitmaps.app.ui.StopNumberBadge
import org.orbitmaps.app.ui.theme.OrbitTheme
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * The small signs with a letter or a number inside (the car park "P", a stop's number), drawn on
 * the device in the app's theme (whose text style has a 24 sp line height) at every size the app
 * uses and at font scale 1, 1.3 and 2, then read back as pixels: the white ink must lie wholly
 * inside the sign, with room on every side, and be centred within 1 dp. A "P" pushed down and cut
 * off at the bottom (the old Text in a 16 dp box) fails here.
 */
@RunWith(AndroidJUnit4::class)
@SmallTest
class SignBadgeTest {
    @get:Rule
    val compose = createComposeRule()

    private val parkingSizes = listOf(14, 16, 18, 20, 22)
    private val fontScales = listOf(1f, 1.3f, 2f)
    private val stopNumbers = listOf(1, 9, 12, 99)

    /** The ink's bounds in a captured sign, px (inclusive), or null when there is none. */
    private data class Ink(val left: Int, val top: Int, val right: Int, val bottom: Int, val w: Int, val h: Int) {
        val inkW get() = right - left + 1
        val inkH get() = bottom - top + 1
        fun dx() = (left + right + 1) / 2f - w / 2f
        fun dy() = (top + bottom + 1) / 2f - h / 2f
    }

    /** White ink on the blue sign (and black around its corners): every channel at least mid-grey. */
    private fun ink(b: Bitmap): Ink? {
        var l = Int.MAX_VALUE; var t = Int.MAX_VALUE; var r = -1; var bo = -1
        for (y in 0 until b.height) for (x in 0 until b.width) {
            val p = b.getPixel(x, y)
            val min = minOf((p shr 16) and 0xFF, (p shr 8) and 0xFF, p and 0xFF)
            if (min >= 0x92) { l = minOf(l, x); t = minOf(t, y); r = maxOf(r, x); bo = maxOf(bo, y) }
        }
        return if (r < 0) null else Ink(l, t, r, bo, b.width, b.height)
    }

    @Composable
    private fun AtFontScale(scale: Float, content: @Composable () -> Unit) {
        val d = LocalDensity.current
        CompositionLocalProvider(LocalDensity provides Density(d.density, scale)) { content() }
    }

    @Composable
    private fun OnBlack(tag: String, content: @Composable () -> Unit) {
        Box(Modifier.background(Color.Black).padding(4.dp)) {
            Box(Modifier.testTag(tag)) { content() }
        }
    }

    private fun capture(tag: String): Bitmap = compose.onNodeWithTag(tag, useUnmergedTree = true).captureToImage().asAndroidBitmap()

    private fun checkInside(what: String, ink: Ink?, px: Float) {
        assertTrue("$what: no white ink drawn", ink != null)
        ink!!
        // Room on every side: nothing touches or crosses the sign's edge.
        assertTrue("$what: ink touches the top ($ink)", ink.top >= px)
        assertTrue("$what: ink touches the bottom ($ink)", ink.h - 1 - ink.bottom >= px)
        assertTrue("$what: ink touches the left ($ink)", ink.left >= px)
        assertTrue("$what: ink touches the right ($ink)", ink.w - 1 - ink.right >= px)
        // Centred within 1 dp both ways.
        assertTrue("$what: ink ${ink.dy()} px off centre vertically ($ink)", abs(ink.dy()) <= px)
        assertTrue("$what: ink ${ink.dx()} px off centre horizontally ($ink)", abs(ink.dx()) <= px)
    }

    @Test
    fun parkingSignIsCentredAndWhollyInside() {
        val density = compose.density.density
        compose.setContent {
            OrbitTheme(MapTheme.DAY) {
                Column {
                    // The app's own text style here, as on screen: a Text next to the signs takes it.
                    Text("Car park", fontSize = 14.sp)
                    // One row per font scale, so every sign is on screen to be captured.
                    for (scale in fontScales) Row {
                        for (size in parkingSizes) AtFontScale(scale) { OnBlack("p-$size-$scale") { ParkingSign(size.dp) } }
                    }
                }
            }
        }
        compose.waitForIdle()
        for (size in parkingSizes) {
            val atOne = ink(capture("p-$size-1.0"))
            for (scale in fontScales) {
                val tag = "p-$size-$scale"
                val b = capture(tag)
                assertEquals("$tag: sign width", (size * density).roundToInt().toFloat(), b.width.toFloat(), 1f)
                assertEquals("$tag: sign height", (size * density).roundToInt().toFloat(), b.height.toFloat(), 1f)
                val ink = ink(b)
                checkInside(tag, ink, density)
                ink!!
                // A whole "P", not a sliver left by a clip: cap height near the designed share of the sign.
                val want = SignLetter.PARKING_LETTER * 0.71f * b.height
                assertTrue("$tag: letter ${ink.inkH} px high, want about $want", ink.inkH >= want * 0.8f && ink.inkH <= want * 1.25f)
                // A dp-sized sign: the letter does not grow with the font scale.
                assertEquals("$tag: letter height against font scale 1", atOne!!.inkH.toFloat(), ink.inkH.toFloat(), 1f)
            }
        }
    }

    /**
     * The check itself sees the old fault: the sign as it was (a Text "P" of 9.8 sp in a 16 dp box,
     * taking the theme's 24 sp line height) is drawn low, so this pixel check would have failed it.
     */
    @Test
    fun checkSeesTheOldLowLetter() {
        val density = compose.density.density
        compose.setContent {
            OrbitTheme(MapTheme.DAY) {
                OnBlack("old") {
                    Box(Modifier.size(16.dp).clip(RoundedCornerShape(4.dp)).background(Color(0xFF2563EB)), contentAlignment = Alignment.Center) {
                        Text("P", color = Color.White, fontSize = 9.8.sp, fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
        compose.waitForIdle()
        val ink = ink(capture("old"))!!
        assertTrue("the old sign's letter should sit low: ${ink.dy()} px ($ink)", ink.dy() > density || ink.h - 1 - ink.bottom < density)
    }

    @Test
    fun stopNumberIsCentredAndWhollyInside() {
        val density = compose.density.density
        compose.setContent {
            OrbitTheme(MapTheme.NIGHT) {
                Column {
                    Text("Stops", fontSize = 16.sp)
                    for (scale in fontScales) Row {
                        for (n in stopNumbers) AtFontScale(scale) { OnBlack("s-$n-$scale") { StopNumberBadge(n) } }
                    }
                }
            }
        }
        compose.waitForIdle()
        for (scale in fontScales) for (n in stopNumbers) {
            val tag = "s-$n-$scale"
            val b = capture(tag)
            // The disc grows with the font scale, capped like the other signs.
            val side = SignLetter.STOP_NUMBER_DP * FontScaleCap.signScale(scale) * density
            assertEquals("$tag: disc size", side.roundToInt().toFloat(), b.width.toFloat(), 1f)
            // A round sign: keep the digits within its inner square (corners are black).
            checkInside(tag, ink(b), density)
            val ink = ink(b)!!
            assertTrue("$tag: digits ${ink.inkW} px wide in a $side px disc", ink.inkW <= side * SignLetter.MAX_INK_WIDTH + 1)
        }
    }
}
