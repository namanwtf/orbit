package org.orbitmaps.app.map

/**
 * MapLibre as the driven part's layers meet it, frame by frame, for tests of [TrailPlan]: a
 * filter shows [lag] frames after it is set (the tiles are laid out again, in order; until then
 * the layer goes on drawing the cells of its old filter), a line gradient in the very next frame,
 * over whatever cell its layer draws then. Each frame is reported back to the plan
 * ([Port.rendered]) [staleReports] frames late (reports already on their way when a change is
 * made), "fully" when no filter waited to show. [reload] is a new style: nothing of the route
 * is drawn until its data has been laid out again.
 *
 * [grey] is what the frame on screen draws grey, as spans of metres along the line.
 */
class LaggyMap(private val trail: RouteTrail, private val port: Port, var lag: Int = 2, private val staleReports: Int = 0) {
    /** The plan as the map sees it (an adapter, so the same frames can be played to any version of it). */
    interface Port {
        val slots: Int
        val done: Int
        fun slotCell(s: Int): Int
        fun greyTo(s: Int): Double
        fun update(along: Double, nowMs: Long): Boolean
        fun sent(nowMs: Long) {}
        fun rendered(fully: Boolean, nowMs: Long): Boolean = false
        fun restyled() {}
    }

    var frame = 0
        private set

    /** The clock, in milliseconds: [msPerFrame] a frame (30 frames a second, or one per fix when the map draws only then). */
    var nowMs = 0L
        private set
    var msPerFrame = 1000.0 / 30
    private var clock = 0.0

    /** No frame ever renders fully (tiles of other sources always on their way). */
    var neverFully = false

    private val unset = Int.MIN_VALUE
    private var setDone = unset
    private val setCell = IntArray(port.slots) { unset }

    private var drawnDone = 0
    private val drawnCell = IntArray(port.slots) { -1 }

    /** How much of the cell its layer draws each slot's gradient greys (from the cell's start). */
    private val fraction = DoubleArray(port.slots)

    private class Change(val at: Int, val slot: Int, val value: Int)

    private val waiting = ArrayDeque<Change>()
    private var lastAt = 0
    private val reports = ArrayDeque<Boolean>()

    /** Nothing of the route is drawn before this frame (a new style's data being laid out). */
    private var dataAt = 0

    /** Like map/TrailLayers.apply: filters that changed, every slot's gradient; then the plan is told. */
    fun apply() {
        if (port.done != setDone) {
            setDone = port.done
            queue(-1, port.done)
        }
        for (s in 0 until port.slots) {
            val c = port.slotCell(s)
            if (c != setCell[s]) {
                setCell[s] = c
                queue(s, c)
            }
            fraction[s] = fractionOf(TrailGradient.grey(trail.cells.getOrNull(c), port.greyTo(s), GREY))
        }
        port.sent(nowMs)
    }

    private fun queue(slot: Int, value: Int) {
        val at = maxOf(frame + lag, lastAt, dataAt)
        lastAt = at
        waiting.addLast(Change(at, slot, value))
    }

    /** A new style: new layers drawing nothing, the route's data laid out again [dataFrames] frames from now (the plan is given at once). */
    fun reload(dataFrames: Int) {
        waiting.clear()
        drawnDone = 0
        drawnCell.fill(-1)
        setDone = unset
        setCell.fill(unset)
        dataAt = frame + dataFrames
        lastAt = dataAt
        port.restyled()
        apply()
    }

    /** Whether the last frame rendered drew the route at all (not while a new style's data is laid out). */
    var drawsRoute = true
        private set

    /** Renders the next frame and reports one back; true when the plan was given again. */
    fun render(): Boolean {
        while (waiting.isNotEmpty() && waiting.first().at <= frame) {
            val c = waiting.removeFirst()
            if (c.slot < 0) drawnDone = c.value else drawnCell[c.slot] = c.value
        }
        renderedSpans = spans()
        drawsRoute = frame >= dataAt
        reports.addLast(waiting.isEmpty() && drawsRoute && !neverFully)
        frame++
        clock += msPerFrame
        nowMs = clock.toLong()
        if (reports.size > staleReports && port.rendered(reports.removeFirst(), nowMs)) {
            apply()
            return true
        }
        return false
    }

    /** The grey of the last frame rendered. */
    var renderedSpans: List<Pair<Double, Double>> = emptyList()
        private set

    /** The slots' part of it. */
    var renderedSlotSpans: List<Pair<Double, Double>> = emptyList()
        private set

    private fun spans(): List<Pair<Double, Double>> {
        renderedSlotSpans = slotSpans()
        if (frame < dataAt) return emptyList()
        val out = ArrayList<Pair<Double, Double>>(renderedSlotSpans)
        if (drawnDone > 0) out.add(0.0 to trail.cells[minOf(drawnDone, trail.cells.size) - 1].end)
        return out.sortedBy { it.first }
    }

    private fun slotSpans(): List<Pair<Double, Double>> {
        if (frame < dataAt) return emptyList()
        val out = ArrayList<Pair<Double, Double>>()
        for (s in 0 until port.slots) {
            val c = trail.cells.getOrNull(drawnCell[s]) ?: continue
            if (fraction[s] > 0) out.add(c.start to c.start + fraction[s] * c.length)
        }
        return out.sortedBy { it.first }
    }

    companion object {
        const val GREY = 0xFF9CA3AF.toInt()

        fun fractionOf(steps: TrailSteps): Double = when {
            steps.first == TrailGradient.CLEAR -> 0.0
            steps.colors.last() != TrailGradient.CLEAR -> 1.0
            else -> steps.at[0]
        }

        /** Metres of [0, upTo] the [spans] leave out. */
        fun gap(spans: List<Pair<Double, Double>>, upTo: Double): Double {
            var reach = 0.0
            var missing = 0.0
            for ((a, b) in spans) {
                if (a > reach) missing += minOf(a, upTo) - reach
                reach = maxOf(reach, b)
                if (reach >= upTo) return missing
            }
            return missing + maxOf(0.0, upTo - reach)
        }

        /** How far past [car] the [spans] reach (0: not past it). */
        fun past(spans: List<Pair<Double, Double>>, car: Double): Double = maxOf(0.0, (spans.maxOfOrNull { it.second } ?: 0.0) - car)
    }
}

/** The current plan through [LaggyMap.Port]. */
class CurrentPlan(trail: RouteTrail) : LaggyMap.Port {
    val plan = TrailPlan(trail)
    override val slots = TrailPlan.SLOTS
    override val done get() = plan.done
    override fun slotCell(s: Int) = plan.slotCell[s]
    override fun greyTo(s: Int) = plan.greyTo[s]
    override fun update(along: Double, nowMs: Long) = plan.update(along)
    override fun sent(nowMs: Long) = plan.sent(nowMs)
    override fun rendered(fully: Boolean, nowMs: Long) = plan.rendered(fully, nowMs)
    override fun restyled() = plan.restyled()
}
