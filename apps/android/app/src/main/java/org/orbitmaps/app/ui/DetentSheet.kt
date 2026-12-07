package org.orbitmaps.app.ui

import android.os.Build
import android.view.HapticFeedbackConstants
import android.view.View
import androidx.activity.compose.PredictiveBackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationSpec
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import org.orbitmaps.app.ui.theme.LocalOrbitColors
import org.orbitmaps.app.ui.theme.LocalReduceMotion
import org.orbitmaps.app.ui.theme.OrbitSprings
import kotlin.math.abs
import kotlin.math.roundToInt

/** The resting heights of the bottom sheet, lowest first. */
enum class Detent { PEEK, HALF, FULL }

/** The body height (px) of each [Detent]; never decreasing from [peek] to [full]. */
data class DetentHeights(val peek: Float, val half: Float, val full: Float) {
    fun of(d: Detent): Float = when (d) {
        Detent.PEEK -> peek
        Detent.HALF -> half
        Detent.FULL -> full
    }

    /**
     * The distinct resting heights, lowest first. Two detents of the same
     * height are one stop, named by the higher detent, so a short sheet that
     * is dragged up "opens" (and follows its content if it grows).
     */
    fun stops(): List<Pair<Detent, Float>> {
        val out = ArrayList<Pair<Detent, Float>>(3)
        for (d in Detent.entries) {
            val h = of(d)
            if (out.isNotEmpty() && abs(out.last().second - h) < SAME_PX) out[out.lastIndex] = d to h else out += d to h
        }
        return out
    }

    private companion object {
        /** Heights closer than this are the same stop. */
        const val SAME_PX = 1f
    }
}

/**
 * The pure rules of the draggable bottom sheet: where its detents are, which
 * one a released drag settles on, and how a drag past either end resists.
 * No Compose, so it is unit-tested (DetentSheetTest).
 */
object SheetDetents {
    /** Past either end a drag moves the sheet only this fraction of the finger's travel. */
    const val RESISTANCE = 0.35f

    /**
     * Heights from where the content marks its peek and half ends ([peekMark],
     * [halfMark], px from the body top), the content's full height, and the
     * room the screen leaves ([max]). Each is capped by the next, so a short
     * card has fewer distinct stops and a tall one never leaves the screen.
     */
    fun heights(peekMark: Float, halfMark: Float, content: Float, max: Float): DetentHeights {
        val full = minOf(content, max).coerceAtLeast(0f)
        val half = minOf(halfMark, full).coerceAtLeast(0f)
        val peek = minOf(peekMark, half).coerceAtLeast(0f)
        return DetentHeights(peek, half, full)
    }

    /**
     * The detent a drag released at [position] (body px) with [velocity]
     * (px/s, positive while the sheet grows) settles on. A fling at least
     * [flingVelocity] fast goes to the next stop in its direction (or stays
     * at the last one); a slow release goes to the nearest stop.
     */
    fun settle(h: DetentHeights, position: Float, velocity: Float, flingVelocity: Float): Detent {
        val stops = h.stops()
        if (abs(velocity) >= flingVelocity) {
            return if (velocity > 0) {
                (stops.firstOrNull { it.second > position + EPS_PX } ?: stops.last()).first
            } else {
                (stops.lastOrNull { it.second < position - EPS_PX } ?: stops.first()).first
            }
        }
        return stops.minBy { abs(it.second - position) }.first
    }

    /**
     * The sheet's body height after a drag of [delta] px (positive grows) from
     * [position]: the finger's full travel between [min] and [max], and only
     * [RESISTANCE] of it beyond them (the rubber band). Never below zero.
     */
    fun drag(position: Float, delta: Float, min: Float, max: Float): Float {
        val outside = (delta > 0 && position >= max) || (delta < 0 && position <= min)
        if (outside) return (position + delta * RESISTANCE).coerceAtLeast(0f)
        val next = position + delta
        // Crossing an end in this step: the part beyond it resists.
        return when {
            delta > 0 && next > max -> max + (next - max) * RESISTANCE
            delta < 0 && next < min -> (min - (min - next) * RESISTANCE).coerceAtLeast(0f)
            else -> next
        }
    }

    /** The next stop up from [current] for a tap on the handle; from the top it goes back to the lowest. */
    fun next(h: DetentHeights, current: Detent): Detent {
        val stops = h.stops()
        val at = h.of(current)
        return (stops.firstOrNull { it.second > at + EPS_PX } ?: stops.first()).first
    }

    private const val EPS_PX = 1f
}

/**
 * The state of the bottom sheet: its [detent], the marks its content sets for
 * the peek and half ends, and the animated body height. Hoisted so the screen
 * can wait for it to settle before fitting the route above it.
 */
@Stable
class SheetState(initial: Detent = Detent.HALF) {
    var detent by mutableStateOf(initial)

