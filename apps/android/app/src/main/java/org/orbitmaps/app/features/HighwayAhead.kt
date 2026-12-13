package org.orbitmaps.app.features

/** A stretch of the route on a motorway or expressway, in the route line's metres. */
data class RoadStretch(val start: Double, val end: Double) {
    val length: Double get() = end - start

    operator fun contains(at: Double): Boolean = at >= start && at < end
}

/** A piece of the route with one expected speed (km/h), in the route line's metres. */
data class SpeedPiece(val start: Double, val end: Double, val kmh: Double)

/**
 * Where the route runs on a motorway or expressway. Ferrostar's route model
 * carries no OSM road class, so a stretch is where Valhalla's expected speed
 * stays at motorway or trunk speeds ([FAST_KMH]), with short slow pieces
 * bridged (toll plazas, tunnels, works) and cut where the route takes an
 * exit or turns off ([LEAVES], from the route's maneuvers). "This road" ends
 * at the first such exit: a motorway-to-motorway interchange taken by a
 * ramp starts a new stretch; a fork that keeps you on the motorway does not.
 * Built once per route.
 */
class HighwayProfile(val stretches: List<RoadStretch>) {

    /** The stretch the car is on at [travelled] m, or null off the motorway. */
    fun at(travelled: Double): RoadStretch? = stretches.firstOrNull { travelled in it }

    companion object {
        /** Expected speed from which a piece of route counts as motorway or expressway. */
        const val FAST_KMH = 70.0

        /** Slower pieces up to this long between fast ones stay part of the road (toll plaza, tunnel, works). */
        const val BRIDGE_M = 1_500.0

        /** Shorter fast pieces are not a motorway stretch (a fast arterial between lights). */
        const val MIN_STRETCH_M = 2_000.0

        /** Maneuvers (OSRM vocabulary, see nav/Maneuver) that take the route off the road it is on. */
        val LEAVES = setOf("off ramp", "turn", "end of road", "roundabout", "rotary", "roundabout turn", "arrive")

        val EMPTY = HighwayProfile(emptyList())

        /**
         * @param pieces the route in order, with expected speeds.
         * @param exits where the route leaves the road it is on (maneuver positions, line metres).
         */
        fun build(pieces: List<SpeedPiece>, exits: List<Double>): HighwayProfile {
            val fast = ArrayList<RoadStretch>()
            for (p in pieces) {
                if (p.kmh < FAST_KMH || p.end <= p.start) continue
                val last = fast.lastOrNull()
                if (last != null && p.start - last.end <= 1.0) fast[fast.size - 1] = last.copy(end = p.end) else fast.add(RoadStretch(p.start, p.end))
            }
            val cuts = exits.sorted()
            val split = ArrayList<RoadStretch>()
            for (s in fast) {
                var from = s.start
                for (c in cuts) {
                    if (c <= s.start || c >= s.end) continue
                    split.add(RoadStretch(from, c))
                    from = c
                }
                split.add(RoadStretch(from, s.end))
            }
            val merged = ArrayList<RoadStretch>()
            for (s in split) {
                val last = merged.lastOrNull()
                if (last != null && s.start - last.end <= BRIDGE_M && cuts.none { it >= last.end - 1.0 && it <= s.start + 1.0 }) {
                    merged[merged.size - 1] = last.copy(end = s.end)
                } else {
                    merged.add(s)
                }
            }
            return HighwayProfile(merged.filter { it.length >= MIN_STRETCH_M })
        }
    }
}

/**
 * A place suggested on the way: a service area, rest area, toll gate, petrol station or charging
 * station on the road ahead, or (on the final approach) a car park near the destination. [at] is its
 * distance along the route (line metres), [offset] how far it lies from the route line;
 * [toDestinationM] is a car park's distance to the destination (what its suggestion shows).
 */
data class HighwayStop(val feature: RoadFeature, val at: Double, val info: ServiceInfo, val offset: Double = 0.0, val toDestinationM: Double? = null) {
    val isService: Boolean get() = feature.kind == "services" || feature.kind == "rest_area"
    val isToll: Boolean get() = feature.kind == "toll"
    val isFuel: Boolean get() = feature.kind == "fuel"
    val isCharging: Boolean get() = feature.kind == "charging"

    /** A car park near the destination (OSM amenity=parking). */
    val isParking: Boolean get() = feature.kind == "parking"

    /** A stand-alone petrol or charging station (not one inside a service area). */
    val isPetrol: Boolean get() = isFuel || isCharging
}

/**
 * What lies ahead on the motorway the car is on: service areas, toll gates,
 * petrol stations and charging stations in route order, until the route
 * leaves it. Recomputed when the car has moved on ~[RECOMPUTE_M] or the
 * route changes, not per fix; distances are [HighwayStop.at] minus the
 * current position.
 */
