package org.orbitmaps.app.map

import org.orbitmaps.app.geo.LngLat
import org.orbitmaps.app.lanes.Brunnels
import org.orbitmaps.app.nav.SpeedRun

/** Where a stretch of route is drawn: under the ground roads, with them, or over the bridges. */
enum class RouteLevel(val code: String) {
    /** In a tunnel (an underpass tagged as one): under the ground roads, dashed and see-through. */
    TUNNEL("t"),

    /** On the ground: over the ground roads, under every bridge, so a flyover's deck covers it. */
    GROUND("g"),

    /** On a bridge, or anywhere when the split is unknown: over every bridge deck, as the whole route used to be. */
    RAISED("b"),
}

/**
 * One stretch of route on one [level], from [start] to [end] metres along
 * the route line. [bridge]: really on a bridge (it casts a shadow); a
 * [RouteLevel.RAISED] run without it is the fallback for a route whose
 * bridges and tunnels are not known.
 */
data class LevelRun(val start: Double, val end: Double, val level: RouteLevel, val bridge: Boolean = false)

/**
 * The route line split by level, so the tilted drive map shows the route
 * passing under a flyover it does not take, riding over one it does, and
 * dipping into a tunnel (map/OrbitStyle draws each level in its own place
 * among the road layers).
 *
 * The split comes from the bridges and tunnels of the route's own edges
 * ([Brunnels], from the on-device `trace_attributes` call the lane counts
 * already make: no extra request, no pack rebuild). It is worked out once
 * per route, off the main thread for route options and trips
 * (nav/RoutePrep); nothing here runs per frame. A route without it (online,
 * walking and cycling, past Valhalla's trace limits, an answer that does not
 * match the line point for point) is one [RouteLevel.RAISED] run: drawn
 * over every road and bridge, exactly where the whole route was drawn
 * before, so it is never hidden.
 *
 * So that the route reads as one continuous line, as before levels, the
 * route source ([routeGeoJson]) holds:
 *
 *  - [WHOLE]: the whole line as one feature, drawn in one piece (casing,
 *    the speed colours as one line gradient over it, gloss), as the route
 *    always was: on the raised level when the levels are unknown (exactly
 *    the old drawing), else on the ground level. Left out when the route
 *    has a tunnel: the line over a tunnel must not be drawn over the roads
 *    that cross above it, and a gradient cannot skip a part of its line.
 *  - [STRETCH]: a stretch that draws itself on its level: every bridge
 *    (raised, over the decks, over the whole line's ground copy, with flat
 *    ends so no casing rim is drawn across the colour where it rejoins the
 *    ground), every tunnel (dashed, under the ground roads), and, only on a
 *    route with a tunnel (no [WHOLE]), each ground stretch.
 *  - [PIECE]: the colours of the ground and raised stretches, as short
 *    pieces of one colour each sampled from the same gradient ([colorStops])
 *    on a fixed grid along the route ([GRID_PARTS], about the resolution
 *    MapLibre gives a gradient) and merged where the colour does not change.
 *    A gradient follows the whole feature it is on, so a stretch cut out of
 *    the line cannot use the route's; its pieces sit on the same colours.
 *
 * Casings are never per piece: one per whole line or stretch.
 *
 * The ground and tunnel parts are also cut into short stretches for the
 * see-through line ([xrayGeoJson], a source of its own), each with its
 * colour and where it ends ([END]): a faint, thin copy of the route drawn
 * over the 3D buildings and the bridge decks (OrbitStyle's x-ray), so a
 * block or a flyover in front of the road never hides where to go. They
 * abut end to end with flat ends (never overlapping, so the faint line has
 * no darker joints). The map shows only the stretches still ahead
 * (MapController's setRouteAhead, a filter on [END] moved every 25 m of
 * driving; in its own source, so the move lays out only those stretches,
 * not the route). A route whose levels are unknown has none: it is drawn on
 * top anyway.
 *
 * Pure Kotlin, unit-tested.
 */
object RouteLevels {
    /** Feature properties: kind ([WHOLE], [STRETCH], [PIECE]), level code, on a real bridge, colour, end (whole metres). */
    const val KIND = "k"
    const val LEVEL = "l"
    const val BRIDGE = "b"
    const val COLOR = "c"
    const val END = "e"

