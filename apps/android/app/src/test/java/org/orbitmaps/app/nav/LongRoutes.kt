package org.orbitmaps.app.nav

import org.json.JSONObject
import uniffi.ferrostar.BoundingBox
import uniffi.ferrostar.DrivingSide
import uniffi.ferrostar.GeographicCoordinate
import uniffi.ferrostar.Route
import uniffi.ferrostar.RouteStep

/**
 * A synthetic long drive, shaped like Valhalla's answer for Futian (Shenzhen)
 * to Guangzhou's airport, about 125 km: a point every 21 m, an annotated
 * segment (speed, posted limit, distance) per point, a step every 40 points.
 */
object LongRoutes {
    fun route(seed: Int = 0, points: Int = 6_000, perStep: Int = 40): Route {
        val start = GeographicCoordinate(22.54, 114.05)
        val geom = (0 until points).map { i ->
            val t = i / points.toDouble()
            GeographicCoordinate(start.lat + 0.85 * t + 0.002 * kotlin.math.sin(i / 7.0 + seed), start.lng - 0.75 * t + 0.002 * kotlin.math.cos(i / 9.0))
        }
        val steps = geom.chunked(perStep).map { chunk ->
            val ann = chunk.indices.map { k ->
                JSONObject().put("distance", 21.0).put("duration", 1.2).put("speed", 17.5)
                    .put("maxspeed", JSONObject().put("speed", if (k % 3 == 0) 100 else 60).put("unit", "km/h")).toString()
            }
            RouteStep(
                geometry = chunk, distance = 21.0 * chunk.size, duration = 1.2 * chunk.size, roadName = "G4 Expressway", exits = emptyList(), instruction = "Continue",
                visualInstructions = emptyList(), spokenInstructions = emptyList(), annotations = ann, incidents = emptyList(),
                drivingSide = DrivingSide.RIGHT, roundaboutExitNumber = null,
            )
        }
        return Route(geometry = geom, bbox = BoundingBox(geom.first(), geom.last()), distance = 21.0 * points, waypoints = emptyList(), steps = steps)
    }
}
