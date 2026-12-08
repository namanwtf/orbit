package org.orbitmaps.app.routing

import org.orbitmaps.app.geo.LngLat
import org.orbitmaps.app.geo.haversine
import org.orbitmaps.app.geo.inBbox
import org.orbitmaps.app.packs.InstalledRegion
import org.orbitmaps.app.packs.PackKind
import org.orbitmaps.app.packs.Supersession
import java.io.Closeable
import java.io.File
import java.util.concurrent.Executor
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread

/** One routing engine instance over one region's tiles. */
interface RouteEngine : Closeable {
    /** A Valhalla `route` request as JSON → the response body (OSRM JSON for format=osrm). */
    fun route(requestJson: String): String

    /** A Valhalla `trace_attributes` request → its answer; null when the engine has none (tests, fakes). */
    fun traceAttributes(requestJson: String): String? = null
}

fun interface RouteEngineFactory {
    /** Build an engine from a Valhalla config file (expensive: opens the tile tar). */
    fun open(config: File): RouteEngine
}

/** A routing failure with a message that can be shown as is. */
class OfflineRoutingException(message: String, val code: Int? = null, cause: Throwable? = null) : Exception(message, cause) {
    companion object {
        private val CODE = Regex("""code=(-?\d+)""")

        /**
         * Valhalla's error envelope, as valhalla-mobile reports it
         * ("ValhallaError(code=442, No path could be found for input)"), in plain words.
         * Codes: https://valhalla.github.io/valhalla/api/turn-by-turn/api-reference/#internal-error-codes-and-conditions
         */
        fun fromEngine(message: String?, cause: Throwable? = null): OfflineRoutingException {
            val code = message?.let { CODE.find(it)?.groupValues?.get(1)?.toIntOrNull() }
            val text = when (code) {
                170, 171, 172 -> "No road found near the start or the destination in the offline routing data."
                442, 443 -> "No route found between these points in the offline routing data."
                150, 154, 155, 157, 158 -> "This route is too long for on-device routing."
                else -> "On-device routing failed (${message ?: "unknown error"})."
            }
            return OfflineRoutingException(text, code, cause)
        }
    }
}

/**
 * The region chosen for a request. [exact] is true when its box holds every
 * point; false when [RoutingRegions.choose] took the closest fit (a start just
 * outside the box, or a trip between two installed regions), in which case the
 * engine may still find no road at one end.
 */
data class RegionChoice(val region: InstalledRegion, val exact: Boolean)

/** Which installed region can route between points. */
object RoutingRegions {
    /**
     * How far outside a region's box a point may be and still be routed with
     * that region's tiles. Valhalla's tiles extend past the box (they are cut
     * on a grid), and a GPS fix that drifts out of the box on a ring road, or a
     * reroute just across the edge, should not end guidance.
     */
    const val NEAR_EDGE_M = 2_000.0

    /**
     * The smallest installed region with routing data whose box holds every
     * point. A region replaced by another that also holds every point (the
     * old Netherlands next to its province, packs/Supersession) comes last
     * whatever its size: the old region routes only trips no part covers
     * whole, such as one across two provinces.
     */
    fun covering(regions: List<InstalledRegion>, points: List<LngLat>): InstalledRegion? = coveringAll(regions, points).firstOrNull()

    /**
     * Every installed region with routing data whose box holds every point, best first (the
     * order of [covering]: smallest first, a region replaced by another of them last). A box
     * says nothing about the roads inside it, so when the first finds no road or no path the
     * next one may still route the trip (the old Netherlands for a trip that leaves Utrecht's
     * roads, Kanto when Chiba's tiles end at the prefecture border).
     */
    fun coveringAll(regions: List<InstalledRegion>, points: List<LngLat>): List<InstalledRegion> {
        val candidates = regions.filter { r -> r.file(PackKind.ROUTING) != null && points.all { inBbox(r.pack.bbox, it) } }
        val replaced = Supersession.replacedAmong(candidates.map { it.pack })
        return candidates.sortedWith(compareBy<InstalledRegion>({ it.pack.id in replaced }, { area(it.pack.bbox) }))
    }

