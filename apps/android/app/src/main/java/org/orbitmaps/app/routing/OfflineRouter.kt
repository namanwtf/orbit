package org.orbitmaps.app.routing

import org.orbitmaps.app.geo.LngLat
import org.orbitmaps.app.geo.inBbox
import org.orbitmaps.app.packs.InstalledRegion
import org.orbitmaps.app.packs.PackKind
import java.io.Closeable
import java.io.File

/** One routing engine instance over one region's tiles. */
interface RouteEngine : Closeable {
    /** A Valhalla `route` request as JSON → the response body (OSRM JSON for format=osrm). */
    fun route(requestJson: String): String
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

/** Which installed region can route between points. */
object RoutingRegions {
    /** The smallest installed region with routing data whose box holds every point. */
    fun covering(regions: List<InstalledRegion>, points: List<LngLat>): InstalledRegion? =
        regions.filter { r -> r.file(PackKind.ROUTING) != null && points.all { inBbox(r.pack.bbox, it) } }
            .minByOrNull { area(it.pack.bbox) }

    /** Why [covering] found nothing, in words that say what to do. */
    fun missingDataMessage(regions: List<InstalledRegion>, points: List<LngLat>): String {
        val withoutRouting = regions.firstOrNull { r -> r.file(PackKind.ROUTING) == null && points.all { inBbox(r.pack.bbox, it) } }
        return if (withoutRouting != null) {
            "${withoutRouting.pack.name} has no offline routing data yet. Update it in Offline regions, " +
                "or switch Routing to Online server in Settings."
        } else {
            "No offline routing data covers this route. Download the region in Offline regions, " +
                "or switch Routing to Online server in Settings."
        }
    }

    private fun area(b: List<Double>) = (b[2] - b[0]) * (b[3] - b[1])
}

/**
 * Keeps one engine open, for the region routed last: building one opens and
 * indexes the tile tar, so it is reused for every request and reroute, and
 * replaced when the route is in another region or the pack was updated.
 * Requests are serialised (the engine is single-threaded).
 */
class OfflineRouter(
    private val factory: RouteEngineFactory,
    private val writeConfig: (tar: File) -> File = { ValhallaConfigWriter.write(it) },
) : Closeable {
    private data class Open(val key: String, val regionId: String, val engine: RouteEngine)

    private val lock = Any()
    private var open: Open? = null

    /** Number of engines built so far (tests, and to tell a warm request from a cold one). */
    @Volatile
    var opened = 0
        private set

    /** Blocking: run on a background thread. */
    fun route(region: InstalledRegion, requestJson: String): String = synchronized(lock) {
        engineFor(region).route(requestJson)
    }

    /** Close the engine of [regionId] (before its pack is deleted or replaced). */
    fun release(regionId: String) = synchronized(lock) {
        if (open?.regionId == regionId) closeOpen()
    }

    override fun close() = synchronized(lock) { closeOpen() }

    private fun engineFor(region: InstalledRegion): RouteEngine {
        val tar = region.file(PackKind.ROUTING)
            ?: throw OfflineRoutingException("${region.pack.name} has no offline routing data yet. Update it in Offline regions.")
        // A pack update replaces the tar: size and time tell the engine to reopen it.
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
        open = Open(key, region.pack.id, engine)
        opened++
        return engine
    }

    private fun closeOpen() {
        open?.engine?.let { runCatching { it.close() } }
        open = null
    }
}
