package org.orbitmaps.guidance.phrasing

/**
 * What kind of road a maneuver leads onto, for a road with no name or number:
 * the phrase then says which road to take ("Keep left onto the service road",
 * "Bear right up the flyover") instead of a bare "Keep left", where two roads
 * run side by side and the bare verb fits both.
 *
 * Language-independent; the words are the [Phrasebook]'s ([roadKindTail]).
 */
public enum class RoadKind(internal val key: PhraseKey) {
    /** A road running beside a main road (a service road, frontage road). */
    SERVICE_ROAD(PhraseKey.ROAD_SERVICE),

    /** A slip road: a ramp or a turn lane leaving the road. */
    SLIP_ROAD(PhraseKey.ROAD_SLIP),

    /** The road climbs onto a flyover (a bridge) just after the maneuver. */
    FLYOVER(PhraseKey.ROAD_FLYOVER),

    /** The road goes down into an underpass (a tunnel) just after the maneuver. */
    UNDERPASS(PhraseKey.ROAD_UNDERPASS),

    /** The route stays on the expressway (a motorway) at a split. */
    EXPRESSWAY(PhraseKey.ROAD_STAY_EXPRESSWAY),

    /** The route stays on the main road (a trunk or primary road) at a split. */
    MAIN_ROAD(PhraseKey.ROAD_STAY_MAIN),
}

/**
 * The tail that names a road by its [kind] ("onto the service road", "up the
 * flyover", "to stay on the expressway"), with the signposted [towards] when
 * there is one ("onto the slip road towards Sector 18"). Shared by the turn
 * card and the voice, so both say the same.
 */
public fun Phrasebook.roadKindTail(kind: RoadKind, towards: String? = null): String {
    val tail = template(kind.key)
    if (towards.isNullOrBlank()) return tail
    return fill(template(PhraseKey.ROAD_KIND_TOWARDS), mapOf("kind" to tail, "towards" to towards))
}
