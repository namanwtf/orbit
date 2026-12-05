package org.orbitmaps.app.ui

/** What the system Back gesture does on the map screen. */
enum class BackAction {
    /** Leave a full-screen page (Settings, Offline regions) for the map. */
    CLOSE_SCREEN,
    /** Navigating: ask before ending the trip (one Back never ends guidance silently). */
    CONFIRM_END,
    /** The end-navigation question is showing: Back means "keep going". */
    KEEP_NAVIGATING,
    /** Arrived: Back is the same as Done. */
    FINISH_ARRIVAL,
    /** Route preview: drop the destination and its routes. */
    CLEAR_DESTINATION,
    /** Nothing to undo: let the system handle Back (leave the app). */
    SYSTEM,
}

/** A part of the navigation screen that Back closes before the trip-level [BackAction]. */
enum class PanelBack {
    /** The satellite panel the user opened from the GPS chip. */
    CLOSE_SATELLITES,
    /** The route overview the user switched to: back to the follow camera. */
    LEAVE_OVERVIEW,
}

/** What Back does to the search box on the map, before [BackAction]. */
enum class SearchBack {
    /** Text is typed: clear it (its results go with it); the box stays open. */
    CLEAR_QUERY,
    /** The box is open and empty (Home, Work, recent places showing): close it. */
    CLOSE_SEARCH,
}

/**
 * The order Back works through, top to bottom:
 *
 *  1. a full-screen page (Settings, Offline regions) closes;
 *     on the map, the search box goes next ([search]): typed text clears, then the box closes;
 *  2. on the arrival screen Back is Done, whatever was open before arrival;
 *  3. while "End navigation?" shows, Back answers it with "Keep going";
 *  4. a panel the user opened closes: the satellite panel, then the overview
 *     ([panel]); a panel that is not on screen never takes the Back;
 *  5. navigating: ask before ending the trip;
 *  6. route preview: drop the destination; else the system handles it.
 */
object BackPolicy {
    fun decide(
        onMapScreen: Boolean,
        navigating: Boolean,
        arrived: Boolean,
        confirmingEnd: Boolean,
        hasDestination: Boolean,
    ): BackAction = when {
        !onMapScreen -> BackAction.CLOSE_SCREEN
        navigating && arrived -> BackAction.FINISH_ARRIVAL
        navigating && confirmingEnd -> BackAction.KEEP_NAVIGATING
        navigating -> BackAction.CONFIRM_END
        hasDestination -> BackAction.CLEAR_DESTINATION
        else -> BackAction.SYSTEM
    }

    /**
     * The panel Back closes on the navigation screen, or null when Back goes
     * on to [decide] (steps 1-3 and 5-6 above).
     *
     * @param satellitesByUser the satellite panel is open because the user tapped the GPS chip.
     * @param satellitesOnScreen the satellite panel is laid out and visible (not left out for room).
     * @param overview the route overview is on.
     */
    fun panel(
        onMapScreen: Boolean,
        arrived: Boolean,
        confirmingEnd: Boolean,
        satellitesByUser: Boolean,
        satellitesOnScreen: Boolean,
        overview: Boolean,
    ): PanelBack? = when {
        !onMapScreen || arrived || confirmingEnd -> null
        satellitesByUser && satellitesOnScreen -> PanelBack.CLOSE_SATELLITES
        overview -> PanelBack.LEAVE_OVERVIEW
        else -> null
    }

    /**
     * Back while searching on the map, or null when Back goes on to [decide].
     * The first Back with the keyboard up only hides the keyboard (the system
     * does that); then typed text is cleared, then the open search box closes,
     * and only after that does Back leave the app. A page opened over the map
     * (Settings, Offline regions) still closes first.
     *
     * @param query the text in the search box.
     * @param searchFocused the search box has the focus (open).
     */
    fun search(onMapScreen: Boolean, query: String, searchFocused: Boolean): SearchBack? = when {
        !onMapScreen -> null
        query.isNotEmpty() -> SearchBack.CLEAR_QUERY
        searchFocused -> SearchBack.CLOSE_SEARCH
        else -> null
    }
}
