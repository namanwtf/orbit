package org.orbitmaps.app.map

import org.maplibre.android.maps.Style
import org.maplibre.android.style.expressions.Expression
import org.maplibre.android.style.layers.FillExtrusionLayer
import org.maplibre.android.style.layers.Property
import org.maplibre.android.style.layers.PropertyFactory
import org.maplibre.android.style.sources.GeoJsonSource
import org.orbitmaps.app.geo.LngLat
import java.util.Locale
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.roundToLong

/**
 * The route on a flyover's deck, at the deck's height. MapLibre draws every line on the ground,
 * so on the tilted drive map the route over a raised deck ([Buildings.DECK]) used to be drawn
 * where the road is on the ground: below the deck's top on screen, sliding off its side as the
 * deck rose. The ribbon is the route there as a thin slab (a fill-extrusion, [LAYER]) laid on
 * the deck's top, in the route's colour, and the follow car rides on it (MapController's follow
 * moves lift the car by [heightAt]).
 *
 * The heights come from the decks themselves, never from a guess: when the car comes within
 * [LOOK_AHEAD_M] of a bridge on its route ([Tracker]), MapController reads the decks of the
 * tiles already loaded there (the deck layer's source, its flyover_deck features) and
 * [match] walks the bridge in [STEP_M] cells, each taking the top ([DeckHeight.topM]: class,
 * level, ramp) of the deck it lies on. A bridge without a deck (a short or minor bridge, an
 * older map without decks) gets no ribbon and keeps the flat raised route, as before. A
 * lookup that finds nothing is tried again every [RETRY_M] of travel (the tiles may still be
 * loading), at most [MAX_TRIES] times.
 *
 * The ribbon's heights ([DeckHeight.ribbonByZoom]) are the deck's own expression with the same
 * stops, so it lies on the deck's top at every zoom. Where it lies, the flat raised route of
 * that bridge (its casing, colours, gloss, speed band and chevrons) is drawn faint ([DIMMED],
 * from zoom 15, where the deck stands up): still there, as the see-through route is, never
 * doubled up with the ribbon ([dimmedOpacity]).
 *
 * Everything follows the 3D buildings: hidden with them (the setting off, battery saver) and
 * no lookups then. Nothing runs per frame: a lookup at most once per fix while one is due, the
 * ribbon's data sent once per bridge found. Geometry and matching are pure Kotlin, unit-tested.
 */
object RouteRibbon {
    const val LAYER = "orbit-route-ribbon"
    const val SOURCE = LAYER

    /** A piece's deck top in metres at true scale (DeckHeight.topM). */
    const val HEIGHT = "h"

    /** Half the ribbon's width (metres): a lane and a half, inside any deck it lies on. */
    const val HALF_WIDTH_M = 3.25

    /** The bridge is matched to the decks in cells this long: short, so the ribbon hugs a deck's finely
     *  stepped ramp instead of a coarse slab floating over it. */
    const val STEP_M = 2.0

    /** A gap this long or shorter between two deck cells (the joint of two deck ways) is bridged. */
    const val GAP_M = 15.0

    /** A bridge is looked up once the car is this close to its start. */
    const val LOOK_AHEAD_M = 1200.0

    /** A lookup that found no deck is tried again after this much travel… */
    const val RETRY_M = 150.0

    /** …at most this many times in all. */
    const val MAX_TRIES = 6

    /** Bridges shorter than this get no ribbon (the decks start at 30 m: shorter are culverts). */
    const val MIN_RUN_M = 30.0

    /** The flat raised route under a ribbon is drawn at this share of its opacity. */
    const val DIMMED = 0.35

    /** From flat to faint over these zooms, as the deck stands up ([DeckHeight.ZOOM_SCALE]). */
    const val DIM_FROM_ZOOM = 14.5
    const val DIM_TO_ZOOM = 15.5

    /** The ribbon's opacity: nearly solid, a touch of the deck through it. */
    const val OPACITY = 0.95f

