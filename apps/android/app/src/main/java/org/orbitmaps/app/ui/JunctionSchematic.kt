package org.orbitmaps.app.ui

import org.orbitmaps.app.geo.LngLat
import org.orbitmaps.app.geo.bearing
import org.orbitmaps.app.geo.pointAlong
import org.orbitmaps.app.nav.Maneuver
import org.orbitmaps.guidance.Point
import org.orbitmaps.guidance.junction.PathRole
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin
import org.orbitmaps.app.guidance.JunctionView as CoreJunction

/** A screen-space point in metres around the junction: +x right, +y down, the maneuver at (0, 0). */
data class SPoint(val x: Float, val y: Float)

/**
 * A junction drawn as a small schematic: the road you arrive on (from the
 * bottom, driving up), the way out and, when known, the junction's other
 * roads ([branches], drawn neutral), in metres around the maneuver point (or
 * any unit: only proportions matter). [extent] is the half-size of a square
 * that holds the route, for scaling.
 *
 * [JunctionSchematic.from] builds one from the route geometry, with the
 * junction's other roads as straight stubs when their headings are known.
 * [JunctionSchematic.fromCore] maps guidance-core's richer
 * schematic (every road at the junction, unit box, junction at its `center`)
 * onto this by subtracting the center from each point, with an extent of 0.5.
 *
 * @property branchesInferred the branches are not from map data but placed
 *   where such a junction usually has them: draw them fainter still.
 */
data class Schematic(
    val approach: List<SPoint>,
    val exit: List<SPoint>,
    val extent: Float,
    val branches: List<List<SPoint>> = emptyList(),
    val branchesInferred: Boolean = false,
)

/**
 * Builds a junction schematic from the route geometry the app already has.
 * It is heading-up (the approach points up the card), like the turn arrow
 * on the turn card, so it reads the same in left- and right-hand traffic.
 */
object JunctionSchematic {
    const val BEFORE_M = 90.0
    const val AFTER_M = 110.0
    /**
     * A sharp bend of the road this close before the maneuver (nav/RouteBends) is drawn too: the
     * route's path then starts [BEND_LEAD_M] before the bend, so the picture shows the bend and
     * then the turn. Farther out it would shrink the junction too much to read.
     */
    const val BEND_WINDOW_M = 220.0
    const val BEND_LEAD_M = 30.0

    /** How far before the maneuver the route's path starts, with a bend [bendBeforeM] metres before it (null: none). */
    fun beforeFor(bendBeforeM: Double?): Double =
        if (bendBeforeM == null || bendBeforeM > BEND_WINDOW_M) BEFORE_M else maxOf(BEFORE_M, bendBeforeM + BEND_LEAD_M)

    /**
     * The schematic data is built this close to the maneuver. Matches the enlargement's maximum
     * lead ([Enlargement.ENLARGE_MAX_M]) so that on a fast road the picture has data ready by the
     * time its speed-scaled window opens; the panel itself still only shows within that window
     * ([Enlargement.leadFor]), so slow roads are unchanged.
     */
    const val SHOW_WITHIN_M = 1000.0

    /** Maneuvers where a picture helps more than the arrow alone. */
    fun isComplex(m: Maneuver, thenFollowsClosely: Boolean): Boolean {
        if (thenFollowsClosely) return true
        val t = m.type
        val mod = m.modifier.orEmpty()
        return t == "fork" || t == "off ramp" || t == "on ramp" || t == "merge" ||
            t == "roundabout" || t == "rotary" || t == "roundabout turn" ||
            mod.startsWith("sharp") || mod == "uturn"
    }

    fun shouldShow(m: Maneuver, distanceToManeuver: Double, thenFollowsClosely: Boolean): Boolean =
        distanceToManeuver in 5.0..SHOW_WITHIN_M && m.type != "arrive" && m.type != "depart" && isComplex(m, thenFollowsClosely)

    /** Where the junction card's picture comes from. */
    enum class Source {
        /** guidance-core's schematic: the route through the junction plus its other roads. */
        CORE,
        /** The route's own path through the junction, from the route geometry ([from]), with the other roads beside it. */
        ROUTE,
    }

