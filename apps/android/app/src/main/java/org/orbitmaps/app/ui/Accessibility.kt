package org.orbitmaps.app.ui

import androidx.compose.foundation.layout.sizeIn
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.traversalIndex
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
 * Where a HUD part comes in TalkBack's swipe order: each part is a group
 * (its own content stays together) and the parts go turn card, alerts,
 * speed, trip pill, map buttons, trip bar, credit, whatever their place on
 * screen in portrait or landscape.
 */
enum class HudOrder { TURN, ALERTS, SPEED, PILL, BUTTONS, RAIL, CREDIT }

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
 * What the HUD announces through its polite live region, so a TalkBack user
 * hears each change once and nothing in between: the next maneuver when it
 * changes (with its distance at that moment), "Rerouting" when a reroute
 * starts, and a speed camera when it first comes into range. The distance
 * counting down is never announced: it is read when the turn card is focused.
 * With voice guidance on, the voice says maneuvers and cameras and the live
 * region does not repeat them.
 *
 * One instance per trip; [update] is called once per HUD state and returns
 * the text for the live region, which only changes on those events.
 */
class HudAnnouncer {
    /** The next maneuver as the HUD shows it. [atM] is its distance from the destination (it stays put while driving toward it). */
    data class Step(val verb: String, val target: String, val atM: Double, val distance: String)

    private var step: Step? = null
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
     * the voice does not say it).
     */
    fun update(next: Step?, reroutingNow: Boolean, cameraDistance: String?, voiceSpeaks: Boolean = false): String? {
        val parts = ArrayList<String>(2)
        if (reroutingNow && !rerouting) parts += "Rerouting"
        rerouting = reroutingNow
        if (next != null && !reroutingNow && isNewStep(next)) {
            if (!voiceSpeaks) parts += sayStep(next)
            step = next
        }
        if (cameraDistance != null && !camera && !voiceSpeaks) parts += "Speed camera ahead, in $cameraDistance"
        camera = cameraDistance != null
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