    /** A stretch of the route on a deck: from [start] to [end] metres along the route line, the deck's top [topM] at true scale. */
    data class Piece(val start: Double, val end: Double, val topM: Double)

    /** A deck polygon from the tiles: its rings as lon, lat pairs (outer first, then holes), its top, and its class and level. */
    class Deck(val rings: List<DoubleArray>, val topM: Double, val key: String) {
        val west: Double
        val east: Double
        val south: Double
        val north: Double

        init {
            var w = Double.MAX_VALUE
            var e = -Double.MAX_VALUE
            var s = Double.MAX_VALUE
            var n = -Double.MAX_VALUE
            for (r in rings) {
                var i = 0
                while (i + 1 < r.size) {
                    w = minOf(w, r[i]); e = maxOf(e, r[i]); s = minOf(s, r[i + 1]); n = maxOf(n, r[i + 1])
                    i += 2
                }
            }
            west = w; east = e; south = s; north = n
        }

        /** The point is inside (even-odd over the rings, so a hole is outside). */
        fun contains(lon: Double, lat: Double): Boolean {
            if (lon < west || lon > east || lat < south || lat > north) return false
            var inside = false
            for (r in rings) {
                val n = r.size / 2
                var j = n - 1
                for (i in 0 until n) {
                    val xi = r[2 * i]; val yi = r[2 * i + 1]
                    val xj = r[2 * j]; val yj = r[2 * j + 1]
                    if ((yi > lat) != (yj > lat) && lon < (xj - xi) * (lat - yi) / (yj - yi) + xi) inside = !inside
                    j = i
                }
            }
            return inside
        }
    }

    /**
     * The deck pieces along the route from [start] to [end] metres: each [STEP_M] cell takes the
     * top of the deck under its middle. Where decks overlap (a deck above or below this one) the
     * cell keeps to the class and level the bridge lies on most ("its" deck), else to the top
     * nearest the cell before. Gaps of up to [GAP_M] between deck cells take the lower side's
     * top; cells off every deck are left out. Neighbours of one top are merged.
     */
    fun match(line: List<LngLat>, cum: DoubleArray, start: Double, end: Double, decks: List<Deck>): List<Piece> {
        if (line.size < 2 || end - start < STEP_M / 2 || decks.isEmpty()) return emptyList()
        val n = maxOf(1, Math.round((end - start) / STEP_M).toInt())
        val step = (end - start) / n
        val hits = Array(n) { k ->
            val p = RouteLevels.clip(line, cum, start + (k + 0.5) * step, start + (k + 0.5) * step).first()
            decks.filter { it.contains(p.lon, p.lat) }
        }
        val own = hits.flatMap { h -> h.map { it.key }.distinct() }.groupingBy { it }.eachCount().maxByOrNull { it.value }?.key
            ?: return emptyList()
        val tops = DoubleArray(n) { Double.NaN }
        var prev = Double.NaN
        for (k in 0 until n) {
            val h = hits[k]
            if (h.isEmpty()) continue
            val mine = h.filter { it.key == own }
            val pick = (mine.ifEmpty { h }).minByOrNull { if (prev.isNaN()) -it.topM else abs(it.topM - prev) }!!
            tops[k] = pick.topM
            prev = pick.topM
        }
        // Bridge short gaps between deck cells (a joint between two deck ways).
        val maxGap = (GAP_M / step + 1e-9).toInt()
        var k = 0
        while (k < n) {
            if (!tops[k].isNaN()) { k++; continue }
            var e = k
            while (e < n && tops[e].isNaN()) e++
            if (k > 0 && e < n && e - k <= maxGap) {
                val fill = minOf(tops[k - 1], tops[e])
                for (i in k until e) tops[i] = fill
            }
            k = e
        }
        val out = ArrayList<Piece>()
        for (i in 0 until n) {
            val t = tops[i]
            if (t.isNaN() || t <= 0) continue
            val a = start + i * step
            val b = if (i == n - 1) end else start + (i + 1) * step
            val last = out.lastOrNull()
            if (last != null && abs(last.end - a) < 1e-6 && last.topM == t) out[out.size - 1] = last.copy(end = b) else out.add(Piece(a, b, t))
        }
        return out
    }

