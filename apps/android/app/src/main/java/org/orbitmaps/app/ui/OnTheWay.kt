package org.orbitmaps.app.ui

import org.orbitmaps.app.features.HighwayAhead
import org.orbitmaps.app.features.HighwayStop
import org.orbitmaps.app.features.ServiceInfo
import org.orbitmaps.app.format.Units
import org.orbitmaps.app.geo.LngLat
import org.orbitmaps.app.geo.projectOnLine

/**
 * The drive screen's suggestions on the way, as one system: every kind is a [HighwayStop] (service
 * area, petrol or charging station, toll gate, and on the final approach a car park near the
 * destination), ranked by one function ([rank]) for the one bottom-left callout slot ([OnTheWayCard],
 * above the trip bar, kept off the car and its compass ring), drawn by kind, and tapped into the one
 * add-a-stop choice (stops/AheadStops: the detour worked out on the tap, Add as stop, Show on map).
 * Pure, unit-tested (OnTheWayTest).
 */
object OnTheWay {
    /** The list's heading when a car park leads it. */
    const val PARKING_HEADING = "Parking near destination"

    /** The list's heading otherwise. */
    const val HEADING = "On the way"

    const val CLOSE = "Close the list"

    /** The small trailing hint on each suggestion row ("+ Add"): a visible cue that a tap on the row adds it as a stop. */
    const val ADD_HINT = "Add"

    /** The hint's TalkBack words. */
    const val ADD_SAID = "Add as stop"

    /**
     * What the callout slot holds: [shown] on the card (top first), [more] behind its "+N" (the list,
     * in its own panel, shows [shown] then [more]), and whether the electric car's charger note is on
     * the card ([noteShown]; the list has it as a row of its own either way).
     */
    data class Callout(val shown: List<HighwayStop>, val more: List<HighwayStop>, val noteShown: Boolean) {
        val all: List<HighwayStop> get() = shown + more
        val parkingFirst: Boolean get() = shown.firstOrNull()?.isParking == true
    }

    /**
     * The one ranking for the slot. Car parks near the destination ([parking], nearest first; given only
     * on the final approach, [RoadAhead.PARKING_APPROACH_M] from the destination) come first: the nearest
     * on the card, the others and every place on the highway after it in the list. Otherwise the order
     * as before: the next service area, else a petrol or charging station within
     * [HighwayAhead.CARD_PETROL_M], over the next toll gate, then the charger note ([hasNote], on a highway); the rest
     * of the highway ahead goes in the list. Nothing that loses the card is dropped: it is in [more].
     * Null when the card would show nothing.
     */
    fun rank(highway: HighwayAhead?, travelled: Double, parking: List<HighwayStop>, hasNote: Boolean): Callout? {
        val service = highway?.nextService(travelled)
        val petrol = if (service == null) highway?.nextPetrol(travelled)?.takeIf { it.at - travelled <= HighwayAhead.CARD_PETROL_M } else null
        val card = listOfNotNull(service ?: petrol, highway?.nextToll(travelled))
        val rest = highway?.ahead(travelled).orEmpty().filter { it !in card }
        // The note goes with the highway card, as before (off a highway it has no card).
        val note = hasNote && highway != null
        if (parking.isNotEmpty()) return Callout(listOf(parking.first()), parking.drop(1) + card + rest, noteShown = false)
        if (card.isEmpty() && !note) return null
        return Callout(card, rest, noteShown = note)
    }

    /** What a suggestion's distance says: a car park's to the destination, any other's from the car ([travelled]). */
    fun distanceM(stop: HighwayStop, travelled: Double): Double = stop.toDestinationM ?: (stop.at - travelled)

    /** One TalkBack item for a suggestion: what the highway sheet says for it, a car park's distance to the destination. */
    fun said(stop: HighwayStop, travelled: Double, units: Units): String {
        val d = distanceM(stop, travelled)
        return when {
            stop.isParking -> HighwayText.parkingCard(stop, d, units)
            stop.isService -> HighwayText.serviceCard(stop, d, units, reminded = null)
            stop.isToll -> HighwayText.tollCard(stop, d, units)
            else -> HighwayText.stationCard(stop, d, units)
        }
    }

    /** "+2" on the card when the list has more; null with none. */
    fun moreText(n: Int): String? = if (n > 0) "+$n" else null

