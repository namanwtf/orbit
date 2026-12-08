package org.orbitmaps.app.location.roads

import org.orbitmaps.app.geo.LngLat
import org.orbitmaps.app.geo.cumulative
import org.orbitmaps.app.geo.haversine
import org.orbitmaps.app.geo.pointAlong
import org.orbitmaps.app.location.fusion.Fix
import org.orbitmaps.app.location.fusion.RouteLine
import org.orbitmaps.app.location.fusion.Scenarios
import java.util.Random

/**
 * Small synthetic road layouts and fix traces for the road-choice replay tests:
 * Delhi NCR, left-hand traffic, a main road with its service road beside it
 * and slip roads between them, a flyover with the road below it. Positions are
 * given in metres east and north of [ORIGIN].
 */
object RoadScenes {
    val ORIGIN: LngLat = Scenarios.DELHI

    fun at(east: Double, north: Double): LngLat = Scenarios.offset(ORIGIN, east, north)

    /** A polyline through (east, north) corners, with a vertex at least every [step] metres. */
    fun line(vararg corners: Pair<Double, Double>, step: Double = 25.0): List<LngLat> {
        val out = ArrayList<LngLat>()
        for (i in corners.indices) {
            val (e, n) = corners[i]
            if (i == 0) {
                out.add(at(e, n))
                continue
            }
            val (e0, n0) = corners[i - 1]
            val len = Math.hypot(e - e0, n - n0)
            val k = maxOf(1, Math.ceil(len / step).toInt())
            for (j in 1..k) out.add(at(e0 + (e - e0) * j / k, n0 + (n - n0) * j / k))
        }
        return out
    }

    /** The service road lies this far west of the main road (the left in left-hand traffic). */
    const val SERVICE_W = -20.0

    /** Northbound main road, -500 m to 3 km. */
    val MAIN = line(0.0 to -500.0, 0.0 to 3000.0)

    /** Its service road, 20 m to the west. */
    val SERVICE = line(SERVICE_W to -500.0, SERVICE_W to 3000.0)

    /** Main road, then the slip road (1000 m to 1100 m) down to the service road. */
    val MAIN_TO_SERVICE = line(0.0 to -500.0, 0.0 to 1000.0, SERVICE_W to 1100.0, SERVICE_W to 3000.0)

    /** Service road, then the slip road (1000 m to 1100 m) up onto the main road. */
    val SERVICE_TO_MAIN = line(SERVICE_W to -500.0, SERVICE_W to 1000.0, 0.0 to 1100.0, 0.0 to 3000.0)

    /** Southbound main road (the other direction), 3 km down to -500 m, on its own carriageway 0 m east. */
    val MAIN_SOUTH = line(0.0 to 3000.0, 0.0 to -500.0)

    /** Its service road 20 m to the east (on the left going south). */
    val SERVICE_SOUTH = line(-SERVICE_W to 3000.0, -SERVICE_W to -500.0)

    /** Southbound main road, then the slip road (2000 m to 1900 m) onto the service road. */
    val MAIN_TO_SERVICE_SOUTH = line(0.0 to 3000.0, 0.0 to 2000.0, -SERVICE_W to 1900.0, -SERVICE_W to -500.0)

    /** A flyover's deck down the middle (0 m east), the ground road under it 12 m to the west. */
    const val GROUND_W = -12.0

    /** The ground road, northbound, running on under the flyover. */
    val GROUND = line(GROUND_W to -500.0, GROUND_W to 3000.0)

    /** The ground road, then the ramp (1000 m to 1150 m) up onto the deck. */
    val GROUND_TO_DECK = line(GROUND_W to -500.0, GROUND_W to 1000.0, 0.0 to 1150.0, 0.0 to 3000.0)

    /** The deck runs from 1150 m to 2500 m. */
    val DECK_FROM = 1150.0
    val DECK_TO = 2500.0

    /** Eastbound road crossing under a northbound flyover at 1000 m north. */
    val CROSSING = line(-1500.0 to 1000.0, 1500.0 to 1000.0)

    /** The northbound flyover over it, no junction between the two. */
    val FLYOVER_NORTH = line(0.0 to -500.0, 0.0 to 2500.0)

