package org.orbitmaps.app.guidance

import org.orbitmaps.app.features.RoadFeature
import org.orbitmaps.app.geo.LngLat
import org.orbitmaps.app.lanes.Brunnels
import org.orbitmaps.app.lanes.JunctionBranch
import org.orbitmaps.app.lanes.JunctionLaneCounts
import org.orbitmaps.app.lanes.LaneClosures
import org.orbitmaps.app.lanes.RoadRun
import org.orbitmaps.app.lanes.RoadRuns
import org.orbitmaps.app.lanes.RouteExtras
import org.orbitmaps.app.lanes.RouteLanes
import org.orbitmaps.app.nav.Lane
import org.orbitmaps.app.nav.Maneuver
import org.orbitmaps.app.nav.SpeedLimit
import org.orbitmaps.app.packs.RegionPack
import org.orbitmaps.app.search.PlaceDensity
import org.orbitmaps.guidance.Countries
import org.orbitmaps.guidance.SpeedUnit
import org.orbitmaps.guidance.UnitSystem
import org.orbitmaps.guidance.junction.JunctionEdge
import org.orbitmaps.guidance.junction.JunctionInput
import org.orbitmaps.guidance.junction.JunctionSchematic
import org.orbitmaps.guidance.junction.JunctionSchematics
import org.orbitmaps.guidance.lanes.LaneGuidance
import org.orbitmaps.guidance.lanes.LaneQuery
import org.orbitmaps.guidance.lanes.LaneStrip
import org.orbitmaps.guidance.phrasing.EnglishPhrasebook
import org.orbitmaps.guidance.phrasing.EverydayLandmarks
import org.orbitmaps.guidance.phrasing.FeatureLandmarks
import org.orbitmaps.guidance.phrasing.Instruction
import org.orbitmaps.guidance.phrasing.InstructionBuilder
import org.orbitmaps.guidance.phrasing.ManeuverKind
import org.orbitmaps.guidance.phrasing.Phrasebook
import org.orbitmaps.guidance.phrasing.RoadKind
import org.orbitmaps.guidance.speed.RoadClass
import org.orbitmaps.guidance.speed.SpeedLimits
import uniffi.ferrostar.DrivingSide
import uniffi.ferrostar.Route
import uniffi.ferrostar.RouteStep
import kotlin.math.cos
import kotlin.math.sin
import org.orbitmaps.guidance.DrivingSide as GDrivingSide
import org.orbitmaps.guidance.LngLat as GLngLat
import org.orbitmaps.guidance.phrasing.Maneuver as GManeuver

/**
 * A junction view for the HUD: guidance-core's normalized schematic (heading-up
 * vector paths in a unit box) for a fork or motorway exit ahead, or for another
 * maneuver at a junction whose other roads the map data knows.
 *
 * @property branchesInferred the roads the route does not take were not in the
 *   route data and are drawn where such a junction usually has them (straight
 *   on at an exit, the other side at a fork); draw them muted.
 * @property branchHeadings compass directions (degrees) the junction's other
 *   roads leave in, from the map data; empty when [branchesInferred].
 * @property split a fork or exit: the card shows it all through its window.
 *   Otherwise (a turn) it is only what the map data says about the junction:
 *   the card shows for a turn that needs a picture, drawn from the route's own
 *   path with these roads beside it, and with [branchHeadings] empty no other
 *   road a car can take meets the route there.
 */
data class JunctionView(
    val schematic: JunctionSchematic,
    val branchesInferred: Boolean,
    val branchHeadings: List<Double> = emptyList(),
    val split: Boolean = true,
)

/**
 * Optional source of OSM tags for the road before a maneuver (`lanes`,
 * `turn:lanes`, `oneway`, `highway`), for lane inference where the router's
 * banner has no lane list. Ferrostar's route model does not carry OSM tags,
 * so the app has no source of them; lane counts at splits come instead from
 * the on-device trace ([LaneEstimates], [GuidedStep.estimatedLanes]).
 */
fun interface ApproachTags {
    fun forStep(stepIndex: Int): Map<String, String>?
}