    /** The "+N" button's words for TalkBack. */
    fun moreSaid(n: Int): String = if (n == 1) "Show 1 more suggestion" else "Show $n more suggestions"

    fun heading(c: Callout): String = if (c.parkingFirst) PARKING_HEADING else HEADING

    /**
     * The card as one TalkBack item: as before for the highway ([HighwayText.hudCard]); with a car park
     * first, "Parking near destination: Q-Park, 300 metres from the destination, Paid. 2 more suggestions".
     */
    fun cardSaid(c: Callout, travelled: Double, units: Units, note: String?): String {
        val first = c.shown.firstOrNull()
        val body = if (first != null && first.isParking) {
            buildString {
                append(PARKING_HEADING).append(": ").append(said(first, travelled, units))
                if (c.more.isNotEmpty()) append(". ").append(c.more.size).append(if (c.more.size == 1) " more suggestion" else " more suggestions")
            }
        } else {
            val service = c.shown.firstOrNull { it.isService }
            val petrol = c.shown.firstOrNull { it.isPetrol }
            val toll = c.shown.firstOrNull { it.isToll }
            HighwayText.hudCard(service, toll, travelled, units, petrol)
        }
        return listOfNotNull(note?.takeIf { c.noteShown }?.let { "$it." }, body).joinToString(" ")
    }

    /** The car parks given on the final approach ([RoadAhead.parking]) as suggestions on the rest of the route, the car at [fromM]. */
    fun parkingStops(items: List<Ahead>, line: List<LngLat>, cum: DoubleArray, fromM: Double): List<HighwayStop> = items.map { a ->
        val (offset, at) = along(line, cum, a.feature.position, fromM)
        HighwayStop(a.feature, at, ServiceInfo.UNKNOWN, offset, toDestinationM = a.distance)
    }

    /**
     * Where [p] lies along the route [line] (with [cum], line metres) at or after the car's [fromM]: its
     * offset from the line and its distance along it. Only the rest of the route is searched, so a route
     * that passed near the destination earlier does not place a car park behind the car.
     */
    fun along(line: List<LngLat>, cum: DoubleArray, p: LngLat, fromM: Double): Pair<Double, Double> {
        if (line.size < 2 || cum.size != line.size) return 0.0 to (cum.lastOrNull() ?: fromM)
        var i = 0
        while (i < line.size - 2 && cum[i + 1] <= fromM) i++
        return projectOnLine(line.subList(i, line.size), cum.copyOfRange(i, cum.size), p)
    }

    /**
     * Whether the user's list is open. Open, it is a panel of its own over the map ([OnTheWaySheet]),
     * the way the highway ahead's details open: never squeezed into the callout slot.
     */
    enum class ListMode { CLOSED, SHEET }

    /** What a tap on "+N", on the card (with no highway sheet) or on "All places ahead" in the choice does: open the panel; an open one stays open. */
    fun opened(mode: ListMode): ListMode = if (mode == ListMode.CLOSED) ListMode.SHEET else mode
}

/**
 * How the on-the-way card fits a narrow slot (beside the car's compass ring it gets only the room left
 * of the ring, [CalloutPlacement]): every kind has its sign on top, its name on its own full-width
 * line (at most [NAME_MAX_LINES], cut after that), and its distance on one line with its unit, drawn
 * smaller rather than broken ([scale]). Pure, unit-tested (OnTheWayTest).
 */
object CalloutFit {
    /** The card's side padding (dp). */
    const val PAD_DP = 12f

    /** A name gets two lines before it is cut. */
    const val NAME_MAX_LINES = 2

    /** The least room (dp) the name and the distance get: the narrowest slot beside the ring less the padding. */
    const val MIN_TEXT_DP = CalloutPlacement.MIN_BESIDE_DP - 2 * PAD_DP

    /** The width (dp) the name line and the distance line get on a card [slotDp] wide. */
    fun textDp(slotDp: Float): Float = (slotDp - 2 * PAD_DP).coerceAtLeast(0f)

    /** The scale a one-line [natural]-wide distance is drawn at in [available] (same unit): 1 when it fits, smaller when not, never broken. */
    fun scale(natural: Float, available: Float): Float = when {
        natural <= 0f || natural <= available -> 1f
        available <= 0f -> 0f
        else -> available / natural
    }
}