    /**
     * Which drawing the junction card uses for the next maneuver, or null
     * for no card. A guidance-core schematic ([hasCore]: the HUD carries one
     * for this fork or exit) wins, in the same distance window as the
     * route-path drawing; the route-path drawing is the fallback for the
     * other complex maneuvers. Not where [noOtherRoad] (the map data says no
     * other road a car can take meets the route there): that card would only
     * repeat the route's own turn. A roundabout keeps its card, as its
     * picture is the way round to the exit. None on foot or by bike
     * ([motorised] false): a close-up of a road junction is for drivers at
     * speed, and on a footpath it shows a crossing as a motorway exit.
     */
    fun source(
        m: Maneuver,
        distanceToManeuver: Double,
        thenFollowsClosely: Boolean,
        hasCore: Boolean,
        motorised: Boolean = true,
        noOtherRoad: Boolean = false,
    ): Source? = when {
        !motorised -> null
        hasCore && distanceToManeuver in 5.0..SHOW_WITHIN_M -> Source.CORE
        noOtherRoad && !isRoundabout(m) -> null
        shouldShow(m, distanceToManeuver, thenFollowsClosely) -> Source.ROUTE
        else -> null
    }

    private fun isRoundabout(m: Maneuver): Boolean = m.type == "roundabout" || m.type == "rotary" || m.type == "roundabout turn"

    /**
     * What the map data says about the junction for the route-path drawing:
     * the compass headings of its other roads ([CoreJunction.branchHeadings])
     * and whether it has none a car can take ([source]'s `noOtherRoad`).
     * Nothing known (no view, a fork or exit, a route without the on-device
     * trace): no roads and not `noOtherRoad`, so the card shows as it always has.
     */
    fun branchesFor(view: CoreJunction?): Pair<List<Double>, Boolean> {
        if (view == null || view.split || view.branchesInferred) return emptyList<Double>() to false
        return view.branchHeadings to view.branchHeadings.isEmpty()
    }

    /**
     * guidance-core's schematic in card coordinates: the unit box (x right,
     * y down, heading-up, approach from the bottom) moved so the junction is
     * at (0, 0). Route paths become [Schematic.approach] and [Schematic.exit];
     * the other roads become [Schematic.branches]. Null when it has no route
     * path to draw.
     */
    fun fromCore(view: CoreJunction): Schematic? {
        val s = view.schematic
        val approach = s.paths.firstOrNull { it.role == PathRole.APPROACH } ?: return null
        val exit = s.paths.firstOrNull { it.role == PathRole.ROUTE_EXIT } ?: return null
        if (approach.points.size < 2 || exit.points.size < 2) return null
        fun local(points: List<Point>) = points.map { SPoint((it.x - s.center.x).toFloat(), (it.y - s.center.y).toFloat()) }
        return Schematic(
            approach = local(approach.points),
            exit = local(exit.points),
            extent = CORE_EXTENT,
            branches = s.branches.filter { it.points.size >= 2 }.map { local(it.points) },
            branchesInferred = view.branchesInferred,
        )
    }

    /** Half-size of guidance-core's unit box: the schematic keeps its true scale (150 m around the junction). */
    private const val CORE_EXTENT = 0.5f

    /**
     * Schematic of the route around [at] m along [line] (cumulative distances
     * [cum]), from [before] metres before it ([beforeFor]); null when the route
     * is too short there to draw anything. [branchHeadings] are the compass
     * headings of the junction's other roads (map data), drawn as straight
     * stubs from the junction at their real angles to the approach.
     */
    fun from(line: List<LngLat>, cum: DoubleArray, at: Double, before: Double = BEFORE_M, branchHeadings: List<Double> = emptyList()): Schematic? {
        if (line.size < 2 || cum.isEmpty()) return null
        val total = cum.last()
        val center = at.coerceIn(0.0, total)
        val from = (center - before).coerceAtLeast(0.0)
        val to = (center + AFTER_M).coerceAtMost(total)
        if (center - from < 10 || to - center < 10) return null
        val origin = pointAlong(line, cum, center).first
        // Direction of travel just before the junction (last 25 m).
        val back = pointAlong(line, cum, (center - 25).coerceAtLeast(from)).first
        val heading = if (back == origin) pointAlong(line, cum, center).second else bearing(back, origin)
        val th = Math.toRadians(heading)
        val kx = 111_320.0 * cos(Math.toRadians(origin.lat))
        val ky = 110_540.0
        fun project(p: LngLat): SPoint {
            val x = (p.lon - origin.lon) * kx // east
            val y = (p.lat - origin.lat) * ky // north
            // Rotate so the heading points north, then north is screen-up.
            val xr = x * cos(th) - y * sin(th)
            val yr = x * sin(th) + y * cos(th)
            return SPoint(xr.toFloat(), (-yr).toFloat())
        }
        val approach = slice(line, cum, from, center).map(::project)
        val exit = slice(line, cum, center, to).map(::project)
        val extent = (approach + exit).maxOf { max(kotlin.math.abs(it.x), kotlin.math.abs(it.y)) }.coerceAtLeast(20f)
        // Heading-up like the route: a road at the approach's own heading points straight up the card.
        val reach = extent * BRANCH_REACH
        val branches = branchHeadings.mapNotNull { h ->
            val rel = Math.toRadians(h - heading)
            // One leaving back the way the car came is the road it arrives on (or its other carriageway).
            if (kotlin.math.abs(Math.toDegrees(kotlin.math.atan2(sin(rel), cos(rel)))) > 180 - BACK_DEG) return@mapNotNull null
            listOf(SPoint(0f, 0f), SPoint((reach * sin(rel)).toFloat(), (-reach * cos(rel)).toFloat()))
        }
        return Schematic(approach, exit, extent, branches, branchesInferred = false)
    }