    /** The whole line in one piece: casing, the line gradient, gloss, chevrons. */
    const val WHOLE = "w"

    /** A stretch drawn on its own level: casing, gloss, chevrons, shadow (bridges), the dashed tunnel line. */
    const val STRETCH = "s"

    /** A piece of one colour: the coloured line of a ground or raised [STRETCH]. */
    const val PIECE = "p"

    /** A run of one level in the driven part ([travelledGeoJson]). */
    const val RUN = "r"

    /** The see-through line is cut into at most this many stretches of the route... */
    const val XRAY_PARTS = 1500

    /** ...each at least this long, in metres (so it stops at most this far, plus 25 m, behind the car). */
    const val XRAY_MIN_M = 20.0

    /** The coloured pieces are sampled on a grid of this many parts of the route (MapLibre's gradient texture is 256 wide)... */
    const val GRID_PARTS = 256

    /** ...but no finer than this, in metres. */
    const val GRID_MIN_M = 20.0

    /** A stretch of ground this short between two bridges (or two tunnels) is drawn with them. */
    const val JOIN_GAP_M = 10.0

    private const val EMPTY = """{"type":"FeatureCollection","features":[]}"""

    /** The fallback: the whole line over every road and bridge (as before levels existed). */
    fun unknown(length: Double): List<LevelRun> = if (length > 0) listOf(LevelRun(0.0, length, RouteLevel.RAISED)) else emptyList()

    /** [runs] is the fallback ([unknown]): the bridges and tunnels are not known. */
    fun isUnknown(runs: List<LevelRun>): Boolean = runs.size == 1 && runs[0].level == RouteLevel.RAISED && !runs[0].bridge

    /**
     * The levels along a line with cumulative metres [cum], from the route's
     * [brunnels] (by geometry index). Unknown ([unknown]) when [brunnels] is
     * null, was read against another shape (its last index is not the
     * line's), or has an index out of order.
     */
    fun runs(brunnels: Brunnels?, cum: DoubleArray): List<LevelRun> {
        val length = cum.lastOrNull() ?: 0.0
        if (cum.size < 2 || length <= 0) return emptyList()
        if (brunnels == null || brunnels.lastIndex != cum.size - 1) return unknown(length)
        val out = ArrayList<LevelRun>()
        var at = 0.0
        for (b in brunnels.runs) {
            if (b.beginIndex !in cum.indices || b.endIndex !in cum.indices || b.endIndex < b.beginIndex) return unknown(length)
            val s = cum[b.beginIndex]
            val e = cum[b.endIndex]
            if (s < at - 1e-6) return unknown(length)
            if (e - s < 0.5) continue
            if (s > at) add(out, LevelRun(at, s, RouteLevel.GROUND))
            add(out, LevelRun(s, e, if (b.bridge) RouteLevel.RAISED else RouteLevel.TUNNEL, bridge = b.bridge))
            at = e
        }
        if (at < length) add(out, LevelRun(at, length, RouteLevel.GROUND))
        return joinGaps(out)
    }

    /** Appends [r], merged into the last run when they are on the same level. */
    private fun add(out: MutableList<LevelRun>, r: LevelRun) {
        val last = out.lastOrNull()
        if (last != null && last.level == r.level && last.bridge == r.bridge) out[out.size - 1] = last.copy(end = r.end) else out.add(r)
    }

    /** A short ground stretch between two runs of one other level becomes part of them (an abutment between two bridge edges). */
    private fun joinGaps(runs: List<LevelRun>): List<LevelRun> {
        if (runs.size < 3) return runs
        val out = ArrayList<LevelRun>()
        var i = 0
        while (i < runs.size) {
            val r = runs[i]
            val prev = out.lastOrNull()
            val next = runs.getOrNull(i + 1)
            if (prev != null && next != null && r.level == RouteLevel.GROUND && prev.level != RouteLevel.GROUND &&
                next.level == prev.level && next.bridge == prev.bridge && r.end - r.start < JOIN_GAP_M
            ) {
                out[out.size - 1] = prev.copy(end = next.end)
                i += 2
                continue
            }
            out.add(r)
            i++
        }
        return out
    }

