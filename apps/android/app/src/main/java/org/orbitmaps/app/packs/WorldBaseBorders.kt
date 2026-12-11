package org.orbitmaps.app.packs

import org.orbitmaps.app.geo.LngLat
import org.orbitmaps.search.JsonReader
import java.io.Reader
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * One region of the bundled border file (world-borders.json): a world
 * catalogue region (country, or state / province of a split country), or,
 * when the file was built without the catalogue, a Natural Earth country or
 * state ([level] 0 or 1).
 */
class BorderRegion(
    val id: String,
    val name: String,
    /** ISO 3166-1 alpha-2, null for a region spanning several countries. */
    val country: String?,
    /** The group it belongs to (`germany-bayern` for `germany-bayern-oberbayern`); not itself a region. */
    val parent: String?,
    /** Display names of the parent levels, outermost first (["Germany", "Bayern"]). */
    val path: List<String>,
    val continent: String?,
    val level: Int?,
    /** No boundary polygon was available: [bbox] stands in for it. */
    val approx: Boolean,
    /** [west, south, east, north]. */
    val bbox: DoubleArray,
    private val encoded: List<String>,
    private val precision: Int,
) {
    @Volatile
    private var decoded: List<DoubleArray>? = null

    /** Rings as [lon0, lat0, lon1, lat1, …], decoded on first use. */
    val rings: List<DoubleArray>
        get() = decoded ?: encoded.map { Polyline.decode(it, precision) }.also { decoded = it }

    fun inBox(p: LngLat): Boolean = p.lon >= bbox[0] && p.lon <= bbox[2] && p.lat >= bbox[1] && p.lat <= bbox[3]

    /** Even-odd test over all rings (outer rings and holes alike). */
    fun contains(p: LngLat): Boolean {
        if (!inBox(p) && !inBox(LngLat(p.lon + 360, p.lat))) return false
        // Boundaries across the antimeridian keep longitudes beyond 180.
        val lon = if (inBox(p)) p.lon else p.lon + 360
        var inside = false
        for (ring in rings) {
            val n = ring.size / 2
            var j = n - 1
            for (i in 0 until n) {
                val xi = ring[2 * i]
                val yi = ring[2 * i + 1]
                val xj = ring[2 * j]
                val yj = ring[2 * j + 1]
                if ((yi > p.lat) != (yj > p.lat) && lon < (xj - xi) * (p.lat - yi) / (yj - yi) + xi) inside = !inside
                j = i
            }
        }
        return inside
    }

    /**
     * Approximate distance (m) from [p] to the region's box; 0 inside it. A
     * lower bound of [distanceM]. Longitudes wrap at the antimeridian: a box
     * reaching past 180 (or -180) is as near to a point on the other side as
     * it looks on a globe.
     */
    fun boxDistanceM(p: LngLat): Double {
        val dLat = max(0.0, max(bbox[1] - p.lat, p.lat - bbox[3]))
        var dLon = Double.POSITIVE_INFINITY
        for (shift in doubleArrayOf(0.0, 360.0, -360.0)) {
            val lon = p.lon + shift
            dLon = min(dLon, max(0.0, max(bbox[0] - lon, lon - bbox[2])))
        }
        val kx = 111_320.0 * cos(Math.toRadians(p.lat))
        return sqrt((dLon * kx) * (dLon * kx) + (dLat * 110_540.0) * (dLat * 110_540.0))
    }

    /**
     * Approximate distance (m) from [p] to the region's border; 0 inside it.
     * Local flat projection around [p]: good to a few percent within a few
     * hundred kilometres, which is all "Near you" asks of it.
     */
    fun distanceM(p: LngLat): Double = if (contains(p)) 0.0 else RingDistance.metres(rings, p)

    private val boxArea: Double get() = (bbox[2] - bbox[0]) * (bbox[3] - bbox[1])

    internal fun area() = boxArea

    override fun toString() = "BorderRegion($id)"
}