    /** The deck top (metres at true scale) under the route at [d] metres along it, 0 off every piece. [pieces] sorted by start. */
    fun heightAt(pieces: List<Piece>, d: Double): Double {
        if (d.isNaN()) return 0.0
        var lo = 0
        var hi = pieces.size - 1
        while (lo <= hi) {
            val mid = (lo + hi) ushr 1
            val p = pieces[mid]
            when {
                d < p.start -> hi = mid - 1
                d >= p.end -> lo = mid + 1
                else -> return p.topM
            }
        }
        return 0.0
    }

    /**
     * The deck top under the car at [d] for its lift ([heightAt]), eased over the steps of a ramp:
     * within half the shorter neighbour (at most [STEP_M] / 2… of a ramp's step) of where two
     * abutting pieces meet, it goes linearly from one top to the other, so the car climbs a ramp
     * instead of jumping up its steps. Off the ends it is 0, as [heightAt].
     */
    fun liftAt(pieces: List<Piece>, d: Double): Double {
        if (d.isNaN() || pieces.isEmpty()) return 0.0
        var lo = 0
        var hi = pieces.size - 1
        var at = -1
        while (lo <= hi) {
            val mid = (lo + hi) ushr 1
            val p = pieces[mid]
            when {
                d < p.start -> hi = mid - 1
                d >= p.end -> lo = mid + 1
                else -> { at = mid; break }
            }
        }
        if (at < 0) return 0.0
        val p = pieces[at]
        fun blend(a: Piece, b: Piece): Double? {
            if (abs(a.end - b.start) > 1e-6) return null
            val w = minOf(a.end - a.start, b.end - b.start, RAMP_STEP_M) / 2
            val x = d - (a.end - w)
            if (x < 0 || x > 2 * w) return null
            return a.topM + (b.topM - a.topM) * x / (2 * w)
        }
        pieces.getOrNull(at - 1)?.let { prev -> blend(prev, p)?.let { return it } }
        pieces.getOrNull(at + 1)?.let { next -> blend(p, next)?.let { return it } }
        return p.topM
    }

    /** A deck's ramp steps are this long (infra/scripts/flyover_decks.py RAMP_STEP_M). */
    const val RAMP_STEP_M = 1.0

    // ---- Geometry ----------------------------------------------------------------------------

    private const val M_PER_DEG = 111_320.0

    /** A ring round the route from [a] to [b] metres along it, [half] metres to each side (mitred joins), closed. */
    fun ring(line: List<LngLat>, cum: DoubleArray, a: Double, b: Double, half: Double = HALF_WIDTH_M): List<LngLat> {
        val raw = RouteLevels.clip(line, cum, a, b)
        val pts = ArrayList<LngLat>(raw.size)
        for (p in raw) if (pts.isEmpty() || pts.last() != p) pts.add(p)
        if (pts.size < 2) return emptyList()
        val lat0 = pts[0].lat
        val kx = M_PER_DEG * cos(lat0 * PI / 180)
        val xs = DoubleArray(pts.size) { (pts[it].lon - pts[0].lon) * kx }
        val ys = DoubleArray(pts.size) { (pts[it].lat - lat0) * M_PER_DEG }
        // Unit left normals of the segments, then mitred at the joins (at most twice as long).
        val segs = ArrayList<DoubleArray>()
        for (i in 0 until pts.size - 1) {
            val dx = xs[i + 1] - xs[i]
            val dy = ys[i + 1] - ys[i]
            val l = hypot(dx, dy)
            segs.add(if (l < 1e-9) segs.lastOrNull() ?: doubleArrayOf(0.0, 1.0) else doubleArrayOf(-dy / l, dx / l))
        }
        val norms = ArrayList<DoubleArray>(pts.size)
        norms.add(segs.first())
        for (i in 1 until segs.size) {
            val s0 = segs[i - 1]
            val s1 = segs[i]
            var mx = s0[0] + s1[0]
            var my = s0[1] + s1[1]
            val ml = hypot(mx, my)
            if (ml < 1e-9) { norms.add(s1); continue }
            mx /= ml; my /= ml
            val k = 1.0 / maxOf(mx * s1[0] + my * s1[1], 0.5)
            norms.add(doubleArrayOf(mx * k, my * k))
        }
        norms.add(segs.last())
        fun at(i: Int, side: Double) = LngLat(
            pts[0].lon + (xs[i] + side * norms[i][0] * half) / kx,
            lat0 + (ys[i] + side * norms[i][1] * half) / M_PER_DEG,
        )
        val out = ArrayList<LngLat>(pts.size * 2 + 1)
        for (i in pts.indices) out.add(at(i, 1.0))
        for (i in pts.indices.reversed()) out.add(at(i, -1.0))
        out.add(out[0])
        return out
    }

