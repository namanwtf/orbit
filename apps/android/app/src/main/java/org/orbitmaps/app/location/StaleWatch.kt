package org.orbitmaps.app.location

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Whether the browse map's position is old ([PositionAge.stale]), kept without a timer that ticks:
 * each fix ([note]) moves the one check to the moment that fix turns old ([PositionAge.msUntilStale]),
 * and nothing is scheduled while the position is already old (the next fix ends that) or while
 * nobody looks ([watch] off: navigating, a free drive, the app in the background).
 *
 * When the check comes due, [onDue] runs first: the view model reads the fixes the phone already
 * has (GpsLocationProvider.lastKnown), once, at the moment the position would turn old: another
 * app's newer fix keeps the dot live then. Standing still with a good signal the browse stream's
 * fixes a few metres from the last are noted here too (location/SameSpot), so the check does not
 * come due at all. Turning old or current never changes the GPS request (location/BrowseRequest).
 *
 * [schedule] runs its action after a delay (ms) and returns a function that cancels it; [now] is
 * the wall clock (fix times are UTC). [onChange] hears the newest fix and whether it is old after
 * each change (location/NetworkAutoWatch). Call from one thread (the main thread).
 */
class StaleWatch(
    private val now: () -> Long,
    private val schedule: (delayMs: Long, action: () -> Unit) -> (() -> Unit),
    private val onDue: () -> Unit = {},
    private val onChange: (newest: PositionAge.Stamp?, old: Boolean) -> Unit = { _, _ -> },
) {
    private val _stale = MutableStateFlow(false)

    /** The shown position is old and the map shows it: drawn grey, said so on "Show my position". */
    val stale: StateFlow<Boolean> = _stale.asStateFlow()

    /** The newest fix behind the shown position (a held one included: standing still, it is still current). */
    var newest: PositionAge.Stamp? = null
        private set

    private var watching = false
    private var cancel: (() -> Unit)? = null

    /** A fix behind the shown position; an older one than [newest] changes nothing. */
    fun note(stamp: PositionAge.Stamp) {
        val n = newest
        if (n != null && stamp.timeMs < n.timeMs) return
        newest = stamp
        recheck()
    }

    /** Whether the browse map shows the position now (the browse stream runs). */
    fun watch(on: Boolean) {
        if (watching == on) return
        watching = on
        recheck()
    }

    /** How old the shown position is now, or null without one. */
    fun ageMs(): Long? = newest?.let { PositionAge.ageMs(it.timeMs, now()) }

    /** Whether the newest fix is old now, whether or not the map is watched. */
    fun isOld(): Boolean = newest?.let { PositionAge.stale(it.timeMs, now()) } == true

    private fun recheck() {
        cancel?.invoke()
        cancel = null
        val n = newest
        val t = now()
        val old = n != null && PositionAge.stale(n.timeMs, t)
        _stale.value = watching && old
        onChange(n, old)
        if (!watching || n == null || old) return
        cancel = schedule(PositionAge.msUntilStale(n.timeMs, t)) {
            cancel = null
            onDue()
            recheck()
        }
    }
}