data class HighwayAhead(val stretch: RoadStretch, val stops: List<HighwayStop>) {
    val services: List<HighwayStop> get() = stops.filter { it.isService }
    val tolls: List<HighwayStop> get() = stops.filter { it.isToll }

    /** Metres until the route leaves this road. */
    fun leftOnRoad(travelled: Double): Double = (stretch.end - travelled).coerceAtLeast(0.0)

    fun nextService(travelled: Double): HighwayStop? = stops.firstOrNull { it.isService && it.at > travelled }

    fun nextToll(travelled: Double): HighwayStop? = stops.firstOrNull { it.isToll && it.at > travelled }

    fun nextFuel(travelled: Double): HighwayStop? = stops.firstOrNull { it.isFuel && it.at > travelled }

    fun nextCharging(travelled: Double): HighwayStop? = stops.firstOrNull { it.isCharging && it.at > travelled }

    /** The nearer of the next petrol and charging station. */
    fun nextPetrol(travelled: Double): HighwayStop? = stops.firstOrNull { it.isPetrol && it.at > travelled }

    /** Stops still ahead of [travelled] (the list was made up to [RECOMPUTE_M] ago). */
    fun ahead(travelled: Double): List<HighwayStop> = stops.filter { it.at > travelled }

    companion object {
        /** Recompute after this much driving (and on a new route). */
        const val RECOMPUTE_M = 50.0

        /** Services matched up to this far past the end: their slip road leaves before the motorway's own exit. */
        const val SERVICE_SLACK_M = 300.0

        /** Toll gates on the exit ramp, after the route leaves the motorway (the usual exit toll in China, Japan, France…). */
        const val EXIT_TOLL_M = 3_000.0

        /** Stops listed, as far as service areas and toll gates leave room (the list is recomputed as the car moves on). */
        const val MAX_STOPS = 8

        /** Each of petrol and charging stations keeps at least this many of the nearest, even on a road full of service areas. */
        const val MIN_PER_KIND = 2

        /** The compact card shows a petrol or charging station (when no service area is ahead) within this distance. */
        const val CARD_PETROL_M = 50_000.0

        /** A petrol or charging station this close along the route to a service area is taken as part of it. */
        const val IN_SERVICE_AREA_M = 400.0

        /** Two stations of one kind this close along the route are one. */
        const val SAME_STATION_M = 100.0

        /** The same station mapped on both carriageways (same name) is this close along the route at most. */
        const val TWIN_STATION_M = 800.0

        /** Passed features drop off this far behind the car. */
        private const val PASSED_M = 10.0

        /**
         * The road ahead from [travelled], or null when the car is not on a
         * motorway stretch of [profile]. Features come from the pack's road
         * features matched onto the route (RoadFeatures.matchRoute), in route order.
         */
        fun of(profile: HighwayProfile, ahead: List<RouteFeature>, travelled: Double): HighwayAhead? {
            val s = profile.at(travelled) ?: return null
            val stops = ArrayList<HighwayStop>()
            for (f in ahead) {
                if (f.at <= travelled + PASSED_M) continue
                val limit = when (f.feature.kind) {
                    "services", "rest_area" -> s.end + SERVICE_SLACK_M
                    "toll" -> s.end + EXIT_TOLL_M
                    // Only on this road: a station past the exit is on the next one.
                    "fuel", "charging" -> s.end
                    else -> continue
                }
                if (f.at > limit) continue
                stops.add(HighwayStop(f.feature, f.at, infoOf(f.feature), f.offset))
            }
            stops.sortBy { it.at }
            return HighwayAhead(s, capped(withoutRepeats(stops)))
        }

        /** What a stop offers: a service area's amenities, a station's own brand; a toll gate has nothing. */
        private fun infoOf(f: RoadFeature): ServiceInfo = when (f.kind) {
            "toll" -> ServiceInfo.UNKNOWN
            // The index writes a petrol station's brand as its extra.
            "fuel" -> ServiceInfo(listOf(Amenity.FUEL), f.extra.trim().takeIf { it.isNotEmpty() && '=' !in it }, null)
            // Its extra has the operator when OSM tags one (ev/ChargerInfo; older packs: the number of points only).
            "charging" -> ServiceInfo(listOf(Amenity.CHARGING), null, org.orbitmaps.app.ev.ChargerInfo.of(f).operator)
            else -> ServiceInfo.parse(f.extra)
        }

        /**
         * Petrol and charging stations left out when they are one already listed:
         * inside a service area (its amenity icons say so), mapped twice, or on
         * both carriageways. Of two, the one nearer the route line stays.
         */
        private fun withoutRepeats(stops: List<HighwayStop>): List<HighwayStop> {
            val drop = HashSet<Int>()
            for (i in stops.indices) {
                val a = stops[i]
                if (!a.isPetrol) continue
                if (stops.any { it.isService && kotlin.math.abs(it.at - a.at) <= IN_SERVICE_AREA_M }) {
                    drop += i
                    continue
                }
                for (j in i + 1 until stops.size) {
                    val b = stops[j]
                    if (b.at - a.at > TWIN_STATION_M) break
                    if (b.feature.kind != a.feature.kind) continue
                    val gap = b.at - a.at
                    val sameName = a.feature.label.isNotBlank() && a.feature.label.trim().equals(b.feature.label.trim(), ignoreCase = true)
                    if (gap < SAME_STATION_M || sameName) drop += if (b.offset < a.offset) i else j
                }
            }
            return if (drop.isEmpty()) stops else stops.filterIndexed { i, _ -> i !in drop }
        }

        /**
         * At most [MAX_STOPS] stops, so a stretch dense with stations does not
         * flood the list: every service area and toll gate stays (the header
         * counts them), and the nearest petrol and the nearest charging stations
         * fill what is left, each kind at least [MIN_PER_KIND].
         */
        private fun capped(stops: List<HighwayStop>): List<HighwayStop> {
            val room = MAX_STOPS - stops.count { !it.isPetrol }
            val perKind = maxOf(MIN_PER_KIND, (room + 1) / 2)
            var fuel = 0
            var charging = 0
            return stops.filter {
                when {
                    it.isFuel -> fuel++ < perKind
                    it.isCharging -> charging++ < perKind
                    else -> true
                }
            }
        }

        /** The recompute key for [travelled]: changes every [RECOMPUTE_M] m. */
        fun bucket(travelled: Double): Long = (travelled / RECOMPUTE_M).toLong()
    }
}

