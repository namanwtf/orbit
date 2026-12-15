package org.orbitmaps.app.location

import android.location.Location
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * One request to the phone's network location ([NetworkLocation.once]): **Once** or **Always** on the
 * "No GPS yet" bar ([NetworkFix], ui/NoGpsBar), or Always by itself ([NetworkAutoWatch], [ask] with
 * `auto`). The position goes to the browse map ([show], which applies [NetworkFix.outcome]). One request
 * at a time; asking while one is under way does nothing. Nothing is remembered.
 *
 * After a tap, what became of it is said ([say]) unless the position is shown: the bar then says so
 * itself ("Rough position ±150 m · network"). A request by itself says nothing, whatever comes of it.
 * [asking] hears when a request starts and ends, so the bar can say it is asking.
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
    /** The position shown: the map may go there ([NetworkFix.focuses]); `auto` for a request by itself. */
    private val focus: (Location, NetworkFix.Outcome, Boolean) -> Unit = { _, _, _ -> },
    private val asking: (Boolean) -> Unit = {},
) {
    private var job: Job? = null

    /** A request is under way. */
    val busy: Boolean get() = job?.isActive == true

    fun availability(): NetworkFix.Availability = network.availability()

    /** One request; [auto] for one Orbit makes by itself (Always): silent. Whether a request started. */
    fun ask(auto: Boolean = false): Boolean {
        if (busy) return false
        NetworkFix.cannot(network.availability())?.let {
            if (!auto) say(NetworkFix.said(it))
            return false
        }
        asking(true)
        job = scope.launch {
            val mine = coroutineContext[Job]
            try {
                val loc = network.once(NetworkFix.TIMEOUT_MS)
                if (!browsing()) return@launch
                if (loc == null) {
                    if (!auto) say(NetworkFix.said(NetworkFix.TIMED_OUT))
                    return@launch
                }
                val outcome = show(loc)
                if (NetworkFix.focuses(outcome)) focus(loc, outcome, auto)
                if (!auto) NetworkFix.result(outcome)?.let { say(NetworkFix.said(it)) }
            } finally {
                // A request cancelled for a newer one: that one still asks.
                if (job == null || job === mine) asking(false)
            }
        }
        return true
    }

    /** Stops a request under way (Orbit left the map, Private mode on); nothing is said. */
    fun cancel() {
        job?.cancel()
        job = null
    }
}