    /** An alternative route's levels: its tunnels are drawn with the ground (an alternative is a plain grey line). */
    fun forAlternate(runs: List<LevelRun>): List<LevelRun> {
        val out = ArrayList<LevelRun>()
        for (r in runs) add(out, if (r.level == RouteLevel.TUNNEL) r.copy(level = RouteLevel.GROUND, bridge = false) else r)
        return out
    }

    // ---- Colour ------------------------------------------------------------

    /** One stop of the speed gradient: [t] (0…1 along the route) and its colour (0xAARRGGBB). */
    data class ColorStop(val t: Double, val argb: Long)

    /**
     * The route's speed gradient as stops along it: each run's colour from
     * its start to its middle, blending into the next run from there (as
     * the line gradient did). [length] is the runs' own length (Ferrostar's
     * metres).
     */
    fun colorStops(runs: List<SpeedRun>, length: Double): List<ColorStop> {
        if (runs.isEmpty() || length <= 0) return emptyList()
        val stops = ArrayList<ColorStop>()
        var last = -1.0
        for (r in runs) {
            val start = (r.start / length).coerceIn(0.0, 1.0)
            val mid = ((r.start + r.end) / 2 / length).coerceIn(0.0, 1.0)
            for (t in listOf(start, mid)) {
                if (t > last + 1e-6) {
                    stops.add(ColorStop(t, r.color))
                    last = t
                }
            }
        }
        return if (stops.size < 2) listOf(ColorStop(0.0, runs[0].color), ColorStop(1.0, runs[0].color)) else stops
    }

    /** The colour (0xRRGGBB) at [t] along the gradient [stops], blended linearly between two stops. */
    fun colorAt(stops: List<ColorStop>, t: Double): Int {
        if (stops.isEmpty()) return DEFAULT_RGB
        if (t <= stops.first().t) return rgb(stops.first().argb)
        if (t >= stops.last().t) return rgb(stops.last().argb)
        var lo = 0
        var hi = stops.size - 1
        while (hi - lo > 1) {
            val mid = (lo + hi) ushr 1
            if (stops[mid].t <= t) lo = mid else hi = mid
        }
        val a = stops[lo]
        val b = stops[hi]
        val f = if (b.t > a.t) (t - a.t) / (b.t - a.t) else 0.0
        fun ch(shift: Int): Int {
            val x = (a.argb shr shift and 0xFF).toInt()
            val y = (b.argb shr shift and 0xFF).toInt()
            return (x + (y - x) * f + 0.5).toInt().coerceIn(0, 255)
        }
        return (ch(16) shl 16) or (ch(8) shl 8) or ch(0)
    }

    /** The route blue, for a route without speed runs. */
    private const val DEFAULT_RGB = 0x3B82F6

    private fun rgb(argb: Long): Int = (argb and 0xFFFFFF).toInt()

    private fun hex(sb: StringBuilder, rgb: Int) {
        sb.append('#')
        val s = Integer.toHexString(rgb and 0xFFFFFF)
        for (k in s.length until 6) sb.append('0')
        sb.append(s)
    }

    // ---- GeoJSON -----------------------------------------------------------

    /**
     * A run that draws itself as a [STRETCH] in the route source: every
     * tunnel and bridge of a route whose levels are known, and its ground
     * runs when it has a tunnel (no [WHOLE] line to lie on).
     */
    private fun ownStretch(r: LevelRun, unknown: Boolean, tunnels: Boolean): Boolean =
        !unknown && (r.level != RouteLevel.GROUND || tunnels)

