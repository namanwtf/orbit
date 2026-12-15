package org.orbitmaps.app.location

import android.location.Location
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * The "Use Wi-Fi & mobile network" tap ([NetworkFix]): one request to the phone's network location
 * ([NetworkLocation.once]), what it says while asking and after, and the position handed to the
 * browse map ([show], which applies [NetworkFix.outcome]). One request at a time; a second tap while
 * one is under way does nothing. Nothing is remembered: the next time it asks again.
 *
 * [browsing] is read when the position comes: a trip or a free drive started meanwhile, and the
 * position is dropped without a word (navigation has its own GPS stream). Call from the main thread.
 */
class NetworkAsk(
    private val scope: CoroutineScope,
    private val network: NetworkLocation,
    private val say: (NetworkFix.Note) -> Unit,
    private val browsing: () -> Boolean,
    private val show: (Location) -> NetworkFix.Outcome,
    /** A fix's accuracy (m) as the user reads distances: "150 m", "500 ft". */
    private val accuracyText: (Double) -> String,
    /** The position shown: the map goes there ([NetworkFix.focuses]). */
    private val focus: (Location) -> Unit = {},
) {
    private var job: Job? = null

    /** A request is under way. */
    val asking: Boolean get() = job?.isActive == true

    fun availability(): NetworkFix.Availability = network.availability()

    fun ask() {
        if (asking) return
        NetworkFix.cannot(network.availability())?.let {
            say(NetworkFix.said(it))
            return
        }
        say(NetworkFix.said(NetworkFix.ASKING))
        job = scope.launch {
            val loc = network.once(NetworkFix.TIMEOUT_MS)
            if (!browsing()) return@launch
            if (loc == null) {
                say(NetworkFix.said(NetworkFix.TIMED_OUT))
                return@launch
            }
            val outcome = show(loc)
            if (NetworkFix.focuses(outcome)) focus(loc)
            val accuracy = loc.takeIf { it.hasAccuracy() }?.accuracy?.toDouble()?.let(accuracyText)
            say(NetworkFix.said(NetworkFix.result(outcome, accuracy)))
        }
    }
}
