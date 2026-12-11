package org.orbitmaps.app.ui

import org.orbitmaps.app.nav.RerouteStatus

/**
 * What the drive screen's turn card shows, kept apart from Compose so it is unit-tested.
 *
 * While a new route is on its way ([REROUTING]) or the last one found none ([REROUTE_FAILED]),
 * the card shows that alone: the old route's arrow, distance, instruction, countdown, lanes and
 * "Then" pill belong to a turn the car has already left behind, so none of them is drawn.
 * Back to [GUIDING] the moment the new route's first maneuver is known.
 */
enum class TurnCardMode {
    /** No maneuver yet: "Starting…". */
    STARTING,
    ARRIVED,
    /** The next maneuver: arrow, distance, instruction, road, countdown, lanes, "Then". */
    GUIDING,
    /** "Rerouting…": a new route is being found. */
    REROUTING,
    /** "Can't find a new route here": the last reroute found none; it is tried again as the car moves on. */
    REROUTE_FAILED,
    ;

    /** Either reroute mode: the old route's maneuver is not shown. */
    val rerouting: Boolean get() = this == REROUTING || this == REROUTE_FAILED

    companion object {
        /**
         * [hasHud]: a maneuver is known; [rerouting] the card's "Rerouting…" (nav/RerouteShown.card);
         * [rerouteFailed] the last reroute found no route (nav/RerouteStatus).
         */
        fun of(hasHud: Boolean, arrived: Boolean, rerouting: Boolean, rerouteFailed: Boolean): TurnCardMode = when {
            arrived -> ARRIVED
            !hasHud -> STARTING
            rerouting -> if (rerouteFailed) REROUTE_FAILED else REROUTING
            else -> GUIDING
        }
    }
}

/** The words of the turn card while rerouting, kept apart from Compose so they are unit-tested. */
object RerouteCardText {
    /** The big line: "Rerouting…", or "Can't find a new route here" once a reroute found none. */
    fun line(mode: TurnCardMode): String = RerouteStatus.line(mode == TurnCardMode.REROUTE_FAILED)

    /** The quiet line under it: where the new route goes, when the trip has a destination name. */
    fun sub(destination: String?): String? = destination?.trim()?.takeIf { it.isNotEmpty() }?.let { "To $it" }

    /** What TalkBack reads for the reroute row: the line (without its trailing "…"), then where to. */
    fun description(mode: TurnCardMode, destination: String?): String = buildString {
        append(line(mode).removeSuffix("…"))
        sub(destination)?.let { append(". ").append(it) }
    }
}
