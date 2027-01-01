package org.orbitmaps.app.routing

import org.json.JSONObject
import org.orbitmaps.app.nav.TravelMode

/**
 * A route preference the user can switch for one travel mode, and the
 * Valhalla costing options it sets (all numbers are Valhalla's 0..1
 * propensities, default 0.5, unless said otherwise).
 */
enum class RouteOption(val mode: TravelMode, val label: String) {
    /** `use_highways` 0.1: motorways only where nothing else is close. */
    DRIVE_AVOID_HIGHWAYS(TravelMode.DRIVE, "Avoid highways"),

    /** `use_tolls` 0: toll roads only when there is no other way. */
    DRIVE_AVOID_TOLLS(TravelMode.DRIVE, "Avoid tolls"),

    /**
     * EV on `auto` costing. Electric cars lose range fastest at motorway speeds, so keeping off
     * motorways (`use_highways` 0.1) is a genuinely EV-relevant knob; tolls and ferries mirror the
     * car's. Valhalla's `auto` has no battery model, so these are the `auto` options that matter
     * for an EV — the range and charging-stop awareness sits on top (ev/).
     */
    EV_AVOID_HIGHWAYS(TravelMode.EV, "Avoid highways"),
    EV_AVOID_TOLLS(TravelMode.EV, "Avoid tolls"),
    EV_AVOID_FERRIES(TravelMode.EV, "Avoid ferries"),

    /**
     * `use_primary` 0.1. motor_scooter never uses motorways (no moped access),
     * so for a two-wheeler "highways" are the trunk and primary roads, the
     * national and state highways where scooters mix with trucks.
     */
    TWO_WHEELER_AVOID_HIGHWAYS(TravelMode.TWO_WHEELER, "Avoid highways"),

    /** `use_roads` 0.1: cycle paths and quiet streets over busy roads. */
    BIKE_QUIET_STREETS(TravelMode.BIKE, "Quiet streets"),

    /**
     * On foot the choice is Shortest (off: Valhalla's `shortest` metric, pure
     * distance) or Quietest (on: footways, pedestrian streets and living
     * streets preferred over roads with a sidewalk).
     */
    WALK_QUIETEST(TravelMode.WALK, "Quietest"),

    /**
     * Wheelchair and stroller friendly: pedestrian `step_penalty` at 480 s (the top of Valhalla's range;
     * default 30) for every transition onto a flight of steps, and a lower `use_hills`. A penalty, not
     * Valhalla's `type: wheelchair`, which forbids steps outright and finds no route where no step-free
     * one exists. It replaces the `shortest` metric, which is distance only and ignores the penalty.
     * (`max_hiking_difficulty` is the SAC scale of mountain paths, not steps.)
     */
    WALK_AVOID_STEPS(TravelMode.WALK, "Avoid steps"),

    /** `use_ferry` 0: ferries only when there is no other way. */
    DRIVE_AVOID_FERRIES(TravelMode.DRIVE, "Avoid ferries"),
    TWO_WHEELER_AVOID_FERRIES(TravelMode.TWO_WHEELER, "Avoid ferries"),
    BIKE_AVOID_FERRIES(TravelMode.BIKE, "Avoid ferries"),
    WALK_AVOID_FERRIES(TravelMode.WALK, "Avoid ferries"),

    /** `exclude_unpaved` and `use_tracks` 0: sealed roads unless the start or the destination is on an unpaved one. */
    DRIVE_AVOID_UNPAVED(TravelMode.DRIVE, "Avoid unpaved roads"),
    TWO_WHEELER_AVOID_UNPAVED(TravelMode.TWO_WHEELER, "Avoid unpaved roads"),

    /** `avoid_bad_surfaces` 1 on a bicycle: rough and unpaved surfaces cost much more. */
    BIKE_AVOID_UNPAVED(TravelMode.BIKE, "Avoid unpaved roads"),

    /** Fewer turns on bigger roads: a high `maneuver_penalty` and a lean towards main roads. */
    DRIVE_EASY(TravelMode.DRIVE, "Easy route"),
    TWO_WHEELER_EASY(TravelMode.TWO_WHEELER, "Easy route"),
    BIKE_EASY(TravelMode.BIKE, "Easy route"),

