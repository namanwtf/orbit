package org.orbitmaps.app.lanes

import org.json.JSONArray
import org.json.JSONObject
import org.orbitmaps.app.nav.RouteInfo
import uniffi.ferrostar.BoundingBox
import uniffi.ferrostar.DrivingSide
import uniffi.ferrostar.GeographicCoordinate
import uniffi.ferrostar.LaneInfo
import uniffi.ferrostar.ManeuverModifier
import uniffi.ferrostar.ManeuverType
import uniffi.ferrostar.Route
import uniffi.ferrostar.RouteStep
import uniffi.ferrostar.VisualInstruction
import uniffi.ferrostar.VisualInstructionContent
import java.io.File

/**
 * Route fixtures for the lane view (src/test/resources/lanes):
 *
 *  - amsterdam-schiphol-*.json and macau-taipa-*.json: Valhalla 3.9.3's
 *    `valhalla_service` in its command-line mode (the engine valhalla-mobile
 *    wraps) over the region packs' own tile tars, with the exact body
 *    Ferrostar 0.59's Valhalla adapter POSTs plus Orbit's options (the
 *    on-device answer), and the `trace_attributes` request the app sends
 *    for the first route ([RouteExtras.traceRequest]; trimmed to the
 *    requested attributes). First route only, voice instructions and the
 *    speed annotation dropped to keep them small.
 *  - delhi-cp-noida18-online.json: the online FOSSGIS server (Valhalla
 *    3.9.3), Connaught Place → Noida Sector 18, as the web prototype keeps it
 *    (apps/web/src/sample; intersections without lanes were left out there),
 *    with that app's `trace_attributes` (lane counts, no shape indices).
 *  - noida-expressway-left-exit-trace.json: written by hand in the shape of
 *    Valhalla's `trace_attributes` answer to [RouteExtras.traceRequest]
 *    (edges with `end_node.intersecting_edges`), not captured from the
 *    engine: the Noida-Greater Noida Expressway's lanes=3 with an untagged
 *    link leaving left (Valhalla's 1) and the expressway going on with
 *    lanes=2, an on-ramp merging in before it, a driveway off the link.
 *
 * [ferrostarRoute] turns an OSRM answer into Ferrostar's route model the way
 * Ferrostar 0.59's OSRM parser does (routing_adapters/osrm/mod.rs,
 * `from_osrm_and_geom`): the parser itself is Rust and does not load on the
 * JVM, so this mirror is what keeps the tests on real answers.
 */
object LaneFixtures {
    fun text(name: String): String {
        val candidates = listOf(File("src/test/resources/lanes/$name"), File("app/src/test/resources/lanes/$name"))
        return candidates.first { it.isFile }.readText()
    }

    /** Polyline with 6 decimals (Valhalla's OSRM output). */
    fun decode(polyline: String, precision: Int = 6): List<GeographicCoordinate> {
        val out = ArrayList<GeographicCoordinate>()
        var i = 0
        var lat = 0L
        var lon = 0L
        val k = Math.pow(10.0, precision.toDouble())
        while (i < polyline.length) {
            for (part in 0..1) {
                var shift = 0
                var result = 0L
                while (true) {
                    val b = polyline[i++].code - 63
                    result = result or ((b and 0x1f).toLong() shl shift)
                    shift += 5
                    if (b < 0x20) break
                }
                val v = if (result and 1L != 0L) (result shr 1).inv() else result shr 1
                if (part == 0) lat += v else lon += v
            }
            out.add(GeographicCoordinate(lat / k, lon / k))
        }
        return out
    }

    private fun type(s: String?): ManeuverType? = when (s) {
        "turn" -> ManeuverType.TURN
        "new name" -> ManeuverType.NEW_NAME
        "depart" -> ManeuverType.DEPART
        "arrive" -> ManeuverType.ARRIVE
        "merge" -> ManeuverType.MERGE
        "on ramp" -> ManeuverType.ON_RAMP
        "off ramp" -> ManeuverType.OFF_RAMP
        "fork" -> ManeuverType.FORK
        "end of road" -> ManeuverType.END_OF_ROAD
        "continue" -> ManeuverType.CONTINUE
        "roundabout" -> ManeuverType.ROUNDABOUT
        "rotary" -> ManeuverType.ROTARY
        "roundabout turn" -> ManeuverType.ROUNDABOUT_TURN
        "notification" -> ManeuverType.NOTIFICATION
        "exit roundabout" -> ManeuverType.EXIT_ROUNDABOUT
        "exit rotary" -> ManeuverType.EXIT_ROTARY
        else -> null
    }

    private fun modifier(s: String?): ManeuverModifier? = when (s) {
        "uturn" -> ManeuverModifier.U_TURN
        "sharp right" -> ManeuverModifier.SHARP_RIGHT
        "right" -> ManeuverModifier.RIGHT
        "slight right" -> ManeuverModifier.SLIGHT_RIGHT
        "straight" -> ManeuverModifier.STRAIGHT
        "slight left" -> ManeuverModifier.SLIGHT_LEFT
        "left" -> ManeuverModifier.LEFT
        "sharp left" -> ManeuverModifier.SHARP_LEFT
        else -> null
    }

