package org.orbitmaps.app.routing

import org.orbitmaps.app.geo.LngLat
import org.orbitmaps.app.geo.haversine
import uniffi.ferrostar.BoundingBox
import uniffi.ferrostar.DrivingSide
import uniffi.ferrostar.GeographicCoordinate
import uniffi.ferrostar.ManeuverModifier
import uniffi.ferrostar.ManeuverType
import uniffi.ferrostar.Route
import uniffi.ferrostar.RouteStep
import uniffi.ferrostar.SpokenInstruction
import uniffi.ferrostar.VisualInstruction
import uniffi.ferrostar.VisualInstructionContent
import uniffi.ferrostar.Waypoint
import uniffi.ferrostar.WaypointKind
import java.util.UUID

/** Routes and steps for the cross-region tests (Ferrostar's model, built by hand: the parser is Rust). */
object CrossFixtures {
    fun coord(p: LngLat) = GeographicCoordinate(p.lat, p.lon)

    fun banner(type: ManeuverType, text: String = "", trigger: Double = 300.0) = VisualInstruction(
        VisualInstructionContent(text, type, ManeuverModifier.RIGHT, null, emptyList(), emptyList()), null, null, trigger,
    )

    /** A step along [pts] whose banner announces [next]; [speed] m/s gives its time. */
    fun step(pts: List<LngLat>, next: ManeuverType?, name: String = "Road", speed: Double = 20.0, text: String = "", withAnnotations: Boolean = true): RouteStep {
        val d = pts.zipWithNext().sumOf { (a, b) -> haversine(a, b) }
        return RouteStep(
            geometry = pts.map(::coord),
            distance = d,
            duration = d / speed,
            roadName = name,
            exits = emptyList(),
            instruction = text,
            visualInstructions = if (next == null) emptyList() else listOf(banner(next, text)),
            spokenInstructions = if (next == null) emptyList() else listOf(SpokenInstruction(text, null, 200.0, UUID.randomUUID())),
            annotations = if (withAnnotations) pts.zipWithNext().map { (a, b) -> """{"speed":$speed,"distance":${haversine(a, b)}}""" } else emptyList(),
            incidents = emptyList(),
            drivingSide = DrivingSide.LEFT,
            roundaboutExitNumber = null,
        )
    }

    /**
     * What Valhalla answers for one request: the driving steps, the last announcing the arrival, and the zero-length
     * arrive step. [stops] is how many points are in the answer's waypoint list ([withOrigin]: the origin too).
     */
    fun route(
        pts: List<LngLat>,
        steps: List<RouteStep>? = null,
        speed: Double = 20.0,
        withOrigin: Boolean = true,
    ): Route {
        val driving = steps ?: listOf(
            step(pts.take(2), ManeuverType.TURN, "Start Rd", speed, "Turn right onto Main St"),
            step(pts.drop(1), ManeuverType.ARRIVE, "Main St", speed, "Arrive"),
        )
        val end = pts.last()
        val all = driving + step(listOf(end, end), null, "", speed, withAnnotations = false)
        val wp = listOfNotNull(
            if (withOrigin) Waypoint(coord(pts.first()), WaypointKind.BREAK) else null,
            Waypoint(coord(end), WaypointKind.BREAK),
        )
        val lats = pts.map { it.lat }
        val lons = pts.map { it.lon }
        return Route(
            pts.map(::coord),
            BoundingBox(GeographicCoordinate(lats.min(), lons.min()), GeographicCoordinate(lats.max(), lons.max())),
            all.sumOf { it.distance },
            wp,
            all,
        )
    }

    /** [n] points from [from] to [to] in a straight line. */
    fun line(from: LngLat, to: LngLat, n: Int = 4): List<LngLat> =
        (0 until n).map { i -> val t = i.toDouble() / (n - 1); LngLat(from.lon + (to.lon - from.lon) * t, from.lat + (to.lat - from.lat) * t) }
}
