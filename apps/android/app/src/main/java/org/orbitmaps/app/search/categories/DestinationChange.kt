package org.orbitmaps.app.search.categories

import org.orbitmaps.app.NavUi

/**
 * "Go there instead" during a trip (the along-route list): the trip goes on
 * to a new destination. It is the same trip, so the distance driven, the trip
 * time and the sound mode carry over to the new route; the user is told on
 * screen and, with the voice on, by voice that the destination changed.
 */
object DestinationChange {
    /** The new leg's [next] state with what the trip so far ([previous]) keeps. */
    fun continueTrip(previous: NavUi, next: NavUi): NavUi = next.copy(
        drivenM = previous.drivenM,
        progressBeforeM = org.orbitmaps.app.nav.TripProgress.carried(previous.progressBeforeM, previous.route?.length ?: 0.0, previous.hud?.remainingM),
        tripTimeS = previous.tripTimeS,
        // Same trip, same pace so far: keep the eased ETA correction (nav/EtaCorrection).
        etaFactor = previous.etaFactor,
        sound = previous.sound,
    )

    fun searching(name: String): String = "Finding a route to $name…"

    fun changed(name: String): String = "Destination changed: now going to $name."

    fun spoken(name: String): String = "New destination: $name."

    fun noRoute(name: String, current: String?): String =
        "No route to $name. Destination not changed: still going to ${current ?: "your destination"}."
}
