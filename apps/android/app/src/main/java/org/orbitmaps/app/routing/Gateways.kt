package org.orbitmaps.app.routing

import org.json.JSONObject
import org.orbitmaps.app.geo.LngLat
import org.orbitmaps.app.packs.InstalledRegion
import org.orbitmaps.app.packs.PackKind
import java.io.File

/** Which way a road may be driven across a region's boundary. */
enum class GateDir { OUT, IN, BOTH }

/**
 * A border gateway: a point on a major road where it crosses the boundary of the
 * region whose pack lists it (`kind "gateway"` rows of the features index,
 * infra/scripts/border_gateways.py). Both regions' tiles hold the road there
 * (a pack keeps every road that crosses its boundary whole), so a trip between
 * the two is routed in two parts and joined at it.
 *
 * @property roadRank 0 motorway, 1 trunk, 2 primary, 3 secondary, 4 tertiary.
 * @property dir which way the road may be driven out of / into the listing region.
 * @property outBearing bearing in degrees of the road at the crossing, in the direction out of the
 *   listing region.
 */
data class Gateway(val at: LngLat, val roadRank: Int, val dir: GateDir, val outBearing: Double, val label: String) {
    /** Bearing of travel when the trip crosses here going out of the listing region. */
    val leavingBearing: Double get() = outBearing

    /** Bearing of travel when the trip crosses here going into the listing region. */
    val enteringBearing: Double get() = (outBearing + 180.0) % 360.0
}

/**
 * What a pack says about its gateways. [known] is false for a pack built before
 * the rows existed (the features index does not list the kind): such a pack
 * can be routed from and to, but not across, until it is updated.
 */
class RegionGateways(val known: Boolean, val items: List<Gateway>) {
    companion object {
        val UNKNOWN = RegionGateways(false, emptyList())
    }
}

object Gateways {
    private val CLASSES = listOf("motorway", "trunk", "primary", "secondary", "tertiary")

    /** The gateways of a features index (`<id>-features.json`); [RegionGateways.UNKNOWN] when it has none listed. */
    fun parse(json: String): RegionGateways {
        // Features indexes are large and most rows are not gateways: skip the parse when the kind is not there at all.
        if (!json.contains("\"gateway\"")) return RegionGateways.UNKNOWN
        val root = runCatching { JSONObject(json) }.getOrNull() ?: return RegionGateways.UNKNOWN
        val kinds = root.optJSONArray("kinds")
        val listed = kinds != null && (0 until kinds.length()).any { kinds.optString(it) == "gateway" }
        val rows = root.optJSONArray("items") ?: return RegionGateways(listed, emptyList())
        val out = ArrayList<Gateway>()
        for (i in 0 until rows.length()) {
            val r = rows.optJSONArray(i) ?: continue
            if (r.length() < 3 || r.optString(0) != "gateway") continue
            val lon = r.optDouble(1)
            val lat = r.optDouble(2)
            if (!lon.isFinite() || !lat.isFinite()) continue
            val fields = fields(r.optString(4))
            val rank = CLASSES.indexOf(fields["hw"]).takeIf { it >= 0 } ?: continue
            val dir = when (fields["d"]) {
                "out" -> GateDir.OUT
                "in" -> GateDir.IN
                "both" -> GateDir.BOTH
                else -> continue
            }
            val bearing = fields["b"]?.toDoubleOrNull() ?: continue
            out.add(Gateway(LngLat(lon, lat), rank, dir, ((bearing % 360) + 360) % 360, r.optString(3)))
        }
        return RegionGateways(listed || out.isNotEmpty(), out)
    }

    private fun fields(extra: String): Map<String, String> = extra.split(';').mapNotNull { f ->
        val i = f.indexOf('=')
        if (i <= 0) null else f.substring(0, i) to f.substring(i + 1)
    }.toMap()
}

/**
 * The gateways of installed regions, read from their features files on first
 * use and kept in memory (a few hundred rows each) until the file changes.
 * Reading parses the whole index, so it is blocking work: call off the main thread.
 */
class GatewayStore(private val read: (File) -> String = org.orbitmaps.app.packs.PackFiles::readText) {
    private class Entry(val key: String, val gateways: RegionGateways)

    private val cache = HashMap<String, Entry>()

    @Synchronized
    fun of(region: InstalledRegion): RegionGateways {
        val file = region.file(PackKind.FEATURES) ?: return RegionGateways.UNKNOWN
        val key = "${file.absolutePath}:${file.length()}:${file.lastModified()}"
        cache[region.pack.id]?.let { if (it.key == key) return it.gateways }
        val parsed = runCatching { Gateways.parse(read(file)) }.getOrDefault(RegionGateways.UNKNOWN)
        cache[region.pack.id] = Entry(key, parsed)
        return parsed
    }
}