/** The guidance for one route step: the maneuver at the step's end, as guidance-core sees it. */
data class GuidedStep(
    val maneuver: GManeuver,
    val drivingSide: GDrivingSide,
    /** Country the maneuver lies in (rules for speed limits and signs), null if unknown. */
    val country: String?,
    /** The step is driven on a slip road (it starts with an on/off ramp). */
    val onLink: Boolean,
    /** Distance from the route start to this step's maneuver, m. */
    val maneuverAlong: Double,
    val junction: JunctionView?,
    /**
     * Estimated lanes at the split this maneuver takes, from the lane counts at
     * the junction ([LaneEstimates]); used only when the router has no lanes for it.
     */
    val estimatedLanes: LaneStrip? = null,
)

/**
 * Everything guidance-core adds to one route, computed once per route (and
 * again after a reroute), not per GPS fix:
 *
 *  - English instructions for the turn card and the voice, in the driver's
 *    units, with lane advice, "then" and landmarks from the pack's road
 *    features ([instruction]);
 *  - a speed limit where OSM has no `maxspeed`, inferred from the country's
 *    default rules, the road class and urban/rural context ([inferredLimit]);
 *  - the lane strip model, from the banner's lanes or, at a split the router
 *    has no lanes for, estimated from the lane counts at the junction
 *    ([lanes], [LaneEstimates]);
 *  - junction schematics for forks and exits, and the other roads at any
 *    junction the on-device trace describes ([GuidedStep.junction]).
 *
 * Per-fix calls are lookups plus a few string operations.
 */
