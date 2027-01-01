package org.orbitmaps.app.ui.regions

import org.orbitmaps.app.geo.LngLat
import org.orbitmaps.app.geo.haversine
import org.orbitmaps.app.packs.CompactStorage
import org.orbitmaps.app.packs.PackDownloads
import org.orbitmaps.app.packs.PackKind
import org.orbitmaps.app.packs.RegionLocator
import org.orbitmaps.app.packs.RegionPack
import org.orbitmaps.app.packs.StorageCheck
import org.orbitmaps.app.packs.StorageVerdict

/**
 * The regions a route passes through that are not on the phone, with what
 * downloading them costs. [busy] counts the ones already downloading (they
 * are not in [regions]).
 */
data class RouteRegionsSummary(
    val regions: List<RegionPack>,
    val downloadBytes: Long,
    val installedBytes: Long,
    val busy: Int = 0,
) {
    val isEmpty: Boolean get() = regions.isEmpty()

    /**
     * "Download 3 regions on this route · 412 MB", one region by its name;
     * without a route ([onRoute] false, the straight line stood in) "for this trip".
     */
    fun label(onRoute: Boolean = true): String {
        val where = if (onRoute) "on this route" else "for this trip"
        val what = if (regions.size == 1) regions[0].name else "${regions.size} regions"
        return "Download $what $where · ${PackDownloads.formatSize(downloadBytes)}"
    }

    /** Peak storage the downloads use, plus the margin [StorageCheck] keeps free. */
    val requiredBytes: Long
        get() {
            // One region at a time: every installed file stays, the largest gzip or xz copy is held once
            // (as in StorageCheck.need: a file kept as its copy needs no second one).
            val copy = regions.flatMap { r -> r.serving(PackKind.DEFAULT).let { k -> r.files.filterKeys { it in k }.entries } }
                .maxOfOrNull { (kind, f) -> CompactStorage.transientCopyBytes(kind, f) } ?: 0L
            return installedBytes + copy + StorageCheck.MARGIN_BYTES
        }

    /** Enough free storage for all of them, or by how much it falls short ([freeBytes] null: not known yet, no refusal). */
    fun storage(freeBytes: Long?): StorageVerdict =
        if (freeBytes == null || freeBytes >= requiredBytes) StorageVerdict.Enough else StorageVerdict.NotEnough(requiredBytes, freeBytes)

    companion object {
        val NONE = RouteRegionsSummary(emptyList(), 0, 0)
    }
}

/**
 * "Regions on your route": which regions of the region list a route
 * crosses, from its geometry, worked out on the phone. The line is sampled
 * about every [SAMPLE_M] metres (and at both ends); each sample is matched
 * to the smallest region holding it. Samples that no region holds (sea
 * between two coasts) are skipped, and so are samples a region on the phone
 * already holds. Plain Kotlin, unit-tested.
 */
object RouteRegions {
    const val SAMPLE_M = 10_000.0

    /**
     * Without a route (none found), the straight line from start to
     * destination stands in, but only this far: further away it could
     * cross regions no road goes through.
     */
    const val STRAIGHT_LINE_MAX_M = 150_000.0

    /**
     * The same limit when the route could not be found offline: trips across regions (Delhi
     * to Jaipur) are routed in parts, and a part that is missing is the one to offer, so the
     * straight line may be longer. A sample no region holds is skipped, so water between two
     * coasts only shortens the list.
     */
    const val STRAIGHT_LINE_MAX_NO_ROUTE_M = 700_000.0

    /** Points along [line]: its first point, then one every [stepM] metres, then its last point. */
    fun samples(line: List<LngLat>, stepM: Double = SAMPLE_M): List<LngLat> {
        if (line.isEmpty()) return emptyList()
        if (line.size == 1) return line
        val out = ArrayList<LngLat>()
        out += line[0]
        var next = stepM
        var at = 0.0
        for (i in 1 until line.size) {
            val a = line[i - 1]
            val b = line[i]
            val d = haversine(a, b)
            while (d > 0 && next <= at + d) {
                val t = (next - at) / d
                out += LngLat(a.lon + (b.lon - a.lon) * t, a.lat + (b.lat - a.lat) * t)
                next += stepM
            }
            at += d
        }
        if (out.last() != line.last()) out += line.last()
        return out
    }

    /**
     * The regions the samples of [line] fall in, in route order, each once;
     * samples [skip] accepts are left out. A superseded region (split into
     * smaller ones) is never suggested: the smallest other region holding the
     * sample is.
     */
    fun crossed(line: List<LngLat>, locator: RegionLocator, skip: (LngLat) -> Boolean = { false }, stepM: Double = SAMPLE_M): List<RegionPack> {
        val seen = LinkedHashMap<String, RegionPack>()
        for (p in samples(line, stepM)) {
            if (skip(p)) continue
            val r = locator.at(p).firstOrNull { !it.superseded } ?: continue
            seen.putIfAbsent(r.id, r)
        }
        return seen.values.toList()
    }

