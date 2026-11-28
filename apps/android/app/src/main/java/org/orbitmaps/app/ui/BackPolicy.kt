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
}