    /**
     * The selected route for the map's route source: the [WHOLE] line unless
     * the route has a tunnel (on the raised level when its levels are
     * unknown, else on the ground), the [STRETCH]es that draw themselves
     * (level, on a bridge, colour at the middle) and the coloured [PIECE]s
     * of the ground and raised ones. [color] gives the colour (0xRRGGBB) at
     * a distance along the line.
     */
    fun routeGeoJson(line: List<LngLat>, cum: DoubleArray, runs: List<LevelRun>, color: (Double) -> Int): String {
        if (line.size < 2 || runs.isEmpty()) return EMPTY
        val length = cum.last()
        val unknown = isUnknown(runs)
        val tunnels = runs.any { it.level == RouteLevel.TUNNEL }
        val sb = StringBuilder(128 + line.size * 50)
        sb.append("""{"type":"FeatureCollection","features":[""")
        var first = true
        fun sep() {
            if (!first) sb.append(',')
            first = false
        }
        if (!tunnels) {
            sep()
            val level = if (unknown) RouteLevel.RAISED else RouteLevel.GROUND
            feature(sb, line, cum, 0.0, length) { sb.append("\"$KIND\":\"$WHOLE\",\"$LEVEL\":\"").append(level.code).append('"') }
        }
        val step = maxOf(length / GRID_PARTS, GRID_MIN_M)
        for (r in runs) {
            if (!ownStretch(r, unknown, tunnels)) continue
            sep()
            feature(sb, line, cum, r.start, r.end) {
                sb.append("\"$KIND\":\"$STRETCH\",\"$LEVEL\":\"").append(r.level.code).append('"')
                if (r.bridge) sb.append(",\"$BRIDGE\":true")
                sb.append(",\"$COLOR\":\"")
                hex(sb, color((r.start + r.end) / 2))
                sb.append('"')
            }
            if (r.level == RouteLevel.TUNNEL) continue
            for ((a, b, c) in pieces(r.start, r.end, step, color)) {
                sep()
                feature(sb, line, cum, a, b) {
                    sb.append("\"$KIND\":\"$PIECE\",\"$LEVEL\":\"").append(r.level.code).append("\",\"$COLOR\":\"")
                    hex(sb, c)
                    sb.append('"')
                }
            }
        }
        sb.append("]}")
        return sb.toString()
    }

    /**
     * The see-through line's source: the ground and tunnel runs in short
     * stretches (at most [XRAY_PARTS], at least [XRAY_MIN_M] long), end to
     * end, each with its colour and where it ends ([END], whole metres up);
     * an empty collection when the levels are unknown (the route is on top
     * anyway) or the route is all raised.
     */
    fun xrayGeoJson(line: List<LngLat>, cum: DoubleArray, runs: List<LevelRun>, color: (Double) -> Int): String {
        if (line.size < 2 || runs.isEmpty() || isUnknown(runs)) return EMPTY
        val length = cum.last()
        val step = maxOf(length / XRAY_PARTS, XRAY_MIN_M)
        val sb = StringBuilder(64 + line.size * 30)
        sb.append("""{"type":"FeatureCollection","features":[""")
        var n = 0
        for (r in runs) {
            if (r.level == RouteLevel.RAISED) continue
            for ((a, b) in cells(r.start, r.end, step)) {
                if (n++ > 0) sb.append(',')
                feature(sb, line, cum, a, b) {
                    sb.append("\"$COLOR\":\"")
                    hex(sb, color((a + b) / 2))
                    sb.append("\",\"$END\":").append(Math.ceil(b).toLong())
                }
            }
        }
        sb.append("]}")
        return sb.toString()
    }

    /** [start]…[end] cut on the route's grid of [step] metres (as [pieces], unmerged): (from, to). */
    fun cells(start: Double, end: Double, step: Double): List<Pair<Double, Double>> {
        if (end - start <= 0 || step <= 0) return emptyList()
        val out = ArrayList<Pair<Double, Double>>()
        var a = start
        while (a < end - 1e-6) {
            val b = minOf(end, (Math.floor(a / step + 1e-9) + 1) * step)
            out.add(a to b)
            a = b
        }
        return out
    }

    /**
     * [start]…[end] cut on the route's grid (multiples of [step] from the
     * route's start), each cell coloured at its middle, neighbours of one
     * colour merged: (from, to, colour).
     */
    fun pieces(start: Double, end: Double, step: Double, color: (Double) -> Int): List<Triple<Double, Double, Int>> {
        if (end - start <= 0 || step <= 0) return emptyList()
        val out = ArrayList<Triple<Double, Double, Int>>()
        var a = start
        while (a < end - 1e-6) {
            val b = minOf(end, (Math.floor(a / step + 1e-9) + 1) * step)
            val c = color((a + b) / 2)
            val last = out.lastOrNull()
            if (last != null && last.third == c) out[out.size - 1] = Triple(last.first, b, c) else out.add(Triple(a, b, c))
            a = b
        }
        return out
    }