/**
 * Distance from a point to the nearest edge of a region's rings, for "Near
 * you". Local flat projection around the point: good to a few percent within
 * a few hundred kilometres. Plain Kotlin; no allocation per segment.
 */
internal object RingDistance {
    /**
     * Metres from [p] to the nearest edge of [rings] ([lon0, lat0, lon1, lat1, …]
     * each, closed or not); whether [p] is inside is not checked.
     */
    fun metres(rings: List<DoubleArray>, p: LngLat): Double {
        val kx = 111_320.0 * cos(Math.toRadians(p.lat))
        val ky = 110_540.0
        var best = Double.POSITIVE_INFINITY
        for (ring in rings) {
            val n = ring.size / 2
            if (n == 0) continue
            // Every edge, the closing one (last point to first) included: zero length on a closed ring.
            var j = n - 1
            for (i in 0 until n) {
                // Wrap the segment as a whole, so one that ends either side of the
                // point's antipode is not drawn across the whole world.
                val a = lonDelta(ring[2 * j], p.lon)
                val ax = a * kx
                val ay = (ring[2 * j + 1] - p.lat) * ky
                val bx = (a + lonDelta(ring[2 * i], ring[2 * j])) * kx
                val by = (ring[2 * i + 1] - p.lat) * ky
                val dx = bx - ax
                val dy = by - ay
                val len2 = dx * dx + dy * dy
                val t = if (len2 > 0) (-(ax * dx + ay * dy) / len2).coerceIn(0.0, 1.0) else 0.0
                val ex = ax + t * dx
                val ey = ay + t * dy
                val d = ex * ex + ey * ey
                if (d < best) best = d
                j = i
            }
        }
        return sqrt(best)
    }

    /** lon - from, wrapped to -180..180 (rings may carry longitudes beyond 180). */
    private fun lonDelta(lon: Double, from: Double): Double {
        var d = lon - from
        while (d > 180) d -= 360
        while (d < -180) d += 360
        return d
    }
}

/**
 * The bundled region borders: "which region am I in" and "Near you" with no
 * network (infra/scripts/world_base.py borders). Parsing keeps the encoded
 * rings; a region's rings are decoded the first time a point falls in its
 * box, so a lookup costs a box scan plus one or two polygons.
 */
