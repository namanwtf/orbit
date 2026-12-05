package org.orbitmaps.app.drive

import org.orbitmaps.app.places.PlacesData
import org.orbitmaps.app.places.SavedPlace

/**
 * What a launcher shortcut, the home-screen widget or the quick-settings tile
 * asks the app to do. They reach MainActivity as explicit intents carrying one
 * of these actions, through the non-exported [LaunchRouting.ENTRY_CLASS] alias:
 * nothing is looked up or sent, and the same action sent by another app
 * straight to MainActivity is ignored.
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
    /**
     * The activity alias the shortcuts, the widget and the tile start (AndroidManifest.xml). It is not
     * exported: no other app can start it, so an action that arrives through it came from Orbit itself.
     */
    const val ENTRY_CLASS = "org.orbitmaps.app.LaunchEntry"

    /** The action of an intent, or null for any other. */
    fun parse(intentAction: String?): LaunchAction? = LaunchAction.entries.firstOrNull { it.intentAction == intentAction }

    /**
     * The action of an intent that reached the app through [componentClass] (the intent's target class),
     * or null. Only an intent through [ENTRY_CLASS] counts: MainActivity is exported (map links, shared
     * text), so any app could send it one of these actions, and none of them may start a drive or a trip.
     */
    fun parse(intentAction: String?, componentClass: String?): LaunchAction? =
        if (componentClass == ENTRY_CLASS) parse(intentAction) else null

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
