package org.orbitmaps.app.drive

import org.orbitmaps.app.places.PlacesData
import org.orbitmaps.app.places.SavedPlace

/**
 * What a launcher shortcut, the home-screen widget or the quick-settings tile
 * asks the app to do. They reach MainActivity as explicit intents carrying one
 * of these actions: nothing is looked up or sent, and an intent from another
 * app with an unknown action is ignored.
 */
enum class LaunchAction(val intentAction: String) {
    /** Free drive: the driving view with no destination. */
    DRIVE("org.orbitmaps.app.action.DRIVE"),
    NAVIGATE_HOME("org.orbitmaps.app.action.NAVIGATE_HOME"),
    NAVIGATE_WORK("org.orbitmaps.app.action.NAVIGATE_WORK"),

    /** The search box, focused. */
    SEARCH("org.orbitmaps.app.action.SEARCH"),
}

/** What the app does for a [LaunchAction]. */
sealed interface LaunchPlan {
    data object FreeDrive : LaunchPlan

    /** Route to a saved place and start guidance when the route is found. */
    data class Navigate(val place: SavedPlace) : LaunchPlan

    data object FocusSearch : LaunchPlan

    /** Nothing to do, with a short line for the user (Home not set yet, a trip already running). */
    data class Tell(val message: String, val openSaved: Boolean = false) : LaunchPlan
}

object LaunchRouting {
    /** The action of an intent, or null for any other (an intent from another app is never trusted with more). */
    fun parse(intentAction: String?): LaunchAction? = LaunchAction.entries.firstOrNull { it.intentAction == intentAction }

    /**
     * @param navigating a trip is guiding now (or free drive is running for a
     *   navigation request): the trip is not replaced by a tap on a shortcut.
     * @param freeDriving free drive is running: Drive does nothing, a navigation request ends it first.
     */
    fun plan(action: LaunchAction, places: PlacesData, navigating: Boolean, freeDriving: Boolean = false): LaunchPlan = when (action) {
        LaunchAction.SEARCH -> LaunchPlan.FocusSearch
        LaunchAction.DRIVE -> when {
            navigating -> LaunchPlan.Tell("A trip is already running. End it to drive without a destination.")
            else -> LaunchPlan.FreeDrive
        }
        LaunchAction.NAVIGATE_HOME -> navigate(places.home, "Home", navigating)
        LaunchAction.NAVIGATE_WORK -> navigate(places.work, "Work", navigating)
    }.let { if (freeDriving && it == LaunchPlan.FreeDrive) LaunchPlan.Tell("Already driving.") else it }

    private fun navigate(place: SavedPlace?, label: String, navigating: Boolean): LaunchPlan = when {
        navigating -> LaunchPlan.Tell("A trip is already running. End it first.")
        place == null -> LaunchPlan.Tell("$label is not set yet. Save a place as $label first.", openSaved = true)
        else -> LaunchPlan.Navigate(place)
    }
}