    private fun exitNumbers(content: JSONObject): List<String> {
        val c = content.optJSONArray("components") ?: return emptyList()
        return (0 until c.length()).mapNotNull { c.optJSONObject(it) }.filter { it.optString("type") == "exit-number" }.map { it.optString("text") }
    }

    private fun content(o: JSONObject, lanes: List<LaneInfo>?) = VisualInstructionContent(
        o.optString("text"),
        type(o.optString("type").takeIf { it.isNotEmpty() }),
        modifier(o.optString("modifier").takeIf { it.isNotEmpty() }),
        if (o.has("degrees")) o.getInt("degrees").toUShort() else null,
        lanes,
        exitNumbers(o),
    )

    private fun strings(a: JSONArray?) = if (a == null) emptyList() else (0 until a.length()).map { a.optString(it) }

    /** Ferrostar's model of the first route of an OSRM answer. */
    fun ferrostarRoute(osrm: String): Route {
        val r = JSONObject(osrm).getJSONArray("routes").getJSONObject(0)
        val geometry = decode(r.getString("geometry"))
        val steps = ArrayList<RouteStep>()
        val legs = r.getJSONArray("legs")
        for (l in 0 until legs.length()) {
            val ss = legs.getJSONObject(l).getJSONArray("steps")
            for (i in 0 until ss.length()) {
                val s = ss.getJSONObject(i)
                val banners = s.optJSONArray("bannerInstructions") ?: JSONArray()
                val visuals = (0 until banners.length()).map { b ->
                    val banner = banners.getJSONObject(b)
                    val sub = banner.optJSONObject("sub")
                    val lanes = sub?.optJSONArray("components")?.let { c ->
                        (0 until c.length()).mapNotNull { c.optJSONObject(it) }.filter { it.optString("type") == "lane" }.map {
                            LaneInfo(it.optBoolean("active", false), strings(it.optJSONArray("directions")), it.optString("active_direction").takeIf { d -> d.isNotEmpty() })
                        }.ifEmpty { null }
                    }
                    VisualInstruction(
                        content(banner.getJSONObject("primary"), null),
                        banner.optJSONObject("secondary")?.let { content(it, null) },
                        sub?.let { content(it, lanes) },
                        banner.optDouble("distanceAlongGeometry", 0.0),
                    )
                }
                val maneuver = s.getJSONObject("maneuver")
                steps.add(
                    RouteStep(
                        geometry = decode(s.getString("geometry")),
                        distance = s.optDouble("distance", 0.0),
                        duration = s.optDouble("duration", 0.0),
                        roadName = s.optString("name").takeIf { it.isNotEmpty() },
                        exits = s.optString("exits").takeIf { it.isNotEmpty() }?.split(';')?.map { it.trim() } ?: emptyList(),
                        instruction = maneuver.optString("instruction"),
                        visualInstructions = visuals,
                        spokenInstructions = emptyList(),
                        annotations = null,
                        incidents = emptyList(),
                        drivingSide = when (s.optString("driving_side")) {
                            "left" -> DrivingSide.LEFT
                            "right" -> DrivingSide.RIGHT
                            else -> null
                        },
                        roundaboutExitNumber = if (maneuver.has("exit")) maneuver.getInt("exit").toUByte() else null,
                    ),
                )
            }
        }
        val lats = geometry.map { it.lat }
        val lons = geometry.map { it.lng }
        val bbox = BoundingBox(GeographicCoordinate(lats.min(), lons.min()), GeographicCoordinate(lats.max(), lons.max()))
        return Route(geometry, bbox, r.optDouble("distance", 0.0), emptyList(), steps)
    }

    /** The Amsterdam on-device answer: Ferrostar's route, its [RouteExtras] with the trace's lane counts. */
    fun amsterdam(withExtras: Boolean = true, withTrace: Boolean = true): Triple<Route, RouteInfo, RouteExtras?> =
        load("amsterdam-schiphol-route.json", "amsterdam-schiphol-trace.json", withExtras, withTrace)

    fun macau(withExtras: Boolean = true, withTrace: Boolean = true): Triple<Route, RouteInfo, RouteExtras?> =
        load("macau-taipa-route.json", "macau-taipa-trace.json", withExtras, withTrace)

    private fun load(route: String, trace: String, withExtras: Boolean, withTrace: Boolean): Triple<Route, RouteInfo, RouteExtras?> {
        val json = text(route)
        val r = ferrostarRoute(json)
        val info = RouteInfo(r, 0)
        val extras = if (withExtras) RouteExtras.parse(json).first().let { e -> if (withTrace) e.withLaneCounts(RouteExtras.parseTrace(text(trace))) else e } else null
        return Triple(r, info, extras)
    }
}