class RouteGuidance private constructor(
    /** The Ferrostar route this guidance belongs to (compared by identity after reroutes). */
    val route: Route,
    val steps: List<GuidedStep>,
    val units: UnitSystem,
    private val density: PlaceDensity,
    private val approachTags: ApproachTags?,
    private val regions: List<RegionPack>,
    /** Lanes a car may not use, from the pack's `lane_closed` rows (empty without them). */
    val laneClosures: LaneClosures = LaneClosures.NONE,
    /** "Then …" when the next maneuver follows within this distance (the travel mode's, `TravelMode.thenWindowM`). */
    val thenWindowM: Double = THEN_WINDOW_M,
    /** The language of the turn card and spoken prompts; English by default (the app's fallback). */
    private val phrasebook: Phrasebook = EnglishPhrasebook,
) {
    private val phrases = InstructionBuilder(units, phrasebook)

    /** The banner's lanes for the maneuver ending step [i], the ones a car may not use marked closed (and not valid). */
    fun closedLanes(i: Int, banner: List<Lane>): List<Lane> = if (banner.size < 2) banner else laneClosures.applyBanner(i, banner)

    /** Index into [steps] of the current step, from Ferrostar's remaining steps. */
    fun stepIndex(remainingSteps: Int): Int = (steps.size - remainingSteps).coerceIn(0, (steps.size - 1).coerceAtLeast(0))

    fun step(i: Int): GuidedStep? = steps.getOrNull(i)

    /** The kind of the road the maneuver ending step [i] leads onto, for a road with no name ([RoadKinds]). */
    fun roadKind(i: Int): RoadKind? = steps.getOrNull(i)?.maneuver?.roadKind

    /**
     * Turn card and voice text for the maneuver at the end of step [i], at
     * [distance] metres from it. [lanes] is the strip the HUD shows, so the
     * spoken lane advice matches the picture; estimated lanes
     * ([LaneEstimates.isEstimate]) are drawn but never spoken, as a guess is
     * not said as fact. [distance] null gives the at-the-maneuver form
     * ("Turn left", no distance).
     */
    fun instruction(i: Int, distance: Double?, lanes: LaneStrip?, nextStepLength: Double?): Instruction? {
        val s = steps.getOrNull(i) ?: return null
        val then = thenFor(i, nextStepLength)
        val said = (lanes ?: s.maneuver.lanes)?.takeUnless(LaneEstimates::isEstimate)
        // Guidance text is an extra: if phrasing fails, the HUD falls back to the
        // router's own text instead of taking navigation down.
        return runCatching { phrases.build(s.maneuver.copy(lanes = said), distance, then) }.getOrNull()
    }

    /**
     * The maneuver for "Then …" after the one ending step [i]: the next one when it comes within
     * [thenWindowM]. Never around an arrival: nothing follows "You have arrived", and the
     * destination is not a "then" ("Turn right. Then your destination is ahead" reads as a muddle;
     * the arrival gets its own prompt). Nor the roundabout's own exit after its entry, as on the
     * turn card ([Maneuver.chainsThen]).
     */
    fun thenFor(i: Int, nextStepLength: Double?): GManeuver? {
        val s = steps.getOrNull(i) ?: return null
        if (s.maneuver.kind == ManeuverKind.ARRIVE) return null
        val next = steps.getOrNull(i + 1)?.takeIf { nextStepLength != null && nextStepLength < thenWindowM }?.maneuver ?: return null
        if (!Maneuver.chainsThen(Maneuver.bannerType(route.steps.getOrNull(i)), Maneuver.bannerType(route.steps.getOrNull(i + 1)))) return null
        return next.takeIf { it.kind != ManeuverKind.ARRIVE }
    }

    /**
     * Lane strip for the maneuver ending step [i]: the router's lanes when the
     * banner has two or more, else the estimate at a split from the lane
     * counts at the junction ([GuidedStep.estimatedLanes]), else
     * guidance-core's conservative inference from the approach road's tags
     * when a tag source is available, else null. Both guesses are
     * [org.orbitmaps.guidance.lanes.LaneSource.INFERRED].
     */
    fun lanes(i: Int, banner: List<Lane>): LaneStrip? {
        val s = steps.getOrNull(i) ?: return null
        if (banner.size >= 2) {
            return LaneStrip.fromRouter(
                indications = banner.map { it.indications },
                valid = banner.map { it.valid },
                validIndication = banner.map { it.validIndication },
                drivingSide = s.drivingSide,
            )
        }
        s.estimatedLanes?.let { return it }
        val tags = approachTags?.forStep(i) ?: return null
        val dir = s.maneuver.direction ?: return null
        return LaneGuidance.infer(
            LaneQuery(
                approachTags = tags,
                maneuver = dir,
                drivingSide = s.drivingSide,
                exitIsLink = s.maneuver.kind == ManeuverKind.OFF_RAMP,
                isRoundabout = s.maneuver.kind == ManeuverKind.ROUNDABOUT,
                next = steps.getOrNull(i + 1)?.maneuver?.direction,
            ),
        )
    }

    private var lastKey: String? = null
    private var lastLimit: SpeedLimit? = null

    /**
     * A speed limit for the segment being driven when the route has none
     * tagged: guidance-core's default for the country and the road class, in
     * or out of a built-up area. With [road] (the edge under the car from the
     * route's on-device trace, [RoadRun]) the class is Valhalla's own and
     * built-up comes from its road density or the pack's place density at
     * [position] ([RoadContext.builtUp]); without it the class is guessed from
     * Valhalla's expected speed and built-up is the place density alone. Null
     * when the segment has a posted limit or is unlimited, the country is
     * unknown, or the result is too unsure to show.
     */
    fun inferredLimit(annotation: SegmentAnnotation, stepIndex: Int, position: LngLat, road: RoadRun? = null): SpeedLimit? {
        if (!annotation.needsInference) return null
        val s = steps.getOrNull(stepIndex)
        val places = density.isUrban(position)
        val roadClass = road?.let { RoadContext.fromValhalla(it.roadClass, it.use) }
        val roadsUrban = RoadContext.urbanByDensity(road?.density)
        val key = "$stepIndex|${annotation.expectedKmh?.toInt()}|$places|$roadClass|${road?.use}|$roadsUrban"
        if (key == lastKey) return lastLimit
        val country = s?.country ?: CountryLocator.resolve(null, position, regions)
        val urban = RoadContext.builtUp(roadsUrban, places)
        val result = when {
            country == null -> null
            // The edge's own class; a slip road only where the edge is one.
            roadClass != null -> inferLimit(country, roadClass, annotation.expectedKmh, onLink = road?.use == "ramp", urban = urban)
            else -> inferLimit(country, annotation.expectedKmh, s?.onLink == true, urban)
        }
        lastKey = key
        lastLimit = result
        return result
    }

    companion object {
        /** Show "Then …" when the following maneuver comes within this distance (by car). */
        const val THEN_WINDOW_M = 300.0

        /** Inferred limits below this confidence are not shown at all. */
        const val MIN_SHOWN_CONFIDENCE = 0.15

        /** Junction views are built for forks and exits only, as junction-enlargement views are. */
        private val JUNCTION_KINDS = setOf(ManeuverKind.KEEP, ManeuverKind.OFF_RAMP)

        fun inferLimit(country: String, expectedKmh: Double?, onLink: Boolean, densityUrban: Boolean?): SpeedLimit? {
            val road = RoadContext.guessRoad(expectedKmh, onLink, densityUrban) ?: return null
            val urban = RoadContext.isUrban(densityUrban, expectedKmh, road.roadClass)
            return shown(SpeedLimits.infer(country, road.roadClass, urban, road.tags), road.confidence)
        }

        /**
         * The estimated limit for a road whose class is known, the one map matching
         * put the car on (free drive: [RoadContext.fromValhalla] of the matched edge).
         * Built-up or not from [urban] when known (Valhalla's road density on the edge,
         * [RoadContext.urbanByDensity]), else from Valhalla's expected speed on it
         * ([RoadContext.urbanBySpeed]). Without a known class, the class is guessed
         * from the speed as on a route.
         */
        fun inferLimit(country: String, roadClass: RoadClass?, expectedKmh: Double?, onLink: Boolean, urban: Boolean? = null): SpeedLimit? {
            if (roadClass == null) return inferLimit(country, expectedKmh, onLink, urban)
            val builtUp = urban ?: RoadContext.urbanBySpeed(roadClass, expectedKmh) ?: RoadContext.isUrban(null, expectedKmh, roadClass)
            val road = RoadGuess(roadClass, onLink, 1.0)
            return shown(SpeedLimits.infer(country, roadClass, builtUp, road.tags), road.confidence)
        }

        private fun shown(limit: org.orbitmaps.guidance.speed.SpeedLimit, roadConfidence: Double): SpeedLimit? {
            val value = limit.value ?: return null
            val confidence = limit.confidence * roadConfidence
            if (confidence < MIN_SHOWN_CONFIDENCE) return null
            return SpeedLimit(value, if (limit.unit == SpeedUnit.MPH) "mph" else "km/h", inferred = true, confidence = confidence)
        }

        /** guidance-core's distance units from the app's unit choice and the device's country. */
        fun unitsFor(imperial: Boolean, deviceCountry: String): UnitSystem = when {
            !imperial -> UnitSystem.METRIC
            Countries.unitSystem(deviceCountry) == UnitSystem.IMPERIAL_UK -> UnitSystem.IMPERIAL_UK
            else -> UnitSystem.IMPERIAL_US
        }

        /**
         * Precomputes the guidance for [route].
         *
         * @param declaredCountry a country that applies to the whole route, when the caller knows one.
         * @param regions the installed region packs: each step takes the country its
         *   region declares (packs.json "country") when its maneuver lies in that
         *   region's box, else [CountryLocator]'s box table decides.
         * @param features the pack's road features near the route, for landmarks.
         * @param thenWindowM "Then …" only when the next maneuver follows within this distance.
         * @param junctionLanes lane counts and other roads at the route's junctions, for
         *   estimated lanes at splits and the roads on the junction card; by default those
         *   of the route's on-device trace ([RouteExtras.junctions]), none for routes
         *   fetched online by Ferrostar itself.
         * @param roads the roads along the route and [brunnels] its bridges and tunnels, to name
         *   a road with no name by its kind ([RoadKinds]); by default those of the same trace.
         */
        fun build(
            route: Route,
            units: UnitSystem,
            declaredCountry: String? = null,
            density: PlaceDensity = PlaceDensity.EMPTY,
            features: List<RoadFeature> = emptyList(),
            approachTags: ApproachTags? = null,
            regions: List<RegionPack> = emptyList(),
            laneClosures: LaneClosures = LaneClosures.NONE,
            streetLandmarks: List<RoadFeature> = emptyList(),
            landmarksOn: Boolean = true,
            thenWindowM: Double = THEN_WINDOW_M,
            // The turn card and spoken prompts use this language; English by default (a pure
            // default, so tests get English without touching the device locale). The app's
            // callers pass Phrasebooks.of(Locale.getDefault().language) so guidance follows
            // the language setting (ui/AppLocale sets Locale.getDefault); English is the fallback.
            phrasebook: Phrasebook = EnglishPhrasebook,
            junctionLanes: JunctionLaneCounts? = RouteExtras.of(route)?.junctions,
            roads: RoadRuns? = RouteExtras.of(route)?.roads,
            brunnels: Brunnels? = RouteExtras.of(route)?.brunnels,
        ): RouteGuidance {
            val line = route.geometry.map { GLngLat(it.lng, it.lat) }
            val everyday = if (landmarksOn) StreetLandmarks.candidates(streetLandmarks) else emptyList()
            val landmarks = if (!landmarksOn || features.isEmpty()) null else FeatureLandmarks(features.map { listOf(it.kind, it.position.lon, it.position.lat, it.label) })
            val steps = ArrayList<GuidedStep>(route.steps.size)
            // The trace's junctions count only when it matched the route's own line point for point.
            val nodes = junctionLanes?.takeIf { route.geometry.size >= 2 && it.lastIndex == route.geometry.size - 1 }
            val ends = if (nodes != null) RouteLanes.stepEnds(route, route.geometry.size) else null
            var along = 0.0
            var prevKind: ManeuverKind? = null
            for ((i, step) in route.steps.withIndex()) {
                along += step.distance
                val end = step.geometry.lastOrNull()?.let { LngLat(it.lng, it.lat) }
                val country = CountryLocator.resolve(declaredCountry, end, regions)
                val side = when (step.drivingSide) {
                    DrivingSide.LEFT -> GDrivingSide.LEFT
                    DrivingSide.RIGHT -> GDrivingSide.RIGHT
                    null -> country?.let(Countries::drivingSide) ?: GDrivingSide.RIGHT
                }
                var m = maneuverOf(step, route.steps.getOrNull(i + 1))
                if (landmarks != null && m.kind != ManeuverKind.ARRIVE && m.kind != ManeuverKind.DEPART) {
                    landmarks.landmarkFor(line, along, m.direction?.side ?: 0)?.let { m = m.copy(landmark = it) }
                }
                // Named street landmarks ("after the HDFC Bank"): not at ramps, exits or on fast roads.
                if (everyday.isNotEmpty() && EverydayLandmarks.allowedAt(m.kind, step.distance, step.duration)) {
                    EverydayLandmarks.pick(line, along, everyday, m.direction?.side ?: 0)?.let { m = m.copy(landmark = it) }
                }
                val node = if (nodes != null && ends != null) nodes.at(ends[i]) else null
                val branches = node?.branches.orEmpty()
                // The trace has the junction's nodes and none at this one: no other road a car can take meets it.
                val bare = nodes != null && node == null
                val split = m.kind in JUNCTION_KINDS
                // Forks and exits always (the other branch guessed when the map data has none); any
                // other maneuver only where the map data knows the junction: its real roads, or that
                // it has none (a roundabout's node is its entry, not its exits, so not those).
                val junction = when {
                    m.kind == ManeuverKind.ARRIVE || m.kind == ManeuverKind.DEPART -> null
                    split || branches.isNotEmpty() -> runCatching { junctionView(step, route.steps.getOrNull(i + 1), m, branches, split) }.getOrNull()
                    bare && m.kind != ManeuverKind.ROUNDABOUT && m.kind != ManeuverKind.ROUNDABOUT_EXIT ->
                        runCatching { junctionView(step, route.steps.getOrNull(i + 1), m, split = false, bare = true) }.getOrNull()
                    else -> null
                }
                steps.add(
                    GuidedStep(
                        maneuver = m,
                        drivingSide = side,
                        country = country,
                        onLink = prevKind == ManeuverKind.ON_RAMP || prevKind == ManeuverKind.OFF_RAMP,
                        maneuverAlong = along,
                        junction = junction,
                    ),
                )
                prevKind = m.kind
            }
            // Estimated lanes at splits, from the lane counts the on-device trace found at each junction.
            val estimates = LaneEstimates.forRoute(route, steps.map { it.maneuver }, steps.map { it.drivingSide }, junctionLanes)
            for (i in steps.indices) estimates.getOrNull(i)?.let { steps[i] = steps[i].copy(estimatedLanes = it) }
            // A road with no name named by its kind ("onto the service road", "up the flyover"), from the same trace.
            val kinds = runCatching { RoadKinds.forRoute(route, steps.map { it.maneuver }, roads, brunnels) }.getOrNull().orEmpty()
            for (i in steps.indices) kinds.getOrNull(i)?.let { steps[i] = steps[i].copy(maneuver = steps[i].maneuver.copy(roadKind = it)) }
            return RouteGuidance(route, steps, units, density, approachTags, regions, laneClosures, thenWindowM, phrasebook)
        }

        /**
         * The maneuver at the end of [step], from its banner (the same content the
         * turn card shows): type and modifier, road, signposted destination, exit
         * number, roundabout exit and arrival side.
         */
        fun maneuverOf(step: RouteStep, next: RouteStep?): GManeuver {
            val visual = step.visualInstructions.firstOrNull()
            val primary = visual?.primaryContent ?: return GManeuver(ManeuverKind.ARRIVE)
            val type = Maneuver.typeName(primary.maneuverType)
            val modifier = Maneuver.modifierName(primary.maneuverModifier)
            val base = GManeuver.fromOsrm(
                type = type,
                modifier = modifier,
                // On an unnamed road Valhalla fills the road slot with its whole sentence
                // ("Take the exit on the right.") or the maneuver phrase itself ("Bear left");
                // neither is a name, so the next step's road is used, else none: the turn
                // card's rule (Maneuver.bannerRoad).
                roadName = Maneuver.bannerRoad(primary.text, next?.roadName),
                towards = visual.secondaryContent?.text?.takeIf { it.isNotBlank() },
                exitNumber = if (type == "off ramp") primary.exitNumbers.firstOrNull() else null,
                // The count is on the step that starts at the roundabout entry ([next]), not on [step].
                roundaboutExit = if (type == "roundabout" || type == "rotary") {
                    Maneuver.roundaboutExit(primary, next) ?: primary.exitNumbers.firstOrNull()?.toIntOrNull()
                } else {
                    null
                },
            )
            return if (base.kind == ManeuverKind.ARRIVE) base.copy(arrivalSide = base.direction?.side ?: 0) else base
        }

        /**
         * A schematic for the junction at the end of [step]. With [branches]
         * (the junction's other roads a car can leave by, from the route's
         * on-device trace) they are drawn at their real angles. Without them
         * the route data has only the route's own geometry, so at a fork or
         * exit the branch not taken is drawn where it usually is: straight on
         * at an exit, mirrored at a fork ([JunctionView.branchesInferred]).
         * [bare]: the map data says no other road a car can take meets the
         * route here (a view with no branches). Null when there is nothing to draw.
         */
        fun junctionView(
            step: RouteStep,
            next: RouteStep?,
            m: GManeuver,
            branches: List<JunctionBranch> = emptyList(),
            split: Boolean = true,
            bare: Boolean = false,
        ): JunctionView? {
            val routeIn = step.geometry.map { GLngLat(it.lng, it.lat) }
            val routeOut = next?.geometry?.map { GLngLat(it.lng, it.lat) } ?: return null
            if (routeIn.size < 2 || routeOut.size < 2) return null
            val center = routeIn.last()
            fun stub(headingDeg: Double, lanes: Int? = null, link: Boolean = false) =
                JunctionEdge(listOf(center, offset(center, headingDeg, 60.0), offset(center, headingDeg, 150.0)), lanes, link)
            val others = if (branches.isNotEmpty()) {
                // Only where the road leaves the node is known: each is drawn straight on from there.
                branches.map { stub(it.headingDeg, it.lanes.takeIf { n -> n > 0 }, it.isLink) }
            } else if (bare && !split) {
                emptyList()
            } else {
                if (!split) return null
                val heading = bearingDeg(routeIn[routeIn.size - 2], center)
                val side = m.direction?.side ?: 0
                if (side == 0) return null
                val branchHeading = when (m.kind) {
                    ManeuverKind.OFF_RAMP -> heading
                    else -> heading - side * BRANCH_SPREAD_DEG
                }
                listOf(stub(branchHeading))
            }
            val schematic = JunctionSchematics.build(
                JunctionInput(
                    center = center,
                    routeIn = routeIn,
                    routeOut = routeOut,
                    others = others,
                    routeOutIsLink = m.kind == ManeuverKind.OFF_RAMP,
                    routeOutName = m.roadName,
                ),
            ) ?: return null
            val real = branches.isNotEmpty() || (bare && !split)
            return JunctionView(schematic, branchesInferred = !real, branchHeadings = if (real) branches.map { it.headingDeg } else emptyList(), split = split)
        }

        private const val BRANCH_SPREAD_DEG = 20.0

        private fun bearingDeg(a: GLngLat, b: GLngLat): Double {
            val dx = (b.lon - a.lon) * cos(Math.toRadians((a.lat + b.lat) / 2))
            val dy = b.lat - a.lat
            return Math.toDegrees(kotlin.math.atan2(dx, dy))
        }

        private fun offset(p: GLngLat, headingDeg: Double, meters: Double): GLngLat {
            val h = Math.toRadians(headingDeg)
            val dLat = meters * cos(h) / 111_320.0
            val dLon = meters * sin(h) / (111_320.0 * cos(Math.toRadians(p.lat)))
            return GLngLat(p.lon + dLon, p.lat + dLat)
        }
    }
}
