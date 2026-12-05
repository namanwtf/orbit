package org.orbitmaps.app.routing

import org.json.JSONArray
import org.json.JSONObject
import org.orbitmaps.app.geo.LngLat
import org.orbitmaps.app.packs.InstalledRegion
import org.orbitmaps.app.packs.PackFile
import org.orbitmaps.app.packs.PackKind
import org.orbitmaps.app.packs.RegionPack
import java.io.File

/** Test regions on disk (fake files: only names, sizes and presence matter here). */
object RoutingFixtures {
    /** A features index with border gateways: rows are (lon, lat, label, hw, d, b). */
    fun featuresWith(vararg gateways: List<Any>, listed: Boolean = true): String {
        val rows = gateways.joinToString(",") { g -> """["gateway",${g[0]},${g[1]},"${g[2]}","hw=${g[3]};d=${g[4]};b=${g[5]}"]""" }
        return """{"v":1,"kinds":[${if (listed) "\"gateway\"" else "\"camera\""}],"items":[$rows]}"""
    }

    val AMSTERDAM_BBOX = listOf(4.7, 52.27, 5.1, 52.46)
    val NETHERLANDS_BBOX = listOf(3.3, 50.7, 7.3, 53.6)
    val DELHI_BBOX = listOf(76.8, 28.3, 77.6, 28.9)

    val CENTRAAL = LngLat(4.9003, 52.3791)
    val SCHIPHOL = LngLat(4.7621, 52.3094)
    val UTRECHT = LngLat(5.1104, 52.0894)
    val CONNAUGHT_PLACE = LngLat(77.2167, 28.6315)

    fun region(root: File, id: String, bbox: List<Double>, routing: Boolean = true, name: String = id.replaceFirstChar { it.uppercase() }, features: String? = null): InstalledRegion {
        val dir = File(root, id).apply { mkdirs() }
        val files = buildMap {
            put(PackKind.MAP, PackFile("$id.pmtiles", 7, "0".repeat(64)))
            if (routing) put(PackKind.ROUTING, PackFile("$id-valhalla.tar", 512, "1".repeat(64)))
        }
        for (f in files.values) File(dir, f.name).writeBytes(ByteArray(f.bytes.toInt()))
        // The road-features index (it lists the border gateways, routing/Gateways).
        val withFeatures = if (features == null) files else files + (PackKind.FEATURES to PackFile("$id-features.json", features.length.toLong(), "2".repeat(64)))
        if (features != null) File(dir, "$id-features.json").writeText(features)
        val center = listOf((bbox[0] + bbox[2]) / 2, (bbox[1] + bbox[3]) / 2)
        return InstalledRegion(RegionPack(id, name, bbox, center, "20261128", withFeatures), dir)
    }

    /**
     * The body Ferrostar 0.59.0's Valhalla adapter POSTs (ferrostar/src/routing_adapters/valhalla.rs,
     * `generate_request`), with Orbit's options merged on top, for a start without heading and
     * one break destination. On the phone Ferrostar builds it; this mirror is for JVM tests.
     */
    fun ferrostarValhallaBody(from: LngLat, to: LngLat, options: JSONObject, costing: String = "auto", accuracy: Double = 10.0): String {
        val body = JSONObject()
            .put("format", "osrm")
            .put(
                "filters",
                JSONObject().put("action", "include").put(
                    "attributes",
                    JSONArray(listOf("shape_attributes.speed", "shape_attributes.speed_limit", "shape_attributes.time", "shape_attributes.length")),
                ),
            )
            .put("banner_instructions", true)
            .put("voice_instructions", true)
            .put("costing", costing)
            .put(
                "locations",
                JSONArray()
                    .put(JSONObject().put("lat", from.lat).put("lon", from.lon).put("street_side_tolerance", maxOf(5, accuracy.toInt())))
                    .put(JSONObject().put("lat", to.lat).put("lon", to.lon).put("type", "break")),
            )
        for (k in options.keys()) body.put(k, options.get(k))
        return body.toString()
    }
}
