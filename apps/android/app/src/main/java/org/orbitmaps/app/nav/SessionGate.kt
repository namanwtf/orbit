package org.orbitmaps.app.nav

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import java.util.concurrent.locks.ReentrantLock

/**
 * Keeps the end of one Ferrostar navigation session apart from the work that uses it: a position
 * being processed, a step passed by the app ([StepCatchUp]), a new route put in after a reroute.
 *
 * Ferrostar's `stopNavigation` cancels the coroutine that follows the GPS and then destroys the
 * session at once, without waiting for that coroutine: a fix it is processing at that moment (it
 * has read the session, not yet called into it) then calls into a destroyed session and the app
 * crashes ("NavigationSession object has already been destroyed"). The same holds for a step or a
 * route change asked from another thread. Each core gets one gate: the fixes Ferrostar follows
 * pass through it ([whileOpen]), the app's own calls into the session go through [ifOpen], and the
 * session is ended only through [close], which waits for the one piece of work in progress, if
 * any, and lets none through afterwards.
 *
 * Nothing runs in the background and nothing is polled: the lock is only ever waited for while a
 * session ends during a fix, for the few milliseconds that fix takes.
 */
class SessionGate {
    private val lock = ReentrantLock()

    /** Guarded by [lock]. */
    private var open = true

    /** False once [close] has started: nothing more reaches the session. */
    val isOpen: Boolean
        get() {
            lock.lock()
            try {
                return open
            } finally {
                lock.unlock()
            }
        }

    /**
     * [work] (which calls into the session) while the session is open, with [close] held off until
     * it has finished; false, and [work] not run, once [close] has started.
     */
    fun ifOpen(work: () -> Unit): Boolean {
        lock.lock()
        try {
            if (!open) return false
            work()
            return true
        } finally {
            lock.unlock()
        }
    }

    /**
     * [ifOpen] for a fix handed on to Ferrostar's collector, which is a suspend call. Ferrostar's
     * collector processes each fix in one plain call (`FerrostarCore.startNavigation` collects with
     * `onLocationUpdated`, which never suspends), so the lock is taken and given back on the same
     * thread, as [ReentrantLock] needs.
     */
    suspend fun ifOpenSuspending(work: suspend () -> Unit): Boolean {
        lock.lock()
        try {
            if (!open) return false
            work()
            return true
        } finally {
            lock.unlock()
        }
    }

    /**
     * Ends the session: no more work is let through, then [end] runs (Ferrostar's `stopNavigation`).
     * Waits for work in progress on another thread; called from inside that work (a fix that ends the
     * trip) it does not wait for itself, and the rest of that fix is not handed on ([whileOpen]).
     */
    fun close(end: () -> Unit) {
        lock.lock()
        try {
            open = false
            end()
        } finally {
            lock.unlock()
        }
    }
}

/**
 * This flow's items while [gate] is open, each handed on with the gate held: [before] is told of it
 * first (on the collector's thread), then it is emitted, unless the gate was closed meanwhile.
 * Once the gate is closed nothing more is emitted or told.
 */
fun <T> Flow<T>.whileOpen(gate: SessionGate, before: (T) -> Unit = {}): Flow<T> {
    val upstream = this
    return flow {
        upstream.collect { item ->
            gate.ifOpenSuspending {
                before(item)
                // [before] may have ended the trip (a close from inside the same fix).
                if (gate.isOpen) emit(item)
            }
        }
    }
}
