package org.orbitmaps.app.ui

import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.asComposePath
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import org.orbitmaps.app.ui.theme.LocalOrbitColors

/**
 * Where the text of a small sign goes, as plain numbers. The text is drawn as its outline, placed
 * by the outline's own bounds (its ink), never by the font's line box: a [androidx.compose.material3.Text]
 * in a 16 dp box takes the theme's 24 sp line height and sits low, clipped at the bottom.
 */
object SignLetter {
    /** The parking sign's "P": the font size as a share of the sign's height (cap height about 46 %). */
    const val PARKING_LETTER = 0.65f

    /** A stop's number: the font size as a share of the disc (14 at 28 dp, as before). */
    const val NUMBER_LETTER = 0.5f

    /** The ink is never wider than this share of the sign (a long number is drawn smaller). */
    const val MAX_INK_WIDTH = 0.72f

    /** The parking sign's corners: a quarter of its side (4 dp at 16 dp, 5 dp at 20 dp). */
    const val PARKING_CORNER_PERCENT = 25

    /** The stop number's disc at font scale 1. */
    const val STOP_NUMBER_DP = 28f

    /** The offset that puts ink spanning [inkStart]..[inkEnd] in the middle of [box] (one axis, px). */
    fun centre(box: Float, inkStart: Float, inkEnd: Float): Float = box / 2f - (inkStart + inkEnd) / 2f

    /** [textSize] made smaller so ink [inkWidth] wide at that size fits in [maxWidth]; unchanged when it fits. */
    fun fit(textSize: Float, inkWidth: Float, maxWidth: Float): Float =
        if (inkWidth <= maxWidth || inkWidth <= 0f) textSize else textSize * maxWidth / inkWidth
}

/**
 * Short white text (a letter or a number) on a small filled sign, [size] across. Drawn from the
 * text's outline and centred on its ink, so it is the same at every font size setting and every
 * theme text style: it never moves down or out of the sign. Decorative: no TalkBack words.
 */
@Composable
fun SignBadgeText(text: String, fill: Color, shape: Shape, size: Dp, letter: Float, modifier: Modifier = Modifier, ink: Color = Color.White) {
    Spacer(
        modifier
            .size(size)
            .clip(shape)
            .background(fill)
            .clearAndSetSemantics {}
            .drawWithCache {
                val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    typeface = Typeface.DEFAULT_BOLD
                    textSize = this@drawWithCache.size.height * letter
                }
                val outline = android.graphics.Path()
                val bounds = RectF()
                paint.getTextPath(text, 0, text.length, 0f, 0f, outline)
                outline.computeBounds(bounds, true)
                val fitted = SignLetter.fit(paint.textSize, bounds.width(), this.size.width * SignLetter.MAX_INK_WIDTH)
                if (fitted != paint.textSize) {
                    paint.textSize = fitted
                    outline.reset()
                    paint.getTextPath(text, 0, text.length, 0f, 0f, outline)
                    outline.computeBounds(bounds, true)
                }
                outline.offset(
                    SignLetter.centre(this.size.width, bounds.left, bounds.right),
                    SignLetter.centre(this.size.height, bounds.top, bounds.bottom),
                )
                val path = outline.asComposePath()
                onDrawBehind { drawPath(path, ink) }
            },
    )
}

/**
 * The car park sign: a white "P" on the accent blue, [size] across (a dp size: like the fuel and
 * amenity icons beside it, it does not grow with the font size setting). The one "P" sign for the
 * suggestions on the way, their list and sheet, and the arrival sheet's car parks.
 */
@Composable
fun ParkingSign(size: Dp, modifier: Modifier = Modifier) {
    SignBadgeText("P", LocalOrbitColors.current.accentFill, RoundedCornerShape(percent = SignLetter.PARKING_CORNER_PERCENT), size, SignLetter.PARKING_LETTER, modifier)
}

/**
 * A stop's number on the accent disc. Disc and number grow together with the font size setting,
 * up to [FontScaleCap.SIGNS] like the other signs, so the number always stays inside. TalkBack
 * reads the number with the stop's row.
 */
@Composable
fun StopNumberBadge(number: Int, modifier: Modifier = Modifier) {
    val k = FontScaleCap.signScale(LocalDensity.current.fontScale)
    SignBadgeText("$number", LocalOrbitColors.current.accentFill, CircleShape, SignLetter.STOP_NUMBER_DP.dp * k, SignLetter.NUMBER_LETTER, modifier)
}