    internal var peekMark by mutableFloatStateOf(Float.POSITIVE_INFINITY)
    internal var halfMark by mutableFloatStateOf(Float.POSITIVE_INFINITY)
    internal var content by mutableFloatStateOf(0f)

    /** The body room the screen leaves, from the last measure. */
    internal var maxBody by mutableFloatStateOf(Float.POSITIVE_INFINITY)

    internal val height = Animatable(Float.NaN)
    internal var dragging by mutableStateOf(false)
    internal var dragPos by mutableFloatStateOf(0f)

    val heights: DetentHeights get() = SheetDetents.heights(peekMark, halfMark, content, maxBody)

    /** Not dragged and not moving: its height on screen is final. */
    val settled: Boolean get() = !dragging && !height.isRunning

    /** The body height drawn now. */
    internal fun visible(): Float = when {
        dragging -> dragPos
        height.value.isNaN() -> heights.of(detent)
        else -> height.value
    }

    /** Ask for a detent (the content opened something below the fold). */
    fun show(d: Detent) {
        detent = d
    }

    /** Marks the end of the [d] part of the content; set by [Modifier.detentEnd]. */
    internal fun mark(d: Detent, px: Float) {
        when (d) {
            Detent.PEEK -> peekMark = px
            Detent.HALF -> halfMark = px
            Detent.FULL -> Unit
        }
    }

    /** Moves the sheet by [delta] px (positive grows); returns how much of it the sheet took. */
    internal fun dragBy(delta: Float): Float {
        val h = heights
        if (!dragging) {
            dragPos = visible()
            dragging = true
        }
        val before = dragPos
        dragPos = SheetDetents.drag(before, delta, h.peek, h.full).coerceAtMost(maxBody)
        return dragPos - before
    }
}

/**
 * Marks where the [d] part of a sheet's content ends (peek or half): put it
 * on a direct child of the content column. Only the [active] content marks
 * (an outgoing one, still fading out, does not). Read on every layout that
 * moves or resizes it, so a part that grows in place (route options found)
 * moves its mark too.
 */
fun Modifier.detentEnd(state: SheetState, d: Detent, active: Boolean = true): Modifier =
    onGloballyPositioned { c -> if (active) state.mark(d, c.positionInParent().y + c.size.height) }

/**
 * The browse map's bottom sheet: a frosted card with a grab handle that rests
 * at three heights ([Detent]: peek, half, full) and follows the finger in
 * between. A release settles on a detent with the theme's spring and a light
 * haptic tick; the body scrolls once the sheet is at its full height (a drag
 * on the body moves the sheet first, then scrolls it, as on other platforms).
 * The [footer] (the primary actions) always stays on screen.
 *
 * Back, when [backEnabled], is a predictive back: the sheet shrinks with the
 * gesture, springs back if it is cancelled and calls [onBack] when it is
 * committed. "Remove animations" moves it in single steps.
 */
