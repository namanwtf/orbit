package org.orbitmaps.app.map

import org.json.JSONArray
import org.maplibre.android.maps.Style
import org.maplibre.android.style.expressions.Expression
import org.maplibre.android.style.layers.LineLayer
import org.maplibre.android.style.layers.PropertyFactory

/**
 * The map layers that split the route under the car (map/RouteTrail, [TrailPlan]): per level,
 * the driven cells grey whole ([done]: the route's old driven-part layers, map/RouteExtras) and
 * [TrailPlan.SLOTS] slots that each draw one cell with a line gradient ([slot]), and as many for
 * the see-through line's cell ([xraySlot], over its own stretches, OrbitStyle.ROUTE_XRAY). All on the
 * driven part's source, which holds every cell of the route from the start of the trip.
 *
 * [apply] brings the layers to a plan: filters only when a cell changes, else one or two line
 * gradients (a paint property: nothing is laid out again). Main thread, through the map gate.
 *
 * Per-frame budget (the car moving, up to the follow loop's cap of 30 frames a second, 20 in
 * battery saver): one or two `setProperties` calls, each a short `step` gradient, and nothing
 * else crosses into MapLibre: no source data, no filter (a filter moves once per cell). The
 * layers are looked up through the style's own table of layers Orbit added ([Style.getLayer]),
 * not [Style.getLayerAs], which asks the native map and gets a new layer object (with a
 * finalizer) back on every call; the layer ids, the `line-progress` input and the colours are
 * built once and reused.
 */
object TrailLayers {
    /** The levels, each with its own driven-part layers (a cell is drawn on its own level). */
    val LEVELS = listOf(RouteLevel.GROUND, RouteLevel.RAISED, RouteLevel.TUNNEL)

    private val SLOTS = arrayOf("a", "b", "c", "d")

    init {
        check(SLOTS.size == TrailPlan.SLOTS)
    }

    /** The layer that draws the cells behind the car's grey on [level]. */
    fun done(level: RouteLevel): String = when (level) {
        RouteLevel.GROUND -> RouteExtras.TRAVELLED
        RouteLevel.RAISED -> RouteExtras.TRAVELLED_RAISED
        RouteLevel.TUNNEL -> RouteExtras.TRAVELLED_TUNNEL
    }

    private val slotIds: Array<Array<String>> = Array(RouteLevel.entries.size) { l ->
        Array(SLOTS.size) { s -> "${done(RouteLevel.entries[l])}-${SLOTS[s]}" }
    }

    private val xraySlotIds: Array<String> = Array(SLOTS.size) { s -> "${OrbitStyle.ROUTE_XRAY}-${SLOTS[s]}" }

    /** Slot [slot]'s layer on [level]: one cell, grey up to the car (a line gradient). */
    fun slot(level: RouteLevel, slot: Int): String = slotIds[level.ordinal][slot]

    /** Slot [slot]'s see-through layer: one ground or tunnel cell, from the car on (a line gradient). */
    fun xraySlot(slot: Int): String = xraySlotIds[slot]

    /**
     * Whether the driven part's layer on [level] is dashed ([slot]: one of the slot layers).
     * In a tunnel the cells behind the car's are, like the tunnel route they grey out; a slot
     * never is: MapLibre draws a dashed line in its plain line colour and ignores its
     * `line-gradient` (the style spec's line-gradient requires no line-dasharray), so a dashed
     * slot would grey its whole cell, ahead of the car too, and an armed cell before the car is in it.
     */
    fun dashed(level: RouteLevel, slot: Boolean): Boolean = level == RouteLevel.TUNNEL && !slot

    private fun level(level: RouteLevel) = """["==",["get","${RouteLevels.LEVEL}"],"${level.code}"]"""

    private fun index(op: String, cell: Int) = """["$op",["get","${RouteTrail.INDEX}"],$cell]"""

    /** The cells before [done] on [level]. */
    fun doneFilter(level: RouteLevel, done: Int): JSONArray = JSONArray("""["all",${level(level)},${index("<", done)}]""")

    /** Cell [cell] when it is on [level] (-1: none). */
    fun slotFilter(level: RouteLevel, cell: Int): JSONArray = JSONArray("""["all",${level(level)},${index("==", cell)}]""")

    /** Cell [cell] when it is on the ground or in a tunnel (the see-through line never covers a bridge). */
    fun xraySlotFilter(cell: Int): JSONArray =
        JSONArray("""["all",["!=",["get","${RouteLevels.LEVEL}"],"${RouteLevel.RAISED.code}"],${index("==", cell)}]""")

