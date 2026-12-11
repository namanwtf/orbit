package org.orbitmaps.app.ui

import android.view.View
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityManager
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.material3.LocalTextStyle
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.traversalIndex
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.abs

/** Smallest touch target edge (Android guidance; WCAG 2.5.8 asks for 24 dp, 2.5.5 for 44). */
val MinTouch: Dp = 48.dp

/** At least [MinTouch] in both directions; what is drawn inside keeps its own size and stays centred when the caller centres it. */
fun Modifier.minTouchSize(): Modifier = sizeIn(minWidth = MinTouch, minHeight = MinTouch)

/** At least [MinTouch] tall (rows, chips and buttons whose width follows their text). */
fun Modifier.minTouchHeight(): Modifier = sizeIn(minHeight = MinTouch)

/**
 * A full-screen page drawn over the map screen (Offline regions, Settings,
 * Saved places, About). The map screen stays composed under it, and Compose
 * leaves out of the accessibility tree only the nodes that a semantics node
 * drawn on top covers completely. The page's own root had no semantics, so
 * the map's search box, buttons and cards showed through to TalkBack in
 * every gap between the page's controls (beside a title, between rows).
 * As a pane, the root is one node over the whole screen: nothing under it is
 * reachable, and TalkBack says [title] once when the page opens.
 */
fun Modifier.pageRoot(title: String): Modifier = semantics { paneTitle = title }

/**
 * Sends one "window content changed" (subtree) accessibility event for this
 * window whenever [key] changes, once the change is laid out.
 *
 * Accessibility clients cache the node tree and drop a part of it only when
 * an event says it changed. Compose sends those events only while a service
 * that the system lists as enabled runs (TalkBack, Switch Access, Voice
 * Access); UiAutomation clients (UiAutomator, `uiautomator dump`, the e2e
 * test) are not listed, so for them Compose stays silent and they keep
 * reading the tree as it was until some unrelated window or view event
 * clears their cache. This event goes through the view system instead,
 * which sends it whenever accessibility is on at all. With TalkBack it adds
 * one event per change to the ones Compose sends; with accessibility off
 * nothing is sent.
 *
 * [key] should change with what the page lists, not with every progress
 * tick, so the events stay rare.
 */
@Composable
fun ReportContentChange(key: Any?) {
    val view = LocalView.current
    LaunchedEffect(view, key) {
        if (!ContentChange.listening(view)) return@LaunchedEffect
        // The next frame starts after this one's layout, which composes new lazy rows.
        withFrameNanos { }
        ContentChange.notify(view)
    }
}

/** The view-system side of [ReportContentChange]. */
object ContentChange {
    /** True when any accessibility client, UiAutomation included, receives events. */
    fun listening(view: View): Boolean =
        view.context.getSystemService(AccessibilityManager::class.java)?.isEnabled == true

    /**
     * Asks the window to send TYPE_WINDOW_CONTENT_CHANGED with
     * CONTENT_CHANGE_TYPE_SUBTREE for [view] (the window's Compose view):
     * clients drop every node under it and read the current tree. The window
     * batches such requests (at most one event per 100 ms).
     */
    fun notify(view: View) {
        if (!view.isAttachedToWindow) return
        view.parent?.notifySubtreeAccessibilityStateChanged(view, view, AccessibilityEvent.CONTENT_CHANGE_TYPE_SUBTREE)
    }
}

/**
 * Where a HUD part comes in TalkBack's swipe order: each part is a group
 * (its own content stays together) and the parts go turn card, alerts,
 * speed, limit and road, trip pill, map buttons, trip bar, credit, whatever their place on
 * screen in portrait or landscape.
 */
enum class HudOrder { TURN, ALERTS, SPEED, ROAD_LIMIT, PILL, BUTTONS, RAIL, CREDIT }

fun Modifier.hudOrder(o: HudOrder): Modifier = semantics {
    isTraversalGroup = true
    traversalIndex = o.ordinal.toFloat()
}

/**
 * Text that grows with the system font size up to [FontScaleCap.sp]'s cap.
 * Big HUD numbers (turn distance, time left, speed) are already large; past
 * the cap they would push the road name and the rest of the card off the
 * panel, so they stop growing there while small text keeps scaling to 200 %.
 */
object FontScaleCap {
    /** The HUD's largest numbers stop at 1.5 times their size. */
    const val HUD_NUMBERS = 1.5f

    /** Words on the turn card and the pill stop at 1.6 times their size (still above 28 sp). */
    const val HUD_WORDS = 1.6f

    /** Text inside fixed signs (speed, the limit) grows at most 1.3 times, with the sign. */
    const val SIGNS = 1.3f

