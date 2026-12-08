package org.orbitmaps.app.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * How an estimated lane strip ([org.orbitmaps.app.nav.HudState.lanesEstimated]) differs
 * from the router's lanes, in the same frosted design: as the estimated speed sign has a
 * thinner dashed ring, each lane cell gets a dashed outline, the lane to take a softer
 * chip, and a small "≈" mark ends the strip. TalkBack says "Estimated lanes"
 * ([LaneStripText.description]).
 */
object LaneEstimateStyle {
    /** Width the "≈" mark takes at the end of the strip (the junction card's lane cells leave room for it). */
    const val MARK_DP = 12

    /** How much of the chip's fill an estimated lane to take keeps. */
    const val CHIP_ALPHA = 0.6f

    /** The mark itself. */
    const val MARK = "≈"
}

/** A dashed outline inside the cell's rounded corners ([corner]), as the estimated speed sign's dashed ring. */
fun Modifier.estimateOutline(color: Color, width: Dp, corner: Dp): Modifier = drawBehind {
    val w = width.toPx()
    drawRoundRect(
        color,
        topLeft = Offset(w / 2, w / 2),
        size = Size(size.width - w, size.height - w),
        cornerRadius = CornerRadius((corner.toPx() - w / 2).coerceAtLeast(0f)),
        style = Stroke(w, pathEffect = PathEffect.dashPathEffect(floatArrayOf(w * 3f, w * 2.2f))),
    )
}

/** The small "≈" that ends an estimated strip. Decorative: the strip's description says "Estimated lanes". */
@Composable
fun LaneEstimateMark(color: Color, height: Dp) {
    Box(
        Modifier.width(LaneEstimateStyle.MARK_DP.dp).height(height).clearAndSetSemantics {},
        contentAlignment = Alignment.Center,
    ) {
        Text(LaneEstimateStyle.MARK, color = color, fontSize = cappedSp(15f, FontScaleCap.SIGNS), fontWeight = FontWeight.Bold, maxLines = 1)
    }
}