@Composable
fun DetentSheet(
    state: SheetState,
    modifier: Modifier = Modifier,
    backEnabled: Boolean = false,
    onBack: () -> Unit = {},
    /** Changes when other content comes in: the body scrolls back to its top. */
    contentKey: Any? = null,
    footer: @Composable () -> Unit = {},
    body: @Composable ColumnScope.() -> Unit,
) {
    val colors = LocalOrbitColors.current
    val reduced = LocalReduceMotion.current
    val view = LocalView.current
    val scope = rememberCoroutineScope()
    val spatial: AnimationSpec<Float> = OrbitSprings.spatial()
    val spatialNow by rememberUpdatedState(spatial)
    val reducedNow by rememberUpdatedState(reduced)
    val flingVelocity = with(LocalDensity.current) { FLING_DP_S.dp.toPx() }
    val scroll = rememberScrollState()
    LaunchedEffect(contentKey) { scroll.scrollTo(0) }

    // The body follows its detent (and the content's size at it) with a spring, unless a finger holds it.
    LaunchedEffect(state) {
        snapshotFlow { if (state.dragging) null else state.heights.of(state.detent) }
            .distinctUntilChanged()
            .collect { target ->
                if (target == null) return@collect
                val h = state.height
                if (h.isRunning && h.targetValue == target) return@collect
                if (h.value.isNaN() || reducedNow) h.snapTo(target) else launch { h.animateTo(target, spatialNow) }
            }
    }

    fun settle(velocity: Float) {
        if (!state.dragging) return
        val from = state.detent
        val to = SheetDetents.settle(state.heights, state.dragPos, velocity, flingVelocity)
        scope.launch {
            state.height.snapTo(state.dragPos)
            state.detent = to
            state.dragging = false
            if (to != from) tick(view)
            val target = state.heights.of(to)
            if (reducedNow) state.height.snapTo(target) else state.height.animateTo(target, spatialNow, initialVelocity = velocity)
        }
    }

    val nested = remember(state) {
        object : NestedScrollConnection {
            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                // Finger up: the sheet grows to its full height before the body scrolls.
                if (available.y < 0 && source == NestedScrollSource.UserInput && state.visible() < state.heights.full - 0.5f) {
                    val took = state.dragBy(minOf(-available.y, state.heights.full - state.visible()))
                    return Offset(0f, -took)
                }
                return Offset.Zero
            }

            override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
                // Finger down with the body at its top: the sheet shrinks.
                if (available.y > 0 && source == NestedScrollSource.UserInput) {
                    return Offset(0f, -state.dragBy(-available.y))
                }
                return Offset.Zero
            }

            override suspend fun onPreFling(available: Velocity): Velocity {
                if (!state.dragging) return Velocity.Zero
                settle(-available.y)
                return available
            }
        }
    }

    // Predictive back: 0 at rest, up to 1 as the back gesture goes on.
    val backProgress = remember { Animatable(0f) }
    PredictiveBackHandler(enabled = backEnabled) { events ->
        try {
            events.collect { e -> if (!reducedNow) backProgress.snapTo(e.progress) }
            onBack()
            scope.launch { backProgress.animateTo(0f, spatialNow) }
        } catch (e: CancellationException) {
            scope.launch { backProgress.animateTo(0f, spatialNow) }
            throw e
        }
    }

    val drag = Modifier.draggable(
        rememberDraggableState { d -> state.dragBy(-d) },
        Orientation.Vertical,
        onDragStopped = { v -> settle(-v) },
    )
    Frosted(
        modifier
            .fillMaxWidth()
            .graphicsLayer {
                val p = backProgress.value
                val s = 1f - BACK_SCALE * p
                scaleX = s
                scaleY = s
                transformOrigin = TransformOrigin(0.5f, 1f)
            },
        RoundedCornerShape(OrbitRadii.card),
        backdrop = true,
    ) {
        Layout(
            contents = listOf(
                {
                    // The grab handle: drag it, or tap it to step to the next height.
                    val expanded = state.detent == Detent.FULL
                    // A 48 dp tall strip to touch; the drawn handle stays small.
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .height(MinTouch)
                            .then(drag)
                            .clickable(role = Role.Button, onClickLabel = if (expanded) "Make smaller" else "Make larger") {
                                state.detent = SheetDetents.next(state.heights, state.detent)
                                tick(view)
                            }
                            .semantics {
                                contentDescription = "Sheet handle"
                                stateDescription = when (state.detent) {
                                    Detent.PEEK -> "Small"
                                    Detent.HALF -> "Half height"
                                    Detent.FULL -> "Full height"
                                }
                                customActions = listOf(
                                    CustomAccessibilityAction("Full height") { state.detent = Detent.FULL; true },
                                    CustomAccessibilityAction("Small") { state.detent = Detent.PEEK; true },
                                )
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        Box(Modifier.size(width = 36.dp, height = 4.dp).clip(RoundedCornerShape(2.dp)).background(colors.muted.copy(alpha = 0.45f)))
                    }
                },
                {
                    Box(Modifier.nestedScroll(nested)) {
                        Column(
                            Modifier
                                .fillMaxWidth()
                                .verticalScroll(scroll)
                                .onSizeChanged { state.content = it.height.toFloat() },
                            content = body,
                        )
                    }
                },
                { Box(Modifier.then(drag)) { footer() } },
            ),
        ) { (handle, bodyM, footerM), c ->
            val w = c.maxWidth
            val hp = handle.first().measure(Constraints.fixedWidth(w))
            val fp = footerM.first().measure(Constraints(minWidth = w, maxWidth = w))
            val room = if (c.hasBoundedHeight) (c.maxHeight - hp.height - fp.height).coerceAtLeast(0) else Int.MAX_VALUE
            if (state.maxBody != room.toFloat()) state.maxBody = room.toFloat()
            val vis = state.visible().let { if (it.isNaN()) 0f else it }.roundToInt().coerceIn(0, room)
            val bp = bodyM.first().measure(Constraints.fixed(w, vis))
            layout(w, hp.height + vis + fp.height) {
                hp.place(0, 0)
                bp.place(0, hp.height)
                fp.place(0, hp.height + vis)
            }
        }
    }
}

/** A light tick as the sheet lands on another height. */
private fun tick(view: View) {
    val kind = if (Build.VERSION.SDK_INT >= 34) HapticFeedbackConstants.SEGMENT_TICK else HapticFeedbackConstants.CLOCK_TICK
    view.performHapticFeedback(kind)
}

/** A release at least this fast (dp/s) goes on to the next detent. */
private const val FLING_DP_S = 400

/** How much the sheet shrinks at the end of a back gesture (fraction of its size). */
private const val BACK_SCALE = 0.08f
