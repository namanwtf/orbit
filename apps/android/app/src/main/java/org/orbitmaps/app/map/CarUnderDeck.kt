package org.orbitmaps.app.map

/**
 * Whether the follow car is passing *under* a flyover deck it is not driving on, so its icon
 * should be dimmed and the bridge reads as overhead instead of the car appearing to float on top
 * of it. True depth occlusion is unreliable on the native renderer (the car draws over everything),
 * so the car is faded instead: clearly beneath the deck, still visible.
 *
 * The decision is cheap and pure. Among the flyover decks loaded now ([RouteRibbon.Deck], read by
 * MapController.deckOutlines from the deck layer's source), the car at [lon],[lat] is "under" one
 * when that deck's polygon contains the car's point ([RouteRibbon.Deck.contains]) and the deck's
 * top ([RouteRibbon.Deck.topM], true-scale metres) stands at least [MIN_CLEARANCE_M] above the
 * car's own driving surface [carSurfaceM] (0 on the ground, or the top of the lower deck the car
 * is on, from [RouteRibbon.liftAt]).
 *
 * On vs under: the deck the car is actually driving on has a top equal to the car's surface, so its
 * clearance is ~0 and it never fades the car — only decks a meaningful height above it do. The
 * clearance threshold is one deck's thickness: less than the gap between OSM levels
 * ([DeckHeight.M_PER_LEVEL]) so a deck one level up always counts, and more than the small ramp
 * easing on the deck the car itself climbs so that deck never does.
 *
 * Pure Kotlin, unit-tested (CarUnderDeckTest).
 */
object CarUnderDeck {
    /**
     * The car's icon opacity while it is under an overhead deck (tune here); full otherwise. Kept
     * see-through enough that the bridge clearly reads as overhead, but not so faint the car is lost
     * at a glance while driving. The whole position marker (car, its contact shadow and the compass
     * ring) fades together to this, so it reads as one marker gone beneath the deck, not a lone ghost.
     */
    const val UNDER_OPACITY = 0.5f

    /** The car's icon opacity when it is not under any overhead deck. */
    const val CLEAR_OPACITY = 1f

    /** A deck must stand at least this many metres above the car's own surface to read as overhead. */
    const val MIN_CLEARANCE_M = DeckHeight.THICKNESS_M

    /**
     * True when the car at [lon],[lat] whose own driving surface is [carSurfaceM] metres up is
     * beneath an overhead deck in [decks] that it is not on. No decks, or a NaN surface (taken as
     * the ground), can still be under an overhead deck; a deck at or near the car's own surface
     * (the one it drives on) never counts.
     */
    fun under(decks: List<RouteRibbon.Deck>, lon: Double, lat: Double, carSurfaceM: Double): Boolean {
        if (decks.isEmpty()) return false
        val floor = if (carSurfaceM.isNaN()) 0.0 else carSurfaceM
        for (d in decks) {
            // Cheap height test first, then the point-in-polygon only for decks above the car.
            if (d.topM >= floor + MIN_CLEARANCE_M && d.contains(lon, lat)) return true
        }
        return false
    }

    /** The car's icon opacity for whether it is [under] an overhead deck. */
    fun opacity(under: Boolean): Float = if (under) UNDER_OPACITY else CLEAR_OPACITY
}
