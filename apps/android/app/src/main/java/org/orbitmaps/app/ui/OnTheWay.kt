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

    /** The car-park heading when [PARKING_HEADING] cannot fit its line budget (TalkBack still says it in full). */
    const val PARKING_SHORT = "Parking"

    const val CLOSE = "Close the list"

    /** The open list's narrowest and widest (dp); the slot may make it narrower still. */
    const val OPEN_MIN_DP = 200f
    const val OPEN_MAX_DP = 260f

    /**
     * What the callout slot holds: [shown] on the card (top first), [more] behind its "+N" (the open
     * list shows [shown] then [more]), and whether the electric car's charger note is on the card
     * ([noteShown]; otherwise it is a row of the list).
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

    /** The heading drawn when [heading] does not fit ([CalloutFit.headingFits]); "On the way" is short already. */
    fun shortHeading(c: Callout): String = if (c.parkingFirst) PARKING_SHORT else HEADING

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

    /** Where the user's opened list is: not open, in place in the callout slot, or as a sheet over the map. */
    enum class ListMode { CLOSED, IN_PLACE, SHEET }

    /** The list opened in place shows at least this many suggestions (all of them when fewer) with its heading. */
    const val MIN_LIST_ROWS = 2

    /**
     * Whether the open list, measured in place, shows its heading and its first [MIN_LIST_ROWS] rows
     * whole in the [roomDp] the slot leaves ([openRoomDp], from the last measured layout; null before
     * the first one: no cap). [headDp] is the heading part as measured (padding, sign and Close, the
     * heading's lines), [rowDp] the rows as measured, in order. Pure, unit-tested (OnTheWayTest).
     */
    fun fitsInPlace(roomDp: Float?, headDp: Float, rowDp: List<Float>): Boolean {
        if (roomDp == null) return true
        // Half a dp of slack for rounding between px and dp.
        return headDp + rowDp.take(MIN_LIST_ROWS).sum() <= roomDp + 0.5f
    }

    /**
     * The list's place after a layout of it: opened in place and it does not fit ([fitsInPlace]) -> the
     * sheet, the way the highway ahead's details open; a sheet stays a sheet until it is closed, so the
     * list never jumps back and forth while the room changes. Only on open and on a real change of the
     * room or of the rows' measured sizes, never per frame.
     */
    fun afterLayout(mode: ListMode, fits: Boolean): ListMode = if (mode == ListMode.IN_PLACE && !fits) ListMode.SHEET else mode

    /** What a tap on "+N" (or "All places ahead" in the choice) does: open in place first; an open list stays where it is. */
    fun opened(mode: ListMode): ListMode = if (mode == ListMode.CLOSED) ListMode.IN_PLACE else mode

    /**
     * How tall (dp) the open list may be in the callout slot of [frame] (px, [density] px per dp) without
     * meeting the speed pill, its notes or the alert column above it, or the car's ring below it: the
     * slot gives way to those, and the list would wait off screen otherwise. It scrolls within this.
     * [widthPx] is the widest the list is drawn; [minBesidePx] as [CalloutPlacement.MIN_BESIDE_DP].
     */
    fun openRoomDp(frame: HudFrame?, density: Float, gapPx: Float, widthPx: Float, minBesidePx: Float): Float? {
        if (frame == null || density <= 0f) return null
        val colX = frame.pill.x
        val bottom0 = frame.pill.y - gapPx
        // The list goes above the car's ring when there is too little room beside it (CalloutPlacement).
        val keep = frame.car?.grow(gapPx)
        val bottom = if (keep != null && keep.x - colX < minBesidePx && keep.y < bottom0 && keep.x < colX + widthPx) keep.y else bottom0
        var top = frame.turn.bottom + gapPx
        if (!frame.landscape && frame.stack.h > 0.1f) top = maxOf(top, frame.stack.bottom + gapPx)
        for (s in listOfNotNull(frame.speed) + frame.notes) {
            if (s.isEmpty || s.x >= colX + widthPx || s.right <= colX || s.y >= bottom) continue
            top = maxOf(top, s.bottom + gapPx)
        }
        // A pixel short of the edge, so rounding never makes the slot wait.
        return ((bottom - top - 1f) / density).coerceAtLeast(0f)
    }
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

    /**
     * Whether the open list's heading fits its own full-width line of [lineWidth]: its longest word
     * ([longestWord], same unit) fits on a line, so no word is broken in the middle, and the words took
     * at most [NAME_MAX_LINES] lines, so nothing was [cut]. When not, the short heading is drawn
     * ([OnTheWay.shortHeading]). An unbounded line always fits.
     */
    fun headingFits(longestWord: Float, lineWidth: Float, cut: Boolean): Boolean = !cut && longestWord <= lineWidth

    /**
     * Whether the short heading stays at [width], given it was chosen when the full one did not fit at
     * [shortAt] (null: never). Only a wider line tries the full heading again, so it never flips back
     * and forth at one width.
     */
    fun keepShort(shortAt: Int?, width: Int): Boolean = shortAt != null && width <= shortAt
}