    /** `use_lit` 1 (in the bundled Valhalla): ways tagged as lit cost less, for riding or walking after dark. */
    BIKE_LIT(TravelMode.BIKE, "Well-lit streets"),
    WALK_LIT(TravelMode.WALK, "Well-lit streets"),
    ;

    companion object {
        fun forMode(mode: TravelMode): List<RouteOption> = entries.filter { it.mode == mode }
    }
}

/** The travel mode for the next route request and the options switched on (for any mode). */
data class TravelChoice(val mode: TravelMode = TravelMode.DEFAULT, val options: Set<RouteOption> = emptySet()) {
    val costing: String get() = mode.costing

    /** Options that apply to [mode]; the others are remembered for when that mode is picked again. */
    val active: Set<RouteOption> get() = options.filterTo(LinkedHashSet()) { it.mode == mode }

    fun with(option: RouteOption, on: Boolean): TravelChoice = copy(options = if (on) options + option else options - option)

    companion object {
        val DEFAULT = TravelChoice()
    }
}

/**
 * Valhalla costing and costing options per travel mode, and how they get
 * into a route request.
 *
 * Ferrostar's Valhalla adapter (0.59.0, `routing_adapters/valhalla.rs`) builds
 * the request JSON with `"costing": <profile>` and copies the keys of its
 * options JSON on top, so costing options could ride in that JSON as
 * `{"costing_options": {"bicycle": {...}}}`. The adapter is built once per
 * Ferrostar core, though, while the options change from the route sheet. The
 * on-device provider therefore sets both keys on every request body instead
 * ([applyTo]), the first request and every reroute alike, from the choice
 * the route was asked with.
 */
object TravelCosting {
    /** Seconds added for each flight of steps when "Avoid steps" is on (Valhalla's pedestrian `step_penalty`, 0 to 480). */
    const val AVOID_STEPS_PENALTY_S = 480

    /**
     * Two-wheeler `top_speed` (km/h), sent on every two-wheeler request. Valhalla's motor_scooter
     * costing rides every road at no more than this, and its default is 45 km/h (a 50 cc moped):
     * trunk, primary and fast city roads all came out slow, so arrival times ran long and routes
     * leant on minor roads. 70 suits the 100–150 cc scooters and motorbikes the mode is for: under
     * the 80 km/h Indian limit for two-wheelers on highways, near what they hold in practice.
     * Motorways stay out whatever this is: Valhalla's graph gives mopeds no access to them.
     */
    const val TWO_WHEELER_TOP_SPEED_KMH = 70

    /** Seconds Valhalla adds to a turn for the easy route (its default is 5 for a car): turns count much more than distance. */
    const val EASY_MANEUVER_PENALTY_S = 30

    /** Sealed roads: unpaved ways are excluded (Valhalla still lets a trip start or end on one) and tracks are shunned. */
    private fun unpaved(o: JSONObject) {
        o.put("exclude_unpaved", true)
        o.put("use_tracks", 0.0)
    }

