package org.orbitmaps.app.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector2D
import androidx.compose.animation.core.VectorConverter
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.offset
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.unit.IntOffset
import kotlinx.coroutines.launch
import org.orbitmaps.app.ui.theme.OrbitMotion
import kotlin.math.roundToInt

/** How long the speed pill (and its notes) take to slide to a new place when the panels above them change. */
const val SPEED_SLIDE_MS = 240

/**
 * The speed pill sits top-left under the turn card and the panels below it
 * (HudLayout, SpeedCorner), so it moves when they grow or shrink: a lane row
 * or a junction picture appears, the satellite panel opens. This slides it
 * there in one short eased move ([SPEED_SLIDE_MS]) instead of a jump, and
 * snaps when [still] (reduced motion or battery saver). The first placement
 * does not slide. Nothing runs between
 * moves: one tween per layout change, then idle (docs/battery.md).
 */
fun Modifier.slideToPlace(still: Boolean): Modifier = composed {
    val scope = rememberCoroutineScope()
    val snap by rememberUpdatedState(still)
    var target by remember { mutableStateOf<Offset?>(null) }
    val anim = remember { arrayOfNulls<Animatable<Offset, AnimationVector2D>>(1) }
    this
        .onPlaced { target = it.positionInParent() }
        .offset {
            val t = target ?: return@offset IntOffset.Zero
            val a = anim[0] ?: Animatable(t, Offset.VectorConverter).also { anim[0] = it }
            if (a.targetValue != t) {
                scope.launch {
                    if (snap) a.snapTo(t) else a.animateTo(t, tween(SPEED_SLIDE_MS, easing = OrbitMotion.Easing))
                }
            }
            val d = a.value - t
            IntOffset(d.x.roundToInt(), d.y.roundToInt())
        }
}