    /**
     * The regions [line] crosses that are neither on the phone ([installed],
     * which also hide the samples they hold) nor downloading ([busy]).
     *
     * Sampling every [stepM] metres is enough for the common trip, but a small
     * standalone pack the route only clips for less than a step can fall
     * between two samples. [RoutePackBounds] catches those from the exact box
     * geometry and they are added ([crossedWithClipped]), while a pack already
     * covered by an installed region, or overlapping one the samples already
     * found (its city inside a country on the list), is still left out so
     * nothing is offered twice.
     */
    fun missing(line: List<LngLat>, locator: RegionLocator, installed: List<RegionPack>, busy: Set<String>, stepM: Double = SAMPLE_M): RouteRegionsSummary {
        if (line.isEmpty() || locator.regions.isEmpty()) return RouteRegionsSummary.NONE
        val onPhone = installed.map { it.id }.toSet()
        val sampled = crossed(line, locator, { p -> RegionBanner.covered(p, locator, installed) }, stepM).filter { it.id !in onPhone }
        val crossed = crossedWithClipped(line, locator, installed, onPhone, sampled)
        val (downloading, todo) = crossed.partition { it.id in busy }
        if (todo.isEmpty()) return RouteRegionsSummary(emptyList(), 0, 0, downloading.size)
        return RouteRegionsSummary(
            regions = todo,
            downloadBytes = todo.sumOf { it.downloadBytesFor(PackKind.DEFAULT) },
            installedBytes = todo.sumOf { it.bytesFor(PackKind.DEFAULT) },
            busy = downloading.size,
        )
    }

    /**
     * [sampled] (the smallest region at each sample, on-phone regions already
     * dropped) plus any pack the line's exact geometry crosses ([RoutePackBounds])
     * that sampling stepped over: not on the phone, not covered by a region on
     * the phone, and not overlapping a region the samples already found (so a
     * city inside a listed country is not added on top of it). The extra packs
     * come after the sampled ones, in route order.
     */
    internal fun crossedWithClipped(
        line: List<LngLat>,
        locator: RegionLocator,
        installed: List<RegionPack>,
        onPhone: Set<String>,
        sampled: List<RegionPack>,
    ): List<RegionPack> {
        val sampledIds = sampled.mapTo(HashSet()) { it.id }
        val extra = RoutePackBounds.crossed(line, locator.regions, onPhone).filter { r ->
            r.id !in sampledIds &&
                !RegionBanner.covered(LngLat(r.center[0], r.center[1]), locator, installed) &&
                sampled.none { RoutePackBounds.boxesOverlap(it.bbox, r.bbox) }
        }.sortedBy { RoutePackBounds.firstCrossing(line, it.bbox) }
        return if (extra.isEmpty()) sampled else sampled + extra
    }

    /**
     * The line to look along: the selected route's geometry when there is
     * one, else (no route found) the straight line from [from] to [to] when
     * they are at most [STRAIGHT_LINE_MAX_M] apart, else nothing.
     */
    fun lineFor(route: List<LngLat>?, from: LngLat?, to: LngLat?, maxM: Double = STRAIGHT_LINE_MAX_M): List<LngLat> = when {
        !route.isNullOrEmpty() -> route
        from != null && to != null && haversine(from, to) <= maxM -> listOf(from, to)
        else -> emptyList()
    }

    /** How the regions of a trip were worked out, so the route sheet can say how sure it is. */
    enum class Basis {
        /** Along the route found (its geometry). */
        ROUTE,

        /** No route: along the straight line from the start to the destination (an estimate). */
        STRAIGHT_LINE,

        /** No route and too far for the straight line: only where the trip starts and ends. */
        ENDS,
    }

    /** The line to look along and how it was chosen ([Basis]); [line] is empty when there is nothing to look along. */
    data class TripLine(val line: List<LngLat>, val basis: Basis) {
        /** The samples step for [line]: every [SAMPLE_M] metres, or only its two ends for [Basis.ENDS]. */
        val stepM: Double get() = if (basis == Basis.ENDS) Double.MAX_VALUE else SAMPLE_M
    }

    /**
     * The line for a trip (pure): the route's geometry when there is one; with
     * none (no offline route was possible) the straight line from [from] to
     * [to] up to [maxM] apart, else the two ends alone. The regions found from
     * the straight line or the ends are an estimate ([estimateNote]).
     */
    fun tripLine(route: List<LngLat>?, from: LngLat?, to: LngLat?, maxM: Double = STRAIGHT_LINE_MAX_NO_ROUTE_M): TripLine = when {
        !route.isNullOrEmpty() -> TripLine(route, Basis.ROUTE)
        from == null || to == null -> TripLine(emptyList(), Basis.ROUTE)
        haversine(from, to) <= maxM -> TripLine(listOf(from, to), Basis.STRAIGHT_LINE)
        else -> TripLine(listOf(from, to), Basis.ENDS)
    }

    /** "Download maps along the route · 412 MB": the primary action when no offline route was possible. */
    fun alongTitle(summary: RouteRegionsSummary): String =
        "Download maps along the route · ${PackDownloads.formatSize(summary.downloadBytes)}"

    /** How sure the list is, said plainly: nothing for a route found, an estimate otherwise. */
    fun estimateNote(basis: Basis): String? = when (basis) {
        Basis.ROUTE -> null
        Basis.STRAIGHT_LINE -> "Estimated from a straight line between the start and the destination"
        Basis.ENDS -> "Where the trip starts and ends; a long trip may need more regions on the way"
    }

    /** The names for the confirmation: all of them up to [max], else the first ones and "and N more". */
    fun names(regions: List<RegionPack>, max: Int = 6): String {
        if (regions.size <= max) return joinNames(regions.map { it.name })
        return regions.take(max).joinToString(", ") { it.name } + " and ${regions.size - max} more"
    }

    private fun joinNames(names: List<String>): String = when (names.size) {
        0 -> ""
        1 -> names[0]
        else -> names.dropLast(1).joinToString(", ") + " and " + names.last()
    }
}
