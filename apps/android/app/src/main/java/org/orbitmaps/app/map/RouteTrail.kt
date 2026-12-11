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
 * stretches only past the car's cell ([ahead]: a filter, moved with it), and [SLOTS] slots, each
 * one cell drawn with line gradients: grey up to [greyTo], see-through from [xrayFrom].
 *
 * A gradient shows in the next frame. A filter shows only once MapLibre has laid the tiles out
 * again: a frame or two on a phone, much longer while it lays out a whole new style (the day and
 * night switch); until then the layer goes on drawing the cells of its old filter, with its new
 * gradient. So the plan keeps track of what the layers may still be drawing, from what it has
 * given the map ([sent]) and the frames MapLibre reports ([rendered]), and never counts on a
 * filter it has not seen drawn:
 *
 *  - the car's cell and the next ones are given a slot ahead of time ("armed": nothing grey,
 *    nothing see-through, so it draws nothing), so entering a cell changes only gradients;
 *  - the slot of a cell left behind draws it all grey until the map has drawn a [done] filter
 *    that includes it; only then is it armed with a cell ahead, so no frame shows a passed cell
 *    neither grey whole nor in a slot (as long as MapLibre reports full frames, see [rendered]);
 *  - a slot whose layer may still draw a cell ahead of the car (after a step back) greys nothing
 *    until its own cell is drawn, and shows the see-through line from the car only once it surely
 *    draws its own cell.
 *
 * Should every slot hold a cell left behind that the map has not yet drawn grey (the car crossed
 * cells faster than MapLibre lays them out), the car's own cell takes the slot of the oldest.
 *
 * Nothing is drawn ahead of the car: the cells before its own and its own cell up to where it is.
 * [update] says whether anything changed; it changes nothing for less than [MIN_STEP_M] of
 * movement forward (any step back is drawn), so a car standing still costs nothing. A new route
 * is a new plan. Pure Kotlin, unit-tested (with a stand-in for MapLibre's delays).
 */
class TrailPlan(private val trail: RouteTrail) {
    /** The cells before this one are drawn grey whole. */
    var done = 0
        private set

    /** The see-through line's own stretches show for the cells after this one (-1: all of them, before the trip). */
    var ahead = -1
        private set

    /** Each slot's cell (-1: none). */
    val slotCell = IntArray(SLOTS) { -1 }

    /** Where each slot's grey ends, in metres along the line (its cell's start: none; its end: all of it). */
    val greyTo = DoubleArray(SLOTS)

    /** Where each slot's see-through line starts, in metres along the line (its cell's end: none). */
    val xrayFrom = DoubleArray(SLOTS)

    private var cell = -1
    private var shown = Double.NaN

    /** Each slot may draw grey: every cell its layer may still be drawing is behind the car or the car's. */
    private val greyOk = BooleanArray(SLOTS)

    /** Each slot surely draws its own cell, and no other. */
    private val ownOnly = BooleanArray(SLOTS)

    // What the map surely draws (or, after a long wait, every value it may be drawing): the done
    // filter at least [baseDone], each slot at most cell [baseHigh], exactly [baseCell] when [baseExact].
    // A new plan starts from layers drawing none of its cells (a new route's data replaces the old).
    private var baseDone = 0
    private val baseHigh = IntArray(SLOTS) { -1 }
    private val baseCell = IntArray(SLOTS) { -1 }
    private val baseExact = BooleanArray(SLOTS) { true }

    // The filters given to the map since, not yet seen drawn, oldest first: when (frame count and
    // milliseconds), done, the slots' cells.
    private val sentAt = LongArray(QUEUE)
    private val sentMs = LongArray(QUEUE)
    private val sentDone = IntArray(QUEUE)
    private val sentCells = Array(QUEUE) { IntArray(SLOTS) }
    private var sentCount = 0

    /** A filter changed since the map was last given the plan (a new plan's are all new to the map). */
    private var filtersChanged = true

    /** Frames MapLibre has reported. */
    private var frames = 0L

    private val before = IntArray(SLOTS)
    private val beforeGrey = DoubleArray(SLOTS)
    private val beforeXray = DoubleArray(SLOTS)

    /** The car's cell, -1 before the first [update]. */
    val carCell: Int get() = cell

    /** Where the grey ends now (metres along the line): the car's place as last drawn; 0 before the first [update]. */
    val greyEnd: Double get() = if (cell < 0) 0.0 else shown

    /** The car is [along] metres along the line: true when what the map draws changed. */
    fun update(along: Double): Boolean {
        val cells = trail.cells
        if (cells.isEmpty() || !along.isFinite()) return false
        val d = along.coerceIn(0.0, trail.length)
        val i = trail.cellAt(d)
        if (i == cell) {
            // Any step back is drawn (the grey never runs ahead of the car); forward, a visible one.
            if (!(d < shown || d - shown >= MIN_STEP_M)) return false
            shown = d
            val s = slotCell.indexOf(i)
            if (s >= 0) paint(s)
            return true
        }
        cell = i
        shown = d
        if (done != i) {
            done = i
            filtersChanged = true
        }
        ahead = i
        assign()
        return true
    }

    /** The map has been given the plan as it is now, at [nowMs] (MapController, right after map/TrailLayers.apply). */
    fun sent(nowMs: Long) {
        if (!filtersChanged) return
        filtersChanged = false
        if (sentCount == QUEUE) {
            // Nothing seen drawn for a long while: the oldest joins what the map may be drawing.
            baseDone = minOf(baseDone, sentDone[0])
            for (s in 0 until SLOTS) {
                val c = sentCells[0][s]
                baseHigh[s] = maxOf(baseHigh[s], c)
                if (c != baseCell[s]) baseExact[s] = false
            }
            drop(1)
        }
        sentAt[sentCount] = frames
        sentMs[sentCount] = nowMs
        sentDone[sentCount] = done
        slotCell.copyInto(sentCells[sentCount])
        sentCount++
    }

    /**
     * MapLibre finished a frame ([fully]: every tile in view laid out, nothing pending), as its
     * did-finish-rendering-frame listener says, on the main thread. True when that let the plan
     * move on (a slot freed for a cell ahead): give the map the plan again.
     *
     * The filters given to the map are drawn once a frame renders fully [FULL_FRAMES] frames after
     * them or later (a filter change leaves the tiles to lay out again pending, so no frame drawn
     * with it is full before they are; the frames reported first may have been under way before
     * the change). A map that seldom renders fully while the car moves (tiles of other sources
     * always on their way, as on a slow emulator) would hold the cells left behind for good, so
     * a filter also counts as drawn [SETTLE_MS] after it was given, [FULL_FRAMES] frames later or
     * more. Costs nothing while no filter waits.
     */
    fun rendered(fully: Boolean, nowMs: Long): Boolean {
        frames++
        if (sentCount == 0) return false
        var k = sentCount - 1
        while (k >= 0) {
            if (frames - sentAt[k] >= FULL_FRAMES && (fully || nowMs - sentMs[k] >= SETTLE_MS)) break
            k--
        }
        if (k < 0) return false
        baseDone = sentDone[k]
        for (s in 0 until SLOTS) {
            val c = sentCells[k][s]
            baseHigh[s] = c
            baseCell[s] = c
            baseExact[s] = true
        }
        drop(k + 1)
        return reassess()
    }

    /** A new style: the driven part's layers are new and draw nothing until they are given the plan (which follows at once). */
    fun restyled() {
        sentCount = 0
        baseDone = 0
        baseHigh.fill(-1)
        baseCell.fill(-1)
        baseExact.fill(true)
        filtersChanged = true
        reassess()
    }

    private fun drop(n: Int) {
        for (j in n until sentCount) {
            sentAt[j - n] = sentAt[j]
            sentMs[j - n] = sentMs[j]
            sentDone[j - n] = sentDone[j]
            sentCells[j].copyInto(sentCells[j - n])
        }
        sentCount -= n
    }

    /** [assign] again; true when anything the map draws changed. */
    private fun reassess(): Boolean {
        if (cell < 0) return false
        slotCell.copyInto(before)
        greyTo.copyInto(beforeGrey)
        xrayFrom.copyInto(beforeXray)
        assign()
        return !before.contentEquals(slotCell) || !beforeGrey.contentEquals(greyTo) || !beforeXray.contentEquals(xrayFrom)
    }

    /** The lowest done filter the map may be drawing: the cells before it are surely grey. */
    private fun greyBefore(): Int {
        var low = minOf(baseDone, done)
        for (j in 0 until sentCount) low = minOf(low, sentDone[j])
        return low
    }

    /** The cells for the slots: the car's, then the next ones; a slot is freed only once its cell needs it no more. */
    private fun assign() {
        val last = trail.cells.size - 1
        val grey = greyBefore()
        for (s in 0 until SLOTS) {
            val c = slotCell[s]
            if (c < 0) continue
            // Behind the car and grey on the map without the slot, or further ahead than the slots reach (after a step back).
            if ((c < cell && c < grey) || c >= cell + SLOTS) setSlot(s, -1)
        }
        for (w in cell..minOf(cell + SLOTS - 1, last)) {
            if (slotCell.contains(w)) continue
            var s = slotCell.indexOf(-1)
            if (s < 0 && w == cell) s = oldestBehind()
            if (s < 0) break // the cells further ahead wait for a slot
            setSlot(s, w)
        }
        for (s in 0 until SLOTS) {
            val c = slotCell[s]
            var high = maxOf(baseHigh[s], c)
            var own = baseExact[s] && baseCell[s] == c
            for (j in 0 until sentCount) {
                val k = sentCells[j][s]
                high = maxOf(high, k)
                if (k != c) own = false
            }
            greyOk[s] = high <= cell
            ownOnly[s] = own
            paint(s)
        }
    }

    private fun setSlot(s: Int, c: Int) {
        if (slotCell[s] == c) return
        slotCell[s] = c
        filtersChanged = true
    }

    /** The slot with the cell furthest behind the car (-1: none behind). */
    private fun oldestBehind(): Int {
        var best = -1
        for (s in 0 until SLOTS) {
            val c = slotCell[s]
            if (c in 0 until cell && (best < 0 || c < slotCell[best])) best = s
        }
        return best
    }

    private fun paint(s: Int) {
        val c = slotCell[s]
        val tc = trail.cells.getOrNull(c)
        if (tc == null) {
            greyTo[s] = 0.0
            xrayFrom[s] = 0.0
            return
        }
        when {
            // Left behind: all grey until the map draws it in the done filter, nothing see-through.
            c < cell -> {
                greyTo[s] = if (greyOk[s]) tc.end else tc.start
                xrayFrom[s] = tc.end
            }
            // The car's: grey up to the car, see-through from it.
            c == cell -> {
                greyTo[s] = if (greyOk[s]) shown else tc.start
                xrayFrom[s] = if (ownOnly[s]) shown else tc.end
            }
            // Armed: nothing.
            else -> {
                greyTo[s] = tc.start
                xrayFrom[s] = tc.end
            }
        }
    }

    companion object {
        /** Slots: the car's cell, a cell left behind until the map has drawn it grey, and the cells ahead. */
        const val SLOTS = 4

        /** Less movement than this (metres) changes nothing: under a pixel at the drive zoom. */
        const val MIN_STEP_M = 0.3

        /** A frame rendered fully this many frames after a filter change, or later, shows it (two may have been under way). */
        const val FULL_FRAMES = 3

        /** A filter change counts as shown this long after it was given (ms), even with no frame rendered fully. */
        const val SETTLE_MS = 1_000L

        /** Filter changes waiting to be seen drawn, at most. */
        private const val QUEUE = 8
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

    /**
     * [cell]'s see-through colours (opaque) from [from] metres along the line, nothing before;
     * all in [ink] (0xRRGGBB) when given: the one route colour while navigating (map/RouteInk).
     */
    fun xray(cell: TrailCell?, from: Double, ink: Int? = null): TrailSteps {
        if (cell == null || cell.xrayAt.isEmpty()) return flat(CLEAR)
        val f = cell.progress(from)
        if (f >= 1.0) return flat(CLEAR)
        if (ink != null) return if (f <= 0.0) flat(opaque(ink)) else TrailSteps(CLEAR, doubleArrayOf(f), intArrayOf(opaque(ink)))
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