class WorldBorders(
    /** "catalog" (the world catalogue's regions) or "natural-earth". */
    val source: String,
    val regions: List<BorderRegion>,
) {
    private val byId = regions.associateBy { it.id }

    fun region(id: String): BorderRegion? = byId[id]

    /** The regions containing [p], smallest first (a state before its country). */
    fun at(p: LngLat): List<BorderRegion> = regions.filter { it.contains(p) }.sortedBy { it.area() }

    /**
     * The smallest region containing [p] (the one to suggest downloading), or,
     * on a shore or a border the simplified outlines miss by a little, the
     * nearest region within [slackM].
     */
    fun regionAt(p: LngLat, slackM: Double = COAST_SLACK_M): BorderRegion? =
        at(p).firstOrNull() ?: around(p, slackM).firstOrNull()?.first

    /**
     * "Near you": the regions containing [p] first, then those whose border is
     * within [radiusM], nearest first, at most [limit].
     */
    fun near(p: LngLat, radiusM: Double = 150_000.0, limit: Int = 6): List<BorderRegion> {
        val inside = at(p)
        val insideIds = inside.mapTo(HashSet()) { it.id }
        val others = around(p, radiusM).filter { it.first.id !in insideIds }.map { it.first }
        return (inside + others).take(limit)
    }

    /** Regions not containing [p] whose border is within [radiusM], nearest first. */
    private fun around(p: LngLat, radiusM: Double): List<Pair<BorderRegion, Double>> =
        regions.asSequence()
            .filter { it.boxDistanceM(p) <= radiusM && !it.contains(p) }
            .map { it to it.distanceM(p) }
            .filter { it.second <= radiusM }
            .sortedBy { it.second }
            .toList()

    companion object {
        val EMPTY = WorldBorders("none", emptyList())

        /** The outlines are simplified to ~1 km; a point this close to one counts as in it. */
        const val COAST_SLACK_M = 5_000.0

        /** world-borders.json (v1). Unknown fields are skipped; a region without a usable box is left out. */
        fun parse(reader: Reader): WorldBorders {
            val json = JsonReader(reader)
            var source = "unknown"
            var precision = 4
            val raw = ArrayList<Map<*, *>>()
            json.beginObject()
            while (json.hasNext()) {
                when (json.nextName()) {
                    "v" -> {
                        val v = json.nextValue()
                        require(v == 1.0) { "world-borders.json: unsupported version $v" }
                    }
                    "source" -> source = json.nextValue() as? String ?: source
                    "precision" -> precision = (json.nextValue() as? Double)?.toInt() ?: precision
                    "regions" -> {
                        json.beginArray()
                        while (json.hasNext()) (json.nextValue() as? Map<*, *>)?.let(raw::add)
                        json.endArray()
                    }
                    else -> json.skipValue()
                }
            }
            json.endObject()
            val regions = raw.mapNotNull { m -> region(m, precision) }
            return WorldBorders(source, regions)
        }

        private fun region(m: Map<*, *>, precision: Int): BorderRegion? {
            val id = m["id"] as? String ?: return null
            val box = (m["bbox"] as? List<*>)?.mapNotNull { it as? Double }?.takeIf { it.size == 4 } ?: return null
            val rings = (m["rings"] as? List<*>)?.mapNotNull { it as? String }.orEmpty()
            if (rings.isEmpty()) return null
            return BorderRegion(
                id = id,
                name = m["name"] as? String ?: id,
                country = (m["country"] as? String)?.takeIf { it.length == 2 },
                parent = m["parent"] as? String,
                path = (m["path"] as? List<*>)?.mapNotNull { it as? String }.orEmpty(),
                continent = m["continent"] as? String,
                level = (m["level"] as? Double)?.toInt(),
                approx = m["approx"] == true,
                bbox = box.toDoubleArray(),
                encoded = rings,
                precision = precision,
            )
        }
    }
}

/**
 * The bundled borders as the download helpers' [RegionBorders]
 * ([RegionLocator], Near you): a region the file knows by its id is held by
 * its outline (even-odd rings, as [BorderRegion.contains]) and measured to
 * it ([BorderRegion.distanceM]); a region it does not
 * know, or only knows by its box ([BorderRegion.approx]), is left to the
 * box in packs.json (null).
 */
class WorldRegionBorders(private val borders: WorldBorders) : RegionBorders {
    override fun contains(regionId: String, p: LngLat): Boolean? {
        val r = borders.region(regionId) ?: return null
        if (r.approx) return null
        return r.contains(p)
    }

    /** Metres to the outline (0 inside), as [contains]: null for a region the file does not know or knows only by its box. */
    override fun distanceM(regionId: String, p: LngLat): Double? {
        val r = borders.region(regionId) ?: return null
        if (r.approx) return null
        return r.distanceM(p)
    }
}

/** Google's encoded polyline format (lat, lon pairs), as world_base.py writes it. */
object Polyline {
    /** [lon0, lat0, lon1, lat1, …] of [text] at 10^-[precision] degrees. */
    fun decode(text: String, precision: Int = 4): DoubleArray {
        var factor = 1.0
        repeat(precision) { factor *= 10 }
        val out = ArrayList<Double>(text.length / 2)
        var i = 0
        var lat = 0L
        var lon = 0L
        while (i < text.length) {
            val pair = LongArray(2)
            for (k in 0..1) {
                var shift = 0
                var result = 0L
                while (true) {
                    require(i < text.length) { "truncated polyline" }
                    val b = text[i++].code - 63
                    result = result or ((b and 0x1F).toLong() shl shift)
                    shift += 5
                    if (b < 0x20) break
                }
                pair[k] = if (result and 1L != 0L) (result shr 1).inv() else result shr 1
            }
            lat += pair[0]
            lon += pair[1]
            out += lon / factor
            out += lat / factor
        }
        return out.toDoubleArray()
    }
}
