package org.orbitmaps.app.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.ui.window.PopupProperties
import org.orbitmaps.app.ui.theme.LocalOrbitColors
import org.orbitmaps.app.ui.theme.LocalReduceMotion
import org.orbitmaps.app.ui.theme.OrbitSprings

/** One entry of the map's More menu. */
class MoreItem(val label: String, val icon: @Composable () -> Unit, val onClick: () -> Unit)

/**
 * Where the More menu opens: beside its button, towards the screen's middle,
 * bottom edges lined up, and kept inside the window. Pure, so it is
 * unit-tested (MoreMenuTest).
 */
object MoreMenuPlacement {
    fun position(anchor: IntRect, window: IntSize, popup: IntSize, gap: Int, rtl: Boolean): IntOffset {
        val x = if (rtl) anchor.right + gap else anchor.left - gap - popup.width
        val y = anchor.bottom - popup.height
        return IntOffset(
            x.coerceIn(0, (window.width - popup.width).coerceAtLeast(0)),
            y.coerceIn(0, (window.height - popup.height).coerceAtLeast(0)),
        )
    }
}

/**
 * The map's More button and the small frosted menu it opens (the less used
 * pages: Tracks, public transport, Emergency, Settings), so the map keeps a
 * few clear buttons. The menu grows out of the button with the theme's
 * spring and closes on a choice, a tap outside or Back.
 */
@Composable
fun MoreMapButton(items: List<MoreItem>, modifier: Modifier = Modifier, button: @Composable (onClick: () -> Unit) -> Unit) {
    val shown = remember { MutableTransitionState(false) }
    val still = LocalReduceMotion.current
    Box(modifier) {
        button { shown.targetState = !shown.targetState }
        if (shown.currentState || shown.targetState) {
            val gap = with(LocalDensity.current) { 10.dp.roundToPx() }
            val placement = remember(gap) {
                object : PopupPositionProvider {
                    override fun calculatePosition(anchorBounds: IntRect, windowSize: IntSize, layoutDirection: LayoutDirection, popupContentSize: IntSize): IntOffset =
                        MoreMenuPlacement.position(anchorBounds, windowSize, popupContentSize, gap, layoutDirection == LayoutDirection.Rtl)
                }
            }
            Popup(popupPositionProvider = placement, onDismissRequest = { shown.targetState = false }, properties = PopupProperties(focusable = true)) {
                // No transition to wait for while the system removes animations (ui/StillMotion).
                if (still) {
                    if (shown.targetState) MoreMenuPanel(items) { shown.targetState = false }
                } else AnimatedVisibility(
                    visibleState = shown,
                    enter = scaleIn(OrbitSprings.fastSpatial(), initialScale = 0.85f, transformOrigin = TransformOrigin(1f, 1f)) + fadeIn(OrbitSprings.fastEffects()),
                    exit = scaleOut(OrbitSprings.fastSpatial(), targetScale = 0.9f, transformOrigin = TransformOrigin(1f, 1f)) + fadeOut(OrbitSprings.fastEffects()),
                ) {
                    MoreMenuPanel(items) { shown.targetState = false }
                }
            }
        }
    }
}

@Composable
private fun MoreMenuPanel(items: List<MoreItem>, close: () -> Unit) {
    val colors = LocalOrbitColors.current
    Frosted(Modifier.width(androidx.compose.foundation.layout.IntrinsicSize.Max).widthIn(min = 200.dp, max = 280.dp).semantics { paneTitle = "More" }, RoundedCornerShape(OrbitRadii.panel)) {
        Column(Modifier.padding(vertical = 6.dp)) {
            for (item in items) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clickable(role = Role.Button) {
                            close()
                            item.onClick()
                        }
                        .minTouchHeight()
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    item.icon()
                    Spacer(Modifier.width(14.dp))
                    Text(item.label, color = colors.text, fontSize = 16.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}