    /** The ribbon's source: one polygon per piece with its deck top ([HEIGHT]). */
    fun geoJson(line: List<LngLat>, cum: DoubleArray, pieces: List<Piece>): String {
        val sb = StringBuilder(64 + pieces.size * 400)
        sb.append("""{"type":"FeatureCollection","features":[""")
        var first = true
        for (p in pieces) {
            val r = ring(line, cum, p.start, p.end)
            if (r.size < 4) continue
            if (!first) sb.append(',')
            first = false
            sb.append("""{"type":"Feature","properties":{"$HEIGHT":""").append(DeckHeight.num(round2(p.topM)))
            sb.append("""},"geometry":{"type":"Polygon","coordinates":[[""")
            for ((i, q) in r.withIndex()) {
                if (i > 0) sb.append(',')
                sb.append(String.format(Locale.ROOT, "[%.7f,%.7f]", q.lon, q.lat))
            }
            sb.append("]]}}")
        }
        sb.append("]}")
        return sb.toString()
    }

    private fun round2(d: Double) = Math.round(d * 100) / 100.0

    // ---- Which bridges, and when ---------------------------------------------------------------

    /** A bridge's id in the route source (RouteLevels.RUN): its start, in whole metres. */
    fun runId(r: LevelRun): Long = r.start.roundToLong()

    /**
     * The bridges of one route and their ribbon: which are due a lookup as the car goes on
     * ([due]), what each found ([found]). Pure.
     */
    class Tracker(runs: List<LevelRun>) {
        val bridges: List<LevelRun> = runs.filter { it.bridge && it.level == RouteLevel.RAISED && it.end - it.start >= MIN_RUN_M }
        private val pieces = arrayOfNulls<List<Piece>>(bridges.size)
        private val lastTry = DoubleArray(bridges.size) { Double.NaN }
        private val tries = IntArray(bridges.size)

        /** Every piece found so far, by start. */
        var all: List<Piece> = emptyList()
            private set

        /** The ids ([runId]) of the bridges with a ribbon. */
        var ids: List<Long> = emptyList()
            private set

        /** The bridges to look up with the car [along] metres along the route: near, not yet found, not just tried. */
        fun due(along: Double): List<Int> {
            if (along.isNaN()) return emptyList()
            val out = ArrayList<Int>()
            for ((i, r) in bridges.withIndex()) {
                if (pieces[i] != null || tries[i] >= MAX_TRIES) continue
                if (along < r.start - LOOK_AHEAD_M || along > r.end) continue
                val t = lastTry[i]
                if (!t.isNaN() && abs(along - t) < RETRY_M) continue
                out.add(i)
            }
            return out
        }

        /** Bridge [i] looked up with the car at [along]: [found] its pieces (empty: no deck there yet). True when the ribbon changed. */
        fun found(i: Int, along: Double, found: List<Piece>): Boolean {
            tries[i]++
            lastTry[i] = along
            if (found.isEmpty()) return false
            pieces[i] = found
            all = pieces.filterNotNull().flatten().sortedBy { it.start }
            ids = bridges.indices.filter { pieces[it] != null }.map { runId(bridges[it]) }
            return true
        }
    }

