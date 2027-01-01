package org.orbitmaps.app.ui.regions

import org.orbitmaps.app.geo.LngLat
import org.orbitmaps.app.geo.crossesBbox
import org.orbitmaps.app.packs.RegionPack

/**
 * Which catalogue region packs a route polyline passes through, from the pack coverage boxes
 * ([RegionPack.bbox]) already in the packs catalogue ([org.orbitmaps.app.packs.PackManifest]):
 * a pack is crossed when the line enters its box, segment by segment, not only where a sample
 * point happens to land ([crossesBbox]). Offline-first and pure — it reads only the catalogue and
 * the line the phone already has, sends nothing, and is unit-tested.
 *
 * [RouteRegions] picks the single smallest region at points sampled along the line, which is enough
 * for the common trip but can step over a small standalone pack the route only clips between two
 * samples; this is the exact-geometry companion [RouteRegions.missing] leans on so such a pack is
 * still offered.
 */
object RoutePackBounds {
    /**
     * The packs of [packs] whose coverage box [line] crosses, in catalogue order, each once. Packs
     * whose id is in [installed] (already on the phone) and superseded packs (split into smaller
     * ones, never offered) are left out. An empty line gives nothing.
     *
     * Runs once per planned route, off the main thread. A pack can only be crossed if its box
     * overlaps the line's own bounding box, so that cheap test runs first and the segment-by-segment
     * geometry ([crossesBbox]) only for the handful of packs near the route — a world catalogue of
     * thousands of packs then costs a bounding-box test each, not a walk of the whole line.
     */
    fun crossed(line: List<LngLat>, packs: List<RegionPack>, installed: Set<String> = emptySet()): List<RegionPack> {
        val envelope = boundingBox(line) ?: return emptyList()
        return packs.filter {
            it.id !in installed && !it.superseded && boxesOverlap(envelope, it.bbox) && crossesBbox(it.bbox, line)
        }
    }

    /** The [west, south, east, north] box enclosing [line]; null when it is empty. A plain bounds box (no antimeridian). */
    fun boundingBox(line: List<LngLat>): List<Double>? {
        if (line.isEmpty()) return null
        var w = line[0].lon
        var e = line[0].lon
        var s = line[0].lat
        var n = line[0].lat
        for (p in line) {
            if (p.lon < w) w = p.lon
            if (p.lon > e) e = p.lon
            if (p.lat < s) s = p.lat
            if (p.lat > n) n = p.lat
        }
        return listOf(w, s, e, n)
    }

    /** The first segment index of [line] (1-based end vertex) whose box [bbox] is crossed, for route order; [line].size when none. */
    fun firstCrossing(line: List<LngLat>, bbox: List<Double>): Int {
        for (i in 1 until line.size) if (crossesBbox(bbox, listOf(line[i - 1], line[i]))) return i
        return line.size
    }

    /** Boxes [a] and [b] overlap (share any area); a plain bounds test, like [crossesBbox]. */
    fun boxesOverlap(a: List<Double>, b: List<Double>): Boolean =
        a.size == 4 && b.size == 4 && a[0] <= b[2] && b[0] <= a[2] && a[1] <= b[3] && b[1] <= a[3]
}