    /** The `costing_options` object for [choice]: `{"<costing>": {...}}`, empty when nothing differs from Valhalla's defaults. */
    fun options(choice: TravelChoice): JSONObject {
        val o = JSONObject()
        val on = choice.active
        when (choice.mode) {
            TravelMode.DRIVE -> {
                if (RouteOption.DRIVE_EASY in on) {
                    o.put("maneuver_penalty", EASY_MANEUVER_PENALTY_S)
                    o.put("use_living_streets", 0.0)
                    o.put("use_highways", 0.8)
                }
                // Avoiding highways wins over the easy route's lean towards them.
                if (RouteOption.DRIVE_AVOID_HIGHWAYS in on) o.put("use_highways", 0.1)
                if (RouteOption.DRIVE_AVOID_TOLLS in on) o.put("use_tolls", 0.0)
                if (RouteOption.DRIVE_AVOID_FERRIES in on) o.put("use_ferry", 0.0)
                if (RouteOption.DRIVE_AVOID_UNPAVED in on) unpaved(o)
            }
            TravelMode.EV -> {
                // `auto` costing (Valhalla has no EV profile): only the EV-relevant knobs it supports.
                if (RouteOption.EV_AVOID_HIGHWAYS in on) o.put("use_highways", 0.1)
                if (RouteOption.EV_AVOID_TOLLS in on) o.put("use_tolls", 0.0)
                if (RouteOption.EV_AVOID_FERRIES in on) o.put("use_ferry", 0.0)
            }
            TravelMode.TWO_WHEELER -> {
                o.put("top_speed", TWO_WHEELER_TOP_SPEED_KMH)
                if (RouteOption.TWO_WHEELER_EASY in on) {
                    o.put("maneuver_penalty", EASY_MANEUVER_PENALTY_S)
                    o.put("use_living_streets", 0.0)
                    o.put("use_primary", 0.8)
                }
                if (RouteOption.TWO_WHEELER_AVOID_HIGHWAYS in on) o.put("use_primary", 0.1)
                if (RouteOption.TWO_WHEELER_AVOID_FERRIES in on) o.put("use_ferry", 0.0)
                if (RouteOption.TWO_WHEELER_AVOID_UNPAVED in on) unpaved(o)
            }
            TravelMode.BIKE -> {
                if (RouteOption.BIKE_EASY in on) {
                    o.put("maneuver_penalty", EASY_MANEUVER_PENALTY_S)
                    o.put("use_roads", 0.7)
                }
                if (RouteOption.BIKE_QUIET_STREETS in on) o.put("use_roads", 0.1)
                if (RouteOption.BIKE_AVOID_FERRIES in on) o.put("use_ferry", 0.0)
                if (RouteOption.BIKE_AVOID_UNPAVED in on) o.put("avoid_bad_surfaces", 1.0)
                if (RouteOption.BIKE_LIT in on) o.put("use_lit", 1.0)
            }
            TravelMode.WALK -> {
                if (RouteOption.WALK_AVOID_STEPS in on) {
                    o.put("step_penalty", AVOID_STEPS_PENALTY_S)
                    o.put("use_hills", 0.2)
                }
                if (RouteOption.WALK_AVOID_FERRIES in on) o.put("use_ferry", 0.0)
                if (RouteOption.WALK_LIT in on) o.put("use_lit", 1.0)
                if (RouteOption.WALK_QUIETEST in on) {
                    // Lower factors make a path cheaper. Footways and pedestrian streets win,
                    // living streets are nearly as good, roads with only a sidewalk cost a little more.
                    o.put("walkway_factor", 0.5)
                    o.put("use_living_streets", 0.9)
                    o.put("sidewalk_factor", 0.9)
                } else if (o.length() == 0) {
                    // `shortest` is pure distance and ignores every other preference, so it
                    // only applies while no other walking option is on.
                    o.put("shortest", true)
                }
            }
        }
        return if (o.length() == 0) JSONObject() else JSONObject().put(choice.costing, o)
    }

    /**
     * Whether a walk with [choice] is routed with the `shortest` metric: what the route sheet's
     * Shortest chip shows as chosen. Off while Quietest or another walking option is on (`shortest`
     * would ignore them), so the chip never says Shortest for a route asked without it.
     */
    fun shortestApplies(choice: TravelChoice): Boolean =
        choice.mode == TravelMode.WALK && options(choice).optJSONObject(choice.costing)?.optBoolean("shortest") == true

    /**
     * The walking options to switch off so that the shortest metric applies ([shortestApplies]):
     * Quietest and every other option on for a walk (`shortest` is distance only and ignores them).
     */
    fun blockingShortest(choice: TravelChoice): List<RouteOption> =
        if (choice.mode != TravelMode.WALK) emptyList() else choice.active.toList()

    /**
     * [body] (Ferrostar's Valhalla request JSON) with the costing and costing
     * options of [choice]. Everything else (format, banners, voice, filters,
     * locations, alternates, units, language) is kept as Ferrostar wrote it.
     */
    fun applyTo(body: String, choice: TravelChoice): String {
        val json = JSONObject(body)
        json.put("costing", choice.costing)
        val options = options(choice)
        if (options.length() == 0) json.remove("costing_options") else json.put("costing_options", options)
        return json.toString()
    }
}

/**
 * The travel choice routes are requested with, for the on-device provider:
 * Ferrostar builds that provider inside the navigation engine, so the view
 * model sets the choice here before it asks for routes, and every reroute of
 * the trip reads the same value (the route sheet, the only place that changes
 * it, is not on screen while navigating).
 */
object TravelRouting {
    @Volatile
    var current: TravelChoice = TravelChoice.DEFAULT
}