    /**
     * The region to route [points] (start first, destination last) with:
     *  1. the smallest region whose box holds every point ([covering]);
     *  2. else a region every point is within [NEAR_EDGE_M] of (the start of a
     *     reroute slightly outside the box), the one the points are least outside;
     *  3. else, when every point is in or near some installed region (start and
     *     destination in different regions), the region that holds the
     *     destination, or the one nearest to it;
     *  4. else null: no installed data covers the route, and the caller says so.
     */
    fun choose(regions: List<InstalledRegion>, points: List<LngLat>): RegionChoice? = candidates(regions, points).firstOrNull()

    /**
     * The regions to try for [points], in order: every region that holds every point
     * ([coveringAll], each [RegionChoice.exact]), else the single closest fit [choose] would
     * take (steps 2 and 3 there), else nothing.
     */
    fun candidates(regions: List<InstalledRegion>, points: List<LngLat>): List<RegionChoice> {
        if (points.isEmpty()) return emptyList()
        val routable = regions.filter { it.file(PackKind.ROUTING) != null }
        val exact = coveringAll(routable, points)
        if (exact.isNotEmpty()) return exact.map { RegionChoice(it, exact = true) }
        return listOfNotNull(closestFit(routable, points))
    }

    private fun closestFit(routable: List<InstalledRegion>, points: List<LngLat>): RegionChoice? {
        val near = routable
            .map { r -> r to points.map { p -> distanceOutside(r.pack.bbox, p) } }
            .filter { (_, d) -> d.all { it <= NEAR_EDGE_M } }
            .minWithOrNull(compareBy<Pair<InstalledRegion, List<Double>>>({ it.second.sum() }, { area(it.first.pack.bbox) }))
        if (near != null) return RegionChoice(near.first, exact = false)
        val everyPointCovered = points.all { p -> routable.any { distanceOutside(it.pack.bbox, p) <= NEAR_EDGE_M } }
        if (!everyPointCovered) return null
        val destination = points.last()
        return routable
            .minWithOrNull(compareBy<InstalledRegion>({ distanceOutside(it.pack.bbox, destination) }, { area(it.pack.bbox) }))
            ?.let { RegionChoice(it, exact = false) }
    }

    /** Metres from [p] to the nearest point of box [b] (west, south, east, north); 0 inside. */
    fun distanceOutside(b: List<Double>, p: LngLat): Double {
        val nearest = LngLat(p.lon.coerceIn(b[0], b[2]), p.lat.coerceIn(b[1], b[3]))
        return if (nearest == p) 0.0 else haversine(p, nearest)
    }

    /** The error for a [RegionChoice] that was not [RegionChoice.exact] and found no route. */
    fun crossRegionMessage(choice: RegionChoice): String =
        "No offline route: part of this trip is outside ${choice.region.pack.name}, and on-device routing uses one " +
            "region's data at a time. Download a region that covers the whole trip in Offline regions, " +
            "or turn off Private mode in Settings to route online."

    /** Why [covering] found nothing, in words that say what to do. */
    fun missingDataMessage(regions: List<InstalledRegion>, points: List<LngLat>): String {
        val withoutRouting = regions.firstOrNull { r -> r.file(PackKind.ROUTING) == null && points.all { inBbox(r.pack.bbox, it) } }
        return if (withoutRouting != null) {
            "${withoutRouting.pack.name} has no offline routing data yet. Update it in Offline regions, " +
                "or turn off Private mode in Settings to route online."
        } else {
            "No offline routing data covers this route. Download the region in Offline regions, " +
                "or turn off Private mode in Settings to route online."
        }
    }

    private fun area(b: List<Double>) = (b[2] - b[0]) * (b[3] - b[1])
}

/**
 * Keeps one engine open, for the region routed last: building one opens and
 * indexes the routing tiles (the tile tar, or the folder of compressed tiles
 * the app keeps instead, whose tiles it then inflates as routes reach them), so it is reused for every request and reroute, and
 * replaced when the route is in another region or the pack was updated.
 * Requests are serialised (the engine is single-threaded).
 *
 * @param closer runs [close]'s work: closing waits for the request in flight
 *   (a long route can take seconds), so it happens on another thread and
 *   [close] returns at once, also when called from the main thread.
 */