    /**
     * An alternative route as features, comma-separated for a collection
     * (empty for a line without length): the [WHOLE] line (raised when its
     * levels are unknown, else on the ground; its tunnels are drawn with
     * the ground, [forAlternate]) and a raised [STRETCH] per bridge.
     */
    fun alternateFeatures(line: List<LngLat>, cum: DoubleArray, runs: List<LevelRun>): String {
        if (line.size < 2 || runs.isEmpty()) return ""
        val unknown = isUnknown(runs)
        val sb = StringBuilder(64 + line.size * 26)
        val level = if (unknown) RouteLevel.RAISED else RouteLevel.GROUND
        feature(sb, line, cum, 0.0, cum.last()) { sb.append("\"$KIND\":\"$WHOLE\",\"$LEVEL\":\"").append(level.code).append('"') }
        if (!unknown) {
            for (r in forAlternate(runs)) {
                if (r.level != RouteLevel.RAISED) continue
                sb.append(',')
                feature(sb, line, cum, r.start, r.end) { sb.append("\"$KIND\":\"$STRETCH\",\"$LEVEL\":\"").append(r.level.code).append('"') }
            }
        }
        return sb.toString()
    }

    /**
     * The part of the route driven so far (to [travelled] metres along the
     * line), cut by level so each part greys out the route on its own level;
     * an empty collection before the first half metre.
     */
    fun travelledGeoJson(line: List<LngLat>, cum: DoubleArray, runs: List<LevelRun>, travelled: Double): String {
        if (line.size < 2 || travelled <= 0.5) return EMPTY
        val to = travelled.coerceAtMost(cum.last())
        val sb = StringBuilder(64 + line.size * 26)
        sb.append("""{"type":"FeatureCollection","features":[""")
        var n = 0
        for (r in runs) {
            if (r.start >= to) break
            val end = minOf(r.end, to)
            if (end - r.start < 0.01) continue
            if (n++ > 0) sb.append(',')
            feature(sb, line, cum, r.start, end) { sb.append("\"$KIND\":\"$RUN\",\"$LEVEL\":\"").append(r.level.code).append('"') }
        }
        sb.append("]}")
        return sb.toString()
    }

    /** One LineString feature: the line from [a] to [b] metres along it, with the properties [props] writes. */
    private inline fun feature(sb: StringBuilder, line: List<LngLat>, cum: DoubleArray, a: Double, b: Double, props: () -> Unit) {
        sb.append("""{"type":"Feature","properties":{""")
        props()
        sb.append("""},"geometry":{"type":"LineString","coordinates":[""")
        val pts = clip(line, cum, a, b)
        for ((i, p) in pts.withIndex()) {
            if (i > 0) sb.append(',')
            GeoJsonText.coord(sb, p)
        }
        sb.append("]}}")
    }

    /** The line from [a] to [b] metres along it (at least two points; the ends interpolated). */
    fun clip(line: List<LngLat>, cum: DoubleArray, a: Double, b: Double): List<LngLat> {
        val from = a.coerceIn(0.0, cum.last())
        val to = b.coerceIn(from, cum.last())
        val out = ArrayList<LngLat>()
        out.add(at(line, cum, from))
        var i = firstAfter(cum, from)
        while (i < line.size && cum[i] < to) {
            out.add(line[i])
            i++
        }
        out.add(at(line, cum, to))
        return out
    }

    /** The first index whose distance is past [d]. */
    private fun firstAfter(cum: DoubleArray, d: Double): Int {
        var lo = 0
        var hi = cum.size
        while (lo < hi) {
            val mid = (lo + hi) ushr 1
            if (cum[mid] <= d) lo = mid + 1 else hi = mid
        }
        return lo
    }

    /** The point [d] metres along the line (linear between its points). */
    private fun at(line: List<LngLat>, cum: DoubleArray, d: Double): LngLat {
        val i = (firstAfter(cum, d) - 1).coerceIn(0, line.size - 2)
        val seg = cum[i + 1] - cum[i]
        val f = if (seg > 0) ((d - cum[i]) / seg).coerceIn(0.0, 1.0) else 0.0
        val p = line[i]
        val q = line[i + 1]
        return LngLat(p.lon + (q.lon - p.lon) * f, p.lat + (q.lat - p.lat) * f)
    }
}