    fun path(id: String, points: List<LngLat>, onRoute: Boolean = false, parts: (RouteLine) -> List<RoadPart> = { emptyList() }): RoadPath {
        val l = RouteLine(points, cumulative(points))
        return RoadPath(id, l, onRoute, parts(l))
    }

    /** The route along [points] (a navigated route), with [parts] along it. */
    fun route(points: List<LngLat>, parts: (RouteLine) -> List<RoadPart> = { emptyList() }): RoadPath = path(RoadPath.ROUTE_ID, points, true, parts)

    /**
     * [parts] given by metres north ([NorthPart]) placed along [l] (the layouts above run north or
     * south); a part [l] does not reach is left out.
     */
    fun partsNorth(l: RouteLine, vararg parts: NorthPart): List<RoadPart> = parts.mapNotNull { p ->
        val a = alongNorth(l, p.fromNorth)
        val b = alongNorth(l, p.toNorth)
        p.part.copy(startM = minOf(a, b), endM = maxOf(a, b)).takeIf { it.endM - it.startM > 0.5 }
    }

    /** A part from [fromNorth] to [toNorth] metres north. */
    data class NorthPart(val fromNorth: Double, val toNorth: Double, val part: RoadPart)

    /** Along [l] at the point level with [n] metres north (clamped onto [l]). */
    fun alongNorth(l: RouteLine, n: Double): Double {
        var best = 0.0
        var bestD = Double.MAX_VALUE
        var d = 0.0
        while (d <= l.length) {
            val diff = Math.abs(north(l.pointAt(d)) - n)
            if (diff < bestD) {
                bestD = diff
                best = d
            }
            d += 1.0
        }
        return best
    }

    /** The stretch of [points] between the nearest points to [from] and [to]: what a match of a trail returns. */
    fun clip(points: List<LngLat>, from: LngLat, to: LngLat): List<LngLat> {
        val cum = cumulative(points)
        val l = RouteLine(points, cum)
        val a = l.project(from)!!.along
        val b = l.project(to, a, 1_000.0)!!.along
        if (b <= a + 1) return listOf(l.pointAt(a), l.pointAt(a + 1))
        val out = ArrayList<LngLat>()
        out.add(pointAlong(points, cum, a).first)
        for (i in points.indices) if (cum[i] > a && cum[i] < b) out.add(points[i])
        out.add(pointAlong(points, cum, b).first)
        return out
    }

    /**
     * A drive along [truth] from [fromM] to [toM] metres at [speedMps], one fix a second from
     * [startMs]: each fix [noiseM]-ish off the true position ([Scenarios.jitter], deterministic per
     * [seed]) plus a steady [biasEastM] / [biasNorthM] (a GPS that sits to one side), reporting
     * [accuracyM], the Doppler speed and the course along the road (±2°).
     */
    fun drive(
        truth: List<LngLat>,
        fromM: Double,
        toM: Double,
        speedMps: Double = 16.0,
        noiseM: Double = 15.0,
        seed: Long = 1,
        accuracyM: Double = 15.0,
        biasEastM: Double = 0.0,
        biasNorthM: Double = 0.0,
        startMs: Long = 1_000_000L,
    ): List<Pair<Fix, LngLat>> {
        val rnd = Random(seed)
        val l = RouteLine(truth, cumulative(truth))
        val out = ArrayList<Pair<Fix, LngLat>>()
        var d = fromM
        var t = startMs
        while (d <= toM) {
            val real = l.pointAt(d)
            val seen = Scenarios.offset(Scenarios.jitter(rnd, real, noiseM), biasEastM, biasNorthM)
            val course = (l.bearingAt(d, 10.0) + rnd.nextGaussian() * 2 + 360) % 360
            out.add(Fix(seen, t, accuracyM, speedMps, course, 5.0) to real)
            d += speedMps
            t += 1_000
        }
        return out
    }

    /** Metres north of [ORIGIN] (the layouts' running distance). */
    fun north(p: LngLat): Double = (p.lat - ORIGIN.lat) * 6_371_008.8 * Math.PI / 180

    /** Distance from [p] to the polyline [points]. */
    fun distanceTo(points: List<LngLat>, p: LngLat): Double = RouteLine(points, cumulative(points)).project(p)!!.offsetM

    fun near(a: LngLat, b: LngLat, m: Double): Boolean = haversine(a, b) <= m
}