    /**
     * Pixel size for text of [baseSp] that the font scale makes [scaledPx]
     * (nonlinear on Android 14+), capped at [maxScale] times its size at
     * scale 1 ([density] px per dp).
     */
    fun cappedPx(baseSp: Float, scaledPx: Float, density: Float, maxScale: Float): Float = minOf(scaledPx, baseSp * density * maxScale)

    /** How much a fixed-size sign grows for [fontScale]: 1 to [SIGNS]. */
    fun signScale(fontScale: Float): Float = fontScale.coerceIn(1f, SIGNS)
}

/** [base] sp, growing with the font scale up to [maxScale] times (see [FontScaleCap]). */
@Composable
fun cappedSp(base: Float, maxScale: Float): TextUnit {
    val d = LocalDensity.current
    return with(d) {
        val scaled = base.sp.toPx()
        val px = FontScaleCap.cappedPx(base, scaled, density, maxScale)
        if (px >= scaled) base.sp else px.toSp()
    }
}

/**
 * The OpenType feature for tabular figures: every digit takes the same
 * width, so a number that changes in place (the speed, a limit, a distance
 * counting down) keeps its width instead of jittering as its digits change.
 */
const val TABULAR_FIGURES = "tnum"

/** The current text style with [TABULAR_FIGURES], for numbers that change while on screen. */
@Composable
@ReadOnlyComposable
fun tabularFigures(): TextStyle = LocalTextStyle.current.copy(fontFeatureSettings = TABULAR_FIGURES)

/**
 * What the HUD announces through its polite live region, so a TalkBack user
 * hears each change once and nothing in between: the next maneuver when it
 * changes (with its distance at that moment), "Rerouting" when a reroute
 * starts, a speed camera when it first comes into range, and each new note
 * about the way ahead on a walk ("Steps in 80 m"). The distance counting down
 * is never announced: it is read when the turn card is focused. With voice
 * guidance on, the voice says maneuvers and cameras and the live region does
 * not repeat them (in Alerts only the voice says cameras but not maneuvers);
 * the voice does not say walk notes, so they are announced either way.
 *
 * One instance per trip; [update] is called once per HUD state and returns
 * the text for the live region, which only changes on those events.
 */
class HudAnnouncer {
    /** The next maneuver as the HUD shows it. [atM] is its distance from the destination (it stays put while driving toward it). */
    data class Step(val verb: String, val target: String, val atM: Double, val distance: String)

    /** A note about the way ahead on a walk: [key] names the thing (steps, footbridge) where it is; [text] is what the card shows now. */
    data class Note(val key: String, val text: String)

    private var step: Step? = null
    private var noteKey: String? = null
    private var camera = false
    private var rerouting = false

    /** The live region's text; null before anything was announced. */
    var text: String? = null
        private set

    /** Announcements made so far (for tests). */
    var count: Int = 0
        private set

    /**
     * [voiceSpeaks]: voice guidance is on and already says maneuvers and
     * cameras, so they are not announced a second time (a reroute still is:
     * the voice does not say it). [voiceSaysCameras]: the voice says cameras
     * (also in Alerts only, where [voiceSpeaks] is false).
     */
    fun update(
        next: Step?,
        reroutingNow: Boolean,
        cameraDistance: String?,
        voiceSpeaks: Boolean = false,
        note: Note? = null,
        voiceSaysCameras: Boolean = voiceSpeaks,
    ): String? {
        val parts = ArrayList<String>(2)
        if (reroutingNow && !rerouting) parts += "Rerouting"
        rerouting = reroutingNow
        if (next != null && !reroutingNow && isNewStep(next)) {
            if (!voiceSpeaks) parts += sayStep(next)
            step = next
        }
        if (cameraDistance != null && !camera && !voiceSaysCameras) parts += "Speed camera ahead, in $cameraDistance"
        camera = cameraDistance != null
        // Each note once, when it first shows: not again as its distance counts down, nor if it blinks off and back.
        if (note != null && note.key != noteKey) {
            parts += note.text
            noteKey = note.key
        }
        if (parts.isNotEmpty()) {
            text = parts.joinToString(". ")
            count++
        }
        return text
    }

    private fun isNewStep(next: Step): Boolean {
        val last = step ?: return true
        return last.verb != next.verb || last.target != next.target || abs(last.atM - next.atM) > SAME_STEP_M
    }

    companion object {
        /** The same maneuver moves a little between fixes (snapping, rounding); a new step is further away. */
        const val SAME_STEP_M = 30.0

        fun sayStep(s: Step): String = buildString {
            append(s.verb)
            if (s.target.isNotBlank()) append(", ").append(s.target)
            append(", in ").append(s.distance)
        }
    }
}