    // ---- The layer -------------------------------------------------------------------------------

    /**
     * The flat raised route's opacity on the bridges with a ribbon ([ids]): [base] up to
     * [DIM_FROM_ZOOM], [DIMMED] of it from [DIM_TO_ZOOM] where the deck stands up; [base] alone
     * without ribbons.
     */
    fun dimmedOpacity(base: Double, ids: List<Long>): String {
        val b = DeckHeight.num(base)
        if (ids.isEmpty()) return b
        val dim = DeckHeight.num(Math.round(base * DIMMED * 1000) / 1000.0)
        val labels = ids.distinct().sorted().joinToString(",")
        return """["interpolate",["linear"],["zoom"],${DeckHeight.num(DIM_FROM_ZOOM)},$b,${DeckHeight.num(DIM_TO_ZOOM)},""" +
            """["match",["get","${RouteLevels.RUN}"],[$labels],$dim,$b]]"""
    }

    /** The ribbon's height and base by zoom (the deck's own stops, [DeckHeight.ribbonByZoom]). */
    fun heightExpression(): String = DeckHeight.ribbonByZoom("""["get","$HEIGHT"]""", DeckHeight.RIBBON_TOP_M)
    fun baseExpression(): String = DeckHeight.ribbonByZoom("""["get","$HEIGHT"]""", DeckHeight.RIBBON_BASE_M)

    /** Adds the ribbon's source and layer to a freshly loaded [style], hidden (MapController shows it with the 3D buildings). */
    fun install(style: Style, added: MutableList<String>) {
        if (style.getSource(SOURCE) == null) style.addSource(GeoJsonSource(SOURCE, RouteExtras.EMPTY)).also { added += "source $SOURCE" }
        if (style.getLayer(LAYER) != null) return
        val layer = FillExtrusionLayer(LAYER, SOURCE).withProperties(
            PropertyFactory.fillExtrusionColor(RouteInk.DAY or 0xFF000000.toInt()),
            PropertyFactory.fillExtrusionHeight(Expression.Converter.convert(heightExpression())),
            PropertyFactory.fillExtrusionBase(Expression.Converter.convert(baseExpression())),
            PropertyFactory.fillExtrusionOpacity(OPACITY),
            PropertyFactory.fillExtrusionVerticalGradient(false),
            PropertyFactory.visibility(Property.NONE),
        ).apply { minZoom = DeckHeight.MIN_ZOOM.toFloat() }
        // With the decks and the 3D buildings, just over them; under the route's raised level and the labels.
        when {
            style.getLayer(Buildings.EXTRUDED) != null -> style.addLayerAbove(layer, Buildings.EXTRUDED)
            style.getLayer(Buildings.DECK) != null -> style.addLayerAbove(layer, Buildings.DECK)
            style.getLayer(OrbitStyle.FIRST_LABEL_LAYER) != null -> style.addLayerBelow(layer, OrbitStyle.FIRST_LABEL_LAYER)
            else -> style.addLayer(layer)
        }
        added += "layer $LAYER"
    }

    /**
     * The flat raised route's layers dimmed under a ribbon, each with its own opacity: (id, base,
     * a symbol layer's icon). The bridges' casing, colours and speed band, their gloss
     * ([night]: its opacity there) and the chevrons on them.
     */
    fun dimmed(night: Boolean): List<Triple<String, Double, Boolean>> = listOf(
        Triple(OrbitStyle.ROUTE_BRIDGE_CASING, 1.0, false),
        Triple(OrbitStyle.ROUTE_BRIDGE, 1.0, false),
        Triple(OrbitStyle.ROUTE_BRIDGE_SHEEN, if (night) OrbitStyle.SHEEN_NIGHT else OrbitStyle.SHEEN_DAY, false),
        Triple(RouteExtras.SPEED_BAND_BRIDGE, RouteExtras.SPEED_BAND_OPACITY.toString().toDouble(), false),
        Triple(RouteExtras.CHEVRONS_RAISED, RouteExtras.CHEVRON_OPACITY.toString().toDouble(), true),
    )
}
