package org.orbitmaps.app.map

import org.orbitmaps.app.geo.LngLat
import kotlin.math.roundToInt

/**
 * One cell of the route ([RouteTrail]): [start]…[end] metres along the line, on [level], with the
 * see-through line's colours in it ([xrayAt], [xrayColor]: none on the raised level, which the
 * see-through line never covers).
 */
class TrailCell(
    val start: Double,
    val end: Double,
    val level: RouteLevel,
    /** Where each see-through colour starts, in metres along the line (the first at [start]). */
    val xrayAt: DoubleArray,
    /** The see-through colour (0xRRGGBB) from each of [xrayAt] on. */
    val xrayColor: IntArray,
) {
    val length: Double get() = end - start

    /** [d] metres along the line as this cell's `line-progress`: 0 at its start, 1 at its end. */
    fun progress(d: Double): Double = if (length > 0) ((d - start) / length).coerceIn(0.0, 1.0) else 1.0
}

/**
 * The route cut into cells for the part already driven (grey) and the see-through line ahead,
 * so the map can split both right under the car, frame by frame, without sending the route again.
 *
 * Each cell is one feature of the driven part's source (map/RouteExtras.TRAVELLED, with line
 * metrics), on one level (map/RouteLevels: a cell never crosses from the ground onto a bridge or
 * into a tunnel), about [CELL_M] long. The map draws the cells behind the car grey whole (a filter
 * on the cell index, moved once per cell), and the car's own cell with a line gradient that turns
 * from grey to nothing at the car ([TrailPlan], [TrailGradient]): a paint property, so moving it
 * lays nothing out again. A gradient spans its feature (256 steps), so a cell of 100 m puts the
 * end of the grey within half a metre of where it should be.
 *
 * The cells lie on the see-through line's own grid (RouteLevels.xrayGeoJson: every cell boundary
 * is one of its stretches' boundaries, and each stretch carries its cell's index), so the
 * see-through line ahead of the car's cell is its own stretches and the car's cell is drawn from
 * here, from the car on, in the stretches' colours.
 *
 * A tunnel is one cell up to [TUNNEL_CELL_M], so the grey's dashes start where the dashed tunnel
 * route's do and lie on them. Pure Kotlin, unit-tested.
 */
class RouteTrail(val cells: List<TrailCell>) {
    private val starts = DoubleArray(cells.size) { cells[it].start }

    /** Where the last cell ends: the line's length. */
    val length: Double = cells.lastOrNull()?.end ?: 0.0

    /** The cell [d] metres along the line lies in (the last one at the end; -1 without cells). */
    fun cellAt(d: Double): Int = cellAt(starts, d)

    /** A cut of the route: [start]…[end] metres along the line on [level]. */
    data class Cut(val start: Double, val end: Double, val level: RouteLevel)