    /** How far a road stub reaches, as a share of the drawing's half-size. */
    private const val BRANCH_REACH = 0.9f

    /** A road leaving within this many degrees of straight back is not drawn. */
    private const val BACK_DEG = 8.0

    /**
     * The distance window of the prominent junction enlargement (the big
     * picture under the turn card, [JunctionPicture]). The schematic itself is carried for
     * the whole [SHOW_WITHIN_M] window, but the enlargement is held back to
     * [ENLARGE_WITHIN_M] so it is the final-approach view, and it is let go
     * once the car is within [PASSED_M] of the maneuver — the junction is then
     * effectively behind the car, so the panel dismisses. Pure, so the window
     * is unit-tested apart from Compose.
     */
    object Enlargement {
        /**
         * The floor lead: how far out the enlargement appears on a slow road, or when the
         * road's speed is unknown. On faster roads the lead grows with speed ([leadFor]) so
         * the picture is always on screen well before the turn, never popping up right at it.
         */
        const val ENLARGE_WITHIN_M = 350.0

        /** The cap: the enlargement never appears earlier than this, however fast the road. */
        const val ENLARGE_MAX_M = 1000.0

        /**
         * The lead time: the enlargement aims to be on screen this many seconds before the
         * maneuver. At road speed that sets the lead distance ([leadFor]), clamped to
         * [ENLARGE_WITHIN_M]..[ENLARGE_MAX_M]. ~18 s is roughly the voice "prepare" cue's lead.
         */
        const val LEAD_SECONDS = 18.0

        /** Gone once this close: the junction is passed, so the panel comes down. */
        const val PASSED_M = 12.0

        /**
         * Lead distance for a road where the car is travelling at [speedMps] (metres per second):
         * [LEAD_SECONDS] of travel, clamped to [ENLARGE_WITHIN_M]..[ENLARGE_MAX_M]. Null or
         * non-positive speed (unknown) falls back to the floor so behaviour never regresses.
         */
        fun leadFor(speedMps: Double?): Double =
            if (speedMps == null || speedMps <= 0.0) ENLARGE_WITHIN_M
            else (speedMps * LEAD_SECONDS).coerceIn(ENLARGE_WITHIN_M, ENLARGE_MAX_M)

        /**
         * Whether the enlargement should be on screen at [distanceToManeuverM] from the maneuver,
         * given a [leadM] lead distance (default the floor, [ENLARGE_WITHIN_M]).
         */
        fun visible(distanceToManeuverM: Double, leadM: Double = ENLARGE_WITHIN_M): Boolean =
            distanceToManeuverM in PASSED_M..leadM
    }

    /** The part of the polyline between two distances, with interpolated ends. */
    fun slice(line: List<LngLat>, cum: DoubleArray, from: Double, to: Double): List<LngLat> {
        val out = ArrayList<LngLat>()
        out.add(pointAlong(line, cum, from).first)
        for (i in line.indices) if (cum[i] > from && cum[i] < to) out.add(line[i])
        out.add(pointAlong(line, cum, to).first)
        return out
    }
}