/**
 * "Remind me" for service areas: kept in memory for the current trip only
 * (never stored, never sent). Each reminded area is said twice at most,
 * once [APPROACH_M] before it and once [EXIT_PROMPT_M] before its exit,
 * each time once only.
 */
class ServiceReminders {
    enum class Stage { APPROACH, EXIT }

    /** A prompt that is due: [distanceM] to the area (APPROACH) or to its exit (EXIT). */
    data class Prompt(val feature: RoadFeature, val stage: Stage, val distanceM: Double)

    private val wanted = LinkedHashMap<RoadFeature, MutableSet<Stage>>()

    val reminded: Set<RoadFeature> get() = wanted.keys.toSet()

    val isEmpty: Boolean get() = wanted.isEmpty()

    fun isOn(f: RoadFeature): Boolean = f in wanted

    /** Turning a reminder on (again) starts its prompts afresh. */
    fun set(f: RoadFeature, on: Boolean) {
        if (on) wanted[f] = HashSet() else wanted.remove(f)
    }

    fun clear() = wanted.clear()

    /**
     * Prompts due at [travelled] (line metres) on a route whose features
     * are [ahead]; each stage of each area comes once. An area that is not
     * on the route (after a reroute) waits; one already passed says nothing.
     */
    fun due(travelled: Double, ahead: List<RouteFeature>): List<Prompt> {
        if (wanted.isEmpty()) return emptyList()
        val out = ArrayList<Prompt>(1)
        for ((f, said) in wanted) {
            if (Stage.EXIT in said) continue
            val at = ahead.firstOrNull { it.feature == f }?.at ?: continue
            val d = at - travelled
            val toExit = d - EXIT_LEAD_M
            when {
                toExit <= EXIT_PROMPT_M -> {
                    said += Stage.APPROACH
                    said += Stage.EXIT
                    if (toExit > 0) out += Prompt(f, Stage.EXIT, toExit)
                }
                d <= APPROACH_M && Stage.APPROACH !in said -> {
                    said += Stage.APPROACH
                    out += Prompt(f, Stage.APPROACH, d)
                }
            }
        }
        return out
    }

    companion object {
        const val APPROACH_M = 2_000.0
        const val EXIT_PROMPT_M = 500.0

        /**
         * The index has the area's centre, not its slip road: the exit is
         * taken to be this far before where the area meets the route.
         */
        const val EXIT_LEAD_M = 300.0

        /** "Helong Service Area" stays; "Helong" becomes "Service area Helong". */
        fun name(f: RoadFeature): String {
            val label = f.label.trim()
            val word = if (f.kind == "rest_area") "Rest area" else "Service area"
            if (label.isEmpty()) return word
            val l = label.lowercase()
            val saysSo = listOf("service", "rest area", "rest stop", "raststätte", "rasthof", "aire de", "area", "服务区", "停车区", "休息区", "サービスエリア", "パーキングエリア")
                .any { it in l }
            return if (saysSo) label else "$word $label"
        }

        /** Voice text: "Service area Helong in 2 kilometres", "Service area Helong, exit in 500 metres". */
        fun spoken(p: Prompt, distance: String): String = when (p.stage) {
            Stage.APPROACH -> "${name(p.feature)} in $distance"
            Stage.EXIT -> "${name(p.feature)}, exit in $distance"
        }
    }
}
