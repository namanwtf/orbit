package org.orbitmaps.app.ui

/** What the bottom of the browse map shows. */
enum class BottomSlot {
    /** The route preview sheet. */
    ROUTE,

    /** A place card. */
    PLACE,

    /**
     * A search list (results, saved places, a category) is open over a route
     * or a card: the sheet steps aside so the list gets the room, as when a
     * stop is picked by search. It comes back as the list closes.
     */
    HIDDEN,

    /** Nothing picked: the parked car, region and update banners. */
    BROWSE,
}

/** Which [BottomSlot] shows; pure so it is unit-tested (BottomSlotTest). */
object BottomSlots {
    /**
     * @param hasDestination a route preview is open.
     * @param hasCard a place card is open.
     * @param searchListing search results, the saved-places list or a nearby category list is on screen
     *   (not "Search along route", which works with the route sheet under it).
     */
    fun of(hasDestination: Boolean, hasCard: Boolean, searchListing: Boolean): BottomSlot = when {
        (hasDestination || hasCard) && searchListing -> BottomSlot.HIDDEN
        hasDestination -> BottomSlot.ROUTE
        hasCard -> BottomSlot.PLACE
        else -> BottomSlot.BROWSE
    }

    /** The sheet is on screen for [slot]. */
    fun sheet(slot: BottomSlot): Boolean = slot == BottomSlot.ROUTE || slot == BottomSlot.PLACE

    /**
     * What a sheet slot draws: the [current] content when it has the same key
     * as the [shown] one (the route that has just found its options, a card
     * that has been retitled), so the sheet never keeps drawing the state its
     * transition started from; otherwise [shown] (content on its way out keeps
     * what it showed while it fades).
     */
    fun <T : Any> live(shown: T, current: T?, key: (T) -> Any?): T =
        if (current != null && key(current) == key(shown)) current else shown
}