class OfflineRouter(
    private val factory: RouteEngineFactory,
    private val writeConfig: (tar: File) -> File = { ValhallaConfigWriter.write(it) },
    private val closer: Executor = Executor { task -> thread(isDaemon = true, name = "orbit-router-close") { task.run() } },
) : Closeable {
    /** [generation]: the number of [close] calls before this engine was opened. */
    private class Open(val key: String, val regionId: String, val engine: RouteEngine, val generation: Int)

    private val lock = Any()
    private var open: Open? = null
    private val closeCalls = AtomicInteger()

    /** Number of engines built so far (tests, and to tell a warm request from a cold one). */
    @Volatile
    var opened = 0
        private set

    /**
     * Blocking: run on a background thread. [beforeRun] is called once the engine is this request's
     * (after any request ahead of it): a request that was superseded or cancelled while it waited
     * throws there (a CancellationException) and never reaches the engine.
     */
    fun route(region: InstalledRegion, requestJson: String, beforeRun: () -> Unit = {}): String = synchronized(lock) {
        beforeRun()
        val engine = engineFor(region)
        try {
            engine.route(requestJson)
        } catch (e: OutOfMemoryError) {
            // A very long route can need more memory than the phone has free: said instead of a
            // crash, and the engine is freed (it reopens on the next request).
            closeOpen()
            throw OfflineRoutingException(OUT_OF_MEMORY, cause = e)
        }
    }

    /** Blocking: `trace_attributes` over the same region's tiles (the lane counts along a route). */
    fun traceAttributes(region: InstalledRegion, requestJson: String, beforeRun: () -> Unit = {}): String? = synchronized(lock) {
        beforeRun()
        val engine = engineFor(region)
        try {
            engine.traceAttributes(requestJson)
        } catch (e: OutOfMemoryError) {
            // Lane counts are extra: no lane view for this route, the route itself stands.
            closeOpen()
            null
        }
    }

    /** Close the engine of [regionId] (before its pack is deleted or replaced). */
    fun release(regionId: String) = synchronized(lock) {
        if (open?.regionId == regionId) closeOpen()
    }

    /**
     * Close the open engine without blocking the caller: the engine is closed on
     * the [closer] once the request in flight (if any) has finished. An engine
     * opened by a request that starts after this call is left open, so the
     * router stays usable (it reopens lazily).
     */
    override fun close() {
        val call = closeCalls.incrementAndGet()
        closer.execute {
            synchronized(lock) {
                if ((open?.generation ?: Int.MAX_VALUE) < call) closeOpen()
            }
        }
    }

    private fun engineFor(region: InstalledRegion): RouteEngine {
        val tar = region.file(PackKind.ROUTING)
            ?: throw OfflineRoutingException("${region.pack.name} has no offline routing data yet. Update it in Offline regions.")
        // A pack update replaces the tar (size and time change) or the tile folder (its name
        // carries the tar's checksum): either tells the engine to reopen.
        val key = "${tar.absolutePath}:${tar.length()}:${tar.lastModified()}"
        open?.let { if (it.key == key) return it.engine }
        closeOpen()
        val engine = try {
            factory.open(writeConfig(tar))
        } catch (e: OfflineRoutingException) {
            throw e
        } catch (e: Throwable) {
            // UnsatisfiedLinkError included: report it instead of crashing the app.
            throw OfflineRoutingException("On-device routing could not start (${e.message ?: e.javaClass.simpleName}).", cause = e)
        }
        open = Open(key, region.pack.id, engine, closeCalls.get())
        opened++
        return engine
    }

    private fun closeOpen() {
        open?.engine?.let { runCatching { it.close() } }
        open = null
    }

    companion object {
        /** What the route sheet says when the engine ran out of memory for a route. */
        const val OUT_OF_MEMORY = "This route needs more memory than the phone has free. Close other apps and try again."
    }
}