    companion object {
        /** About this long, in metres, on the ground and on bridges (a multiple of the see-through grid). */
        const val CELL_M = 100.0

        /** A tunnel up to this long is one cell; a longer one is cut on a grid of this. */
        const val TUNNEL_CELL_M = 500.0

        /** A cut shorter than this joins its neighbour on the same level (no sliver a car crosses in a frame). */
        const val MIN_CELL_M = 5.0

        /** Feature property: the cell's index, along the route ([RouteLevels.LEVEL] is its level). */
        const val INDEX = "i"

        val EMPTY = RouteTrail(emptyList())

        /** The index of the last of [starts] at or before [d] (0 before the first, -1 for none). */
        fun cellAt(starts: DoubleArray, d: Double): Int {
            if (starts.isEmpty()) return -1
            var lo = 0
            var hi = starts.size
            while (lo < hi) {
                val mid = (lo + hi) ushr 1
                if (starts[mid] <= d) lo = mid + 1 else hi = mid
            }
            return (lo - 1).coerceIn(0, starts.size - 1)
        }

        /** The cells' bounds and levels for a line of [length] metres with levels [runs]. */
        fun cuts(length: Double, runs: List<LevelRun>): List<Cut> {
            if (length <= 0 || runs.isEmpty()) return emptyList()
            val grid = RouteLevels.xrayStep(length)
            fun onGrid(m: Double) = grid * (m / grid).roundToInt().coerceAtLeast(1)
            val step = onGrid(CELL_M)
            val tunnelStep = onGrid(TUNNEL_CELL_M)
            val out = ArrayList<Cut>()
            for (r in runs) {
                val pieces = if (r.level == RouteLevel.TUNNEL && r.end - r.start <= TUNNEL_CELL_M) {
                    listOf(r.start to r.end)
                } else {
                    RouteLevels.cells(r.start, r.end, if (r.level == RouteLevel.TUNNEL) tunnelStep else step)
                }
                for ((a, b) in joinSlivers(pieces)) out.add(Cut(a, b, r.level))
            }
            return out
        }

        /** [pieces] (end to end) with any shorter than [MIN_CELL_M] joined to the one before (the first to the one after). */
        fun joinSlivers(pieces: List<Pair<Double, Double>>): List<Pair<Double, Double>> {
            val out = ArrayList<Pair<Double, Double>>()
            for (p in pieces) {
                val last = out.lastOrNull()
                when {
                    last != null && p.second - p.first < MIN_CELL_M -> out[out.size - 1] = last.first to p.second
                    last != null && out.size == 1 && last.second - last.first < MIN_CELL_M -> out[0] = last.first to p.second
                    else -> out.add(p)
                }
            }
            return out
        }

        /** The cells of a line with cumulative metres [cum] and levels [runs]; [color] the see-through colour (0xRRGGBB) at a distance. */
        fun of(cum: DoubleArray, runs: List<LevelRun>, color: (Double) -> Int): RouteTrail {
            val length = cum.lastOrNull() ?: 0.0
            if (cum.size < 2 || length <= 0) return EMPTY
            // The see-through line covers the ground and tunnel route, and only when the levels are known.
            val xray = !RouteLevels.isUnknown(runs)
            val grid = RouteLevels.xrayStep(length)
            val cells = cuts(length, runs).map { c ->
                if (!xray || c.level == RouteLevel.RAISED) return@map TrailCell(c.start, c.end, c.level, DoubleArray(0), IntArray(0))
                val at = ArrayList<Double>()
                val colors = ArrayList<Int>()
                for ((a, b) in RouteLevels.cells(c.start, c.end, grid)) {
                    val k = color((a + b) / 2)
                    if (colors.lastOrNull() == k) continue
                    at.add(a)
                    colors.add(k)
                }
                TrailCell(c.start, c.end, c.level, at.toDoubleArray(), colors.toIntArray())
            }
            return RouteTrail(cells)
        }

        /** The cells as the driven part's source: one LineString per cell, with its [INDEX] and level. */
        fun geoJson(line: List<LngLat>, cum: DoubleArray, trail: RouteTrail): String {
            if (line.size < 2 || trail.cells.isEmpty()) return RouteExtras.EMPTY
            val sb = StringBuilder(64 + line.size * 26 + trail.cells.size * 80)
            sb.append("""{"type":"FeatureCollection","features":[""")
            for ((i, c) in trail.cells.withIndex()) {
                if (i > 0) sb.append(',')
                sb.append("{\"type\":\"Feature\",\"properties\":{\"").append(INDEX).append("\":").append(i)
                sb.append(",\"").append(RouteLevels.LEVEL).append("\":\"").append(c.level.code)
                sb.append("\"},\"geometry\":{\"type\":\"LineString\",\"coordinates\":[")
                for ((k, p) in RouteLevels.clip(line, cum, c.start, c.end).withIndex()) {
                    if (k > 0) sb.append(',')
                    GeoJsonText.coord(sb, p)
                }
                sb.append("]}}")
            }
            sb.append("]}")
            return sb.toString()
        }
    }
}

/**
 * What the map draws of a [RouteTrail] for the car at a distance along the route: the cells
 * before the car's grey whole ([done]: a filter, moved once per cell), the see-through line's own
 * stretches only past the car's cell ([ahead]: a filter, moved with it), and two slots, each one
 * cell drawn with line gradients: grey up to [greyTo], see-through from [xrayFrom].
 *
 * A filter takes a frame or two to show (MapLibre lays the cells out again), a gradient shows in
 * the next frame. So the cell the car comes to is put in a slot ahead of time ("armed": nothing
 * grey, nothing see-through, so it draws nothing), and when the car enters it only gradients
 * change: that slot greys up to the car and shows the see-through line from it, the slot it
 * leaves turns its cell all grey (it stays drawn until [done] has caught up), and once the car is
 * half way through its new cell (and [REARM_MS] at least) that slot is armed with the next cell:
 * the filters get as long as the car takes over half a cell to show, each. A car that skips a
 * cell or goes back starts afresh.
 *
 * Nothing is drawn ahead of the car: the cells before its own and its own cell up to where it is.
 * [update] says whether anything changed; it changes nothing for less than [MIN_STEP_M] of
 * movement forward (any step back is drawn), so a car standing still costs nothing. A new route
 * is a new plan.
 */
class TrailPlan(private val trail: RouteTrail) {
    /** The cells before this one are drawn grey whole. */
    var done = 0
        private set

    /** The see-through line's own stretches show for the cells after this one (-1: all of them, before the trip). */
    var ahead = -1
        private set

    /** Each slot's cell (-1: none). */
    val slotCell = intArrayOf(-1, -1)

    /** Where each slot's grey ends, in metres along the line (its cell's start: none; its end: all of it). */
    val greyTo = doubleArrayOf(0.0, 0.0)

    /** Where each slot's see-through line starts, in metres along the line (its cell's end: none). */
    val xrayFrom = doubleArrayOf(0.0, 0.0)

    private var active = 0
    private var cell = -1
    private var shown = Double.NaN
    private var rearmAt = NO_REARM

    /** ...and not before the car is this far along the line (half way through its cell). */
    private var rearmFrom = 0.0

    /** The car's cell, -1 before the first [update]. */
    val carCell: Int get() = cell

    /** Where the grey ends now (metres along the line): the car's place as last drawn; 0 before the first [update]. */
    val greyEnd: Double get() = if (cell < 0) 0.0 else shown

