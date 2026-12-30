package org.orbitmaps.app.stops

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import org.orbitmaps.app.Place
import org.orbitmaps.app.features.HighwayStop
import org.orbitmaps.app.geo.LngLat

/** The trip as it stands when a place ahead is tapped (from the navigation state). */
data class AheadTrip(
    /** Stops still to reach, the next first (the destination is not among them). */
    val remaining: List<Place>,
    /** Where each of [remaining] is along the current route (line metres). */
    val remainingAtM: List<Double>,
    val destination: Place?,
    /** The car along the current route (line metres). */
    val travelledM: Double,
    /** Time and distance left on the current route, through its stops. */
    val remainingS: Double,
    val remainingM: Double,
    val line: List<LngLat>,
    val cum: DoubleArray,
)

/** What the choice shows about the detour. */
sealed interface AheadDetour {
    /** Being worked out on the phone. */
    data object Working : AheadDetour

    /** The new route takes [extraS] seconds and [extraM] metres more than what is left of this one. */
    data class Ready(val extraS: Double, val extraM: Double) : AheadDetour

    /** No route through the place: the current route stays. */
    data object NoRoute : AheadDetour

    /** It cannot be a stop ([note] says why: passed, already a stop, trip full). */
    data class Refused(val note: String) : AheadDetour

    /** Not worked out: routing is set to go online, and this list never leaves the phone. */
    data object Online : AheadDetour
}

/** The choice open for a place on the road ahead. [fromCard]: opened from the HUD card, so it also offers the full list. */
data class AheadChoice(
    val place: Place,
    val atM: Double,
    val aheadM: Double,
    val side: AheadStop.Side?,
    val detour: AheadDetour,
    val fromCard: Boolean,
) {
    val canAdd: Boolean get() = detour !is AheadDetour.Refused && detour != AheadDetour.NoRoute
}

/**
 * "Stop added: …" with Undo, shown at [atMs]. It stays [AheadStop.UNDO_MS], or longer when the
 * phone's accessibility "Time to take action" asks for more (ui/AheadUndoChip), then goes.
 */
data class AheadUndo(val place: Place, val atMs: Long) {
    val text: String get() = AheadStop.added(place.name)
}

/**
 * "Add as stop" for the places in the highway sheet and on its card, while navigating. A tap opens
 * the choice and only then works out the detour on the phone (one route, never for the whole list);
 * "Add as stop" plans the trip again through it ([replan]: guidance carries on, the current route
 * stays when none is found); "Undo" plans it again without it. Everything is kept in memory for
 * the trip only and [reset] when it ends.
 *
 * @param route the new route's (seconds, metres) from the car through these stops to the
 *   destination, or null when there is none.
 * @param replan the trip on a new stop list: searching, changed, spoken and failed words, then what
 *   to do once the trip is on the new route ([onDone]) or none was found ([onFailed]).
 */
class AheadStops(
    private val scope: CoroutineScope,
    private val now: () -> Long,
    private val trip: () -> AheadTrip?,
    private val onDevice: () -> Boolean,
    private val route: suspend (stops: List<Place>) -> Pair<Double, Double>?,
    private val replan: (stops: List<Place>, searching: String?, changed: String?, spoken: String?, failed: String?, onDone: () -> Unit, onFailed: () -> Unit) -> Unit,
    private val message: (String) -> Unit,
) {
    private val _choice = MutableStateFlow<AheadChoice?>(null)
    val choice: StateFlow<AheadChoice?> = _choice.asStateFlow()

    private val _undo = MutableStateFlow<AheadUndo?>(null)
    val undo: StateFlow<AheadUndo?> = _undo.asStateFlow()

    private var job: Job? = null
    private var pending: Place? = null
    private var pendingAtMs = 0L

    private fun pendingNow(): Place? = pending?.takeIf { now() - pendingAtMs < AheadStop.PENDING_MS }

    /** A place row or the card was tapped: open the choice and work out the detour. */
    fun open(stop: HighwayStop, name: String, fromCard: Boolean) {
        val t = trip() ?: return
        val place = Place(name, stop.feature.kind, stop.feature.position)
        val side = AheadStop.side(t.line, t.cum, stop.at, place.position, stop.offset)
        val base = AheadChoice(place, stop.at, stop.at - t.travelledM, side, AheadDetour.Working, fromCard)
        job?.cancel()
        val plan = AheadStop.plan(t.remaining, t.remainingAtM, place, stop.at, t.travelledM, t.destination, pendingNow())
        if (plan is AheadStop.Refused) {
            _choice.value = base.copy(detour = AheadDetour.Refused(plan.note))
            return
        }
        if (!onDevice()) {
            _choice.value = base.copy(detour = AheadDetour.Online)
            return
        }
        _choice.value = base
        val stops = (plan as AheadStop.Insert).stops
        job = scope.launch {
            val r = try {
                route(stops)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                null
            }
            val open = _choice.value
            if (open == null || open.place != place) return@launch
            _choice.value = open.copy(detour = if (r == null) AheadDetour.NoRoute else AheadDetour.Ready(r.first - t.remainingS, r.second - t.remainingM))
        }
    }

    fun close() {
        job?.cancel()
        job = null
        _choice.value = null
    }

    /** "Add as stop": the trip goes on through it, placed in route order among the stops. */
    fun add() {
        val c = _choice.value ?: return
        close()
        val t = trip() ?: return
        val plan = AheadStop.plan(t.remaining, t.remainingAtM, c.place, c.atM, t.travelledM, t.destination, pendingNow())
        if (plan is AheadStop.Refused) {
            message(plan.note)
            return
        }
        val place = c.place
        pending = place
        pendingAtMs = now()
        _undo.value = null
        replan(
            (plan as AheadStop.Insert).stops,
            StopText.searching(place.name),
            null,
            AheadStop.addedSpoken(place.name),
            StopText.noRoute(place.name),
            {
                pending = null
                _undo.value = AheadUndo(place, now())
            },
            { pending = null },
        )
    }

    /** "Undo" on the confirmation: the trip goes on without the stop just added, asked nothing more. */
    fun undoAdd() {
        val u = _undo.value ?: return
        _undo.value = null
        val t = trip() ?: return
        val back = AheadStop.undo(t.remaining, u.place)
        if (back == null) {
            message(AheadStop.undoGone(u.place.name))
            return
        }
        replan(back, AheadStop.removing(u.place.name), AheadStop.removed(u.place.name), AheadStop.REMOVED_SPOKEN, AheadStop.undoFailed(u.place.name), {}, {})
    }

    /** The confirmation [u] has had its time (a newer one stays). */
    fun dismissUndo(u: AheadUndo) {
        if (_undo.value == u) _undo.value = null
    }

    /** The trip ended: nothing is kept. */
    fun reset() {
        close()
        _undo.value = null
        pending = null
    }
}
