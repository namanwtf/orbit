package org.orbitmaps.app.map

import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * When the turn arrow's light sweep runs: a soft band of light that travels once along the arrow
 * from its tail to its head ([TurnArrowSweep.SWEEP_MS]) and lights the head as it reaches it.
 * Battery first: never a loop, never a running animation. Per arrow (a route's plan and the
 * arrow's head, as the grow), at most twice:
 *
 *  - [Shot.APPEAR]: when the arrow first shows (after it has grown);
 *  - [Shot.NEAR]: once, when the turn is [NEAR_M] ahead or less. An arrow that first shows
 *    already that near gets the one sweep only (the two would run back to back).
 *
 * Nothing more for that arrow however long the car waits before the turn (a red light), and
 * however the distance jitters round [NEAR_M]; a new arrow (the next turn, a new route) starts
 * again. One per drawer, main thread. The frames ([frames]) are worked out when a sweep starts,
 * so a frame only hands the map a ready text, as the grow's; then the map is still again.
 * Reduced motion and battery saver run none (the schedule still moves on, so turning them off
 * mid-approach never fires a stale one); the car screen draws the arrow still.
 */
class TurnArrowSweep {
    enum class Shot { NONE, APPEAR, NEAR }

    private var plan: TurnArrowPlan? = null
    private var head = -1
    private var nearDone = false

    /**
     * The sweep to run now for [plan]'s arrow with head [head] (-1: no arrow), the turn
     * [toTurn] metres ahead: [Shot.NONE] for none.
     */
    fun next(plan: TurnArrowPlan?, head: Int, toTurn: Double): Shot {
        if (plan == null || head < 0) {
            this.plan = null
            this.head = -1
            return Shot.NONE
        }
        val near = toTurn.isFinite() && toTurn <= NEAR_M
        if (plan !== this.plan || head != this.head) {
            this.plan = plan
            this.head = head
            nearDone = near
            return Shot.APPEAR
        }
        if (!nearDone && near) {
            nearDone = true
            return Shot.NEAR
        }
        return Shot.NONE
    }

    companion object {
        /** How long the light takes from the tail to the head. */
        const val SWEEP_MS = 700L

        /** The second sweep runs when the turn is this near. */
        const val NEAR_M = 60.0

        /** The band of light is this share of the arrow long. */
        const val BAND_SHARE = 0.3

        /** Feature properties: the band's kind, its opacity; the lit head's kind and how lit it is (0…1). */
        const val BAND = "w"
        const val OPACITY = "o"
        const val LIT = "b"

        /** Where the band's middle is at [t] (0…1) of the sweep, as a share from just before the tail (0) to just past the head (1): easing in and out. */
        fun eased(t: Double): Double {
            val x = t.coerceIn(0.0, 1.0)
            return x * x * (3 - 2 * x)
        }

        /**
         * The sweep's data at [t] (0…1) for [arrow] cut at [from] (the car, [TurnArrows.cut]):
         * the band ([BAND], one per level), centred on its way from a half band before the arrow's
         * start to a half band past its end, clipped to the arrow, its [OPACITY] following the
         * tail's fade (faint on the fading tail, full on the body); and the head ([TurnArrows.HEAD])
         * lit ([LIT]) as the band reaches it. Empty before the band reaches the arrow and after it
         * has left.
         */
        fun geoJson(plan: TurnArrowPlan, arrow: TurnArrow, t: Double, from: Double = arrow.start): String {
            val len = arrow.end - arrow.start
            if (plan.line.size < 2 || len <= 0.0) return TurnArrows.EMPTY
            val band = BAND_SHARE * len
            val mid = arrow.start - band / 2 + (len + band) * eased(t)
            val a = maxOf(mid - band / 2, from.coerceIn(arrow.start, arrow.end))
            val b = minOf(mid + band / 2, arrow.end)
            val lit = (1 - abs(mid - arrow.end) / band).coerceIn(0.0, 1.0)
            val levels = plan.levels.ifEmpty { RouteLevels.unknown(plan.length) }
            val sb = StringBuilder(1024)
            sb.append("{\"type\":\"FeatureCollection\",\"features\":[")
            var n = 0
            if (b - a >= 0.05) {
                val fade = ((mid - arrow.start) / (TurnArrows.TAIL_SHARE * len)).coerceIn(0.0, 1.0)
                n = TurnArrows.appendLines(sb, plan, levels, a, b, BAND, ",\"$OPACITY\":${(fade * 100).roundToInt() / 100.0}", n)
            }
            if (lit >= 0.01) {
                val tip = RouteLevels.clip(plan.line, plan.cum, arrow.end, arrow.end).last()
                val heading = (TurnArrows.headBearing(plan, arrow.start, arrow.end) * 10).roundToInt() / 10.0
                if (n > 0) sb.append(',')
                sb.append("{\"type\":\"Feature\",\"properties\":{\"${TurnArrows.KIND}\":\"${TurnArrows.HEAD}\",\"${TurnArrows.LEVEL}\":\"")
                sb.append(TurnArrows.levelAt(levels, arrow.end - 0.25).code)
                sb.append("\",\"${TurnArrows.BEARING}\":").append(heading)
                sb.append(",\"$LIT\":").append((lit * 100).roundToInt() / 100.0)
                sb.append("},\"geometry\":{\"type\":\"Point\",\"coordinates\":")
                GeoJsonText.coord(sb, tip)
                sb.append("}}")
            }
            sb.append("]}")
            return sb.toString()
        }

        /** One sweep of [arrow] cut at [from]: [count] frames, the last one empty (the light gone, the map still). */
        fun frames(plan: TurnArrowPlan, arrow: TurnArrow, from: Double, count: Int): List<String> {
            val n = count.coerceAtLeast(2)
            return List(n) { i -> if (i == n - 1) TurnArrows.EMPTY else geoJson(plan, arrow, i.toDouble() / (n - 2).coerceAtLeast(1), from) }
        }
    }
}