    /** The car is [along] metres along the line at [nowMs]: true when what the map draws changed. */
    fun update(along: Double, nowMs: Long): Boolean {
        val cells = trail.cells
        if (cells.isEmpty() || !along.isFinite()) return false
        val d = along.coerceIn(0.0, trail.length)
        val i = trail.cellAt(d)
        when {
            i == cell -> {
                // Any step back is drawn (the grey never runs ahead of the car); forward, a visible one.
                val moved = d < shown || d - shown >= MIN_STEP_M
                val due = rearmAt != NO_REARM && nowMs >= rearmAt && d >= rearmFrom
                if (!moved && !due) return false
                if (moved) show(d)
                if (due) rearm()
            }
            cell >= 0 && i == cell + 1 -> cross(i, d, nowMs)
            else -> reset(i, d)
        }
        return true
    }

    private fun show(d: Double) {
        greyTo[active] = d
        xrayFrom[active] = d
        shown = d
    }

    /** Into the next cell: gradients only, when it was armed in time. */
    private fun cross(i: Int, d: Double, nowMs: Long) {
        val left = trail.cells[cell]
        val next = 1 - active
        slotCell[next] = i
        // The cell left behind: all grey, nothing see-through, until the filter for [done] shows it.
        greyTo[active] = left.end
        xrayFrom[active] = left.end
        done = i
        ahead = i
        active = next
        cell = i
        show(d)
        rearmAt = nowMs + REARM_MS
        rearmFrom = (trail.cells[i].start + trail.cells[i].end) / 2
    }

    /** The slot that held the cell left behind takes the next one, drawing nothing yet. */
    private fun rearm() {
        arm(1 - active, cell + 1)
        rearmAt = NO_REARM
    }

    private fun arm(slot: Int, c: Int) {
        val cells = trail.cells
        if (c !in cells.indices) {
            slotCell[slot] = -1
            greyTo[slot] = 0.0
            xrayFrom[slot] = 0.0
            return
        }
        slotCell[slot] = c
        greyTo[slot] = cells[c].start
        xrayFrom[slot] = cells[c].end
    }

    private fun reset(i: Int, d: Double) {
        done = i
        ahead = i
        active = 0
        cell = i
        slotCell[0] = i
        show(d)
        arm(1, i + 1)
        rearmAt = NO_REARM
    }

    companion object {
        /** Less movement than this (metres) changes nothing: under a pixel at the drive zoom. */
        const val MIN_STEP_M = 0.3

        /** The slot left behind is armed again no sooner than this after the car entered a cell (a filter shows in a frame or two). */
        const val REARM_MS = 400L

        private const val NO_REARM = Long.MIN_VALUE
    }
}

/**
 * A line gradient as steps along a feature's `line-progress`: [first] (0xAARRGGBB) from 0, then
 * [colors] from each of [at] (ascending, in 0…1). Never without a step (MapLibre needs one).
 */
class TrailSteps(val first: Int, val at: DoubleArray, val colors: IntArray)

/** The gradients of a [TrailPlan] slot's cell ([TrailCell.progress]). Pure Kotlin, unit-tested. */
object TrailGradient {
    const val CLEAR = 0x00000000

    private fun flat(color: Int) = TrailSteps(color, doubleArrayOf(1.0), intArrayOf(color))

    /** [cell] grey ([grey], 0xAARRGGBB) up to [greyTo] metres along the line, nothing after. */
    fun grey(cell: TrailCell?, greyTo: Double, grey: Int): TrailSteps {
        if (cell == null) return flat(CLEAR)
        val f = cell.progress(greyTo)
        return when {
            f <= 0.0 -> flat(CLEAR)
            f >= 1.0 -> flat(grey)
            else -> TrailSteps(grey, doubleArrayOf(f), intArrayOf(CLEAR))
        }
    }

    /** [cell]'s see-through colours (opaque) from [from] metres along the line, nothing before. */
    fun xray(cell: TrailCell?, from: Double): TrailSteps {
        if (cell == null || cell.xrayAt.isEmpty()) return flat(CLEAR)
        val f = cell.progress(from)
        if (f >= 1.0) return flat(CLEAR)
        val k = RouteTrail.cellAt(cell.xrayAt, from)
        val at = ArrayList<Double>()
        val colors = ArrayList<Int>()
        val first: Int
        if (f <= 0.0) {
            first = opaque(cell.xrayColor[k])
        } else {
            first = CLEAR
            at.add(f)
            colors.add(opaque(cell.xrayColor[k]))
        }
        for (j in k + 1 until cell.xrayAt.size) {
            val p = cell.progress(cell.xrayAt[j])
            if (p <= (at.lastOrNull() ?: 0.0) || p >= 1.0) continue
            at.add(p)
            colors.add(opaque(cell.xrayColor[j]))
        }
        if (at.isEmpty()) return flat(first)
        return TrailSteps(first, at.toDoubleArray(), colors.toIntArray())
    }

    /** 0xRRGGBB as an opaque 0xAARRGGBB. */
    fun opaque(rgb: Int): Int = rgb or 0xFF000000.toInt()
}