    /** [steps] as a `line-gradient` step along `line-progress`. */
    fun gradient(steps: TrailSteps): Expression = Expression.step(
        progress,
        color(steps.first),
        *Array(steps.at.size) { Expression.stop(steps.at[it], color(steps.colors[it])) },
    )

    private val progress: Expression by lazy(LazyThreadSafetyMode.NONE) { Expression.lineProgress() }

    // The last few colours as expressions (immutable, so reused): a route has the grey, nothing,
    // and a handful of see-through colours, so a gradient builds no colour after the first frames.
    private val colorKeys = IntArray(COLORS)
    private val colorValues = arrayOfNulls<Expression>(COLORS)
    private var colorNext = 0

    private fun color(argb: Int): Expression {
        for (i in 0 until COLORS) {
            val e = colorValues[i] ?: break
            if (colorKeys[i] == argb) return e
        }
        val e = Expression.color(argb)
        colorKeys[colorNext] = argb
        colorValues[colorNext] = e
        colorNext = (colorNext + 1) % COLORS
        return e
    }

    private const val COLORS = 8

    /** #rrggbb as an opaque 0xAARRGGBB. */
    fun argb(hex: String): Int = TrailGradient.opaque(hex.removePrefix("#").toInt(16))

    /** What the layers show now, so [apply] changes only what differs; [forget] after a style load. */
    class Applied {
        var done = UNSET
        var ahead = UNSET
        val cell = IntArray(TrailPlan.SLOTS) { UNSET }
        val grey = DoubleArray(TrailPlan.SLOTS) { Double.NaN }
        val xray = DoubleArray(TrailPlan.SLOTS) { Double.NaN }

        fun forget() {
            done = UNSET
            ahead = UNSET
            cell.fill(UNSET)
            grey.fill(Double.NaN)
            xray.fill(Double.NaN)
        }
    }

    private const val UNSET = Int.MIN_VALUE

    private fun filter(json: JSONArray) = Expression.Converter.convert(json.toString())

    /**
     * Brings [style]'s layers to [plan] for [trail], the grey [grey] (0xAARRGGBB); the see-through
     * line in the car's cell in [ink] (0xRRGGBB, the route's one colour while navigating) or its own colours.
     */
    fun apply(style: Style, trail: RouteTrail, plan: TrailPlan, grey: Int, applied: Applied, ink: Int? = null) {
        // The style's own table first (the slot layers are added by Orbit): no native lookup per frame.
        fun line(id: String) = style.getLayer(id) as? LineLayer
        if (plan.done != applied.done) {
            for (l in LEVELS) line(done(l))?.setFilter(filter(doneFilter(l, plan.done)))
            applied.done = plan.done
        }
        if (plan.ahead != applied.ahead) {
            line(OrbitStyle.ROUTE_XRAY)?.setFilter(filter(OrbitStyle.xrayFilter(plan.ahead)))
            applied.ahead = plan.ahead
        }
        for (s in 0 until TrailPlan.SLOTS) {
            val c = plan.slotCell[s]
            val cell = trail.cells.getOrNull(c)
            val moved = c != applied.cell[s]
            if (moved) {
                for (l in LEVELS) line(slot(l, s))?.setFilter(filter(slotFilter(l, c)))
                line(xraySlot(s))?.setFilter(filter(xraySlotFilter(c)))
                applied.cell[s] = c
            }
            if (moved || plan.greyTo[s] != applied.grey[s]) {
                val g = PropertyFactory.lineGradient(gradient(TrailGradient.grey(cell, plan.greyTo[s], grey)))
                // A new cell: every level's layer (the old cell may show on another one until its filter does).
                if (moved) {
                    for (l in LEVELS) line(slot(l, s))?.setProperties(g)
                } else if (cell != null) {
                    line(slot(cell.level, s))?.setProperties(g)
                }
                applied.grey[s] = plan.greyTo[s]
            }
            if (moved || plan.xrayFrom[s] != applied.xray[s]) {
                if (moved || (cell != null && cell.level != RouteLevel.RAISED)) {
                    line(xraySlot(s))?.setProperties(PropertyFactory.lineGradient(gradient(TrailGradient.xray(cell, plan.xrayFrom[s], ink))))
                }
                applied.xray[s] = plan.xrayFrom[s]
            }
        }
    }
}
