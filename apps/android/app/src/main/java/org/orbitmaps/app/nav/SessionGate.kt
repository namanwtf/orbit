package org.orbitmaps.app.nav

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlin.coroutines.cancellation.CancellationException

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
 * session is ended only through [close]. One piece of work is in the session at a time, the end
 * runs only once that work has finished, and nothing is let in after [close].
 *
 * No thread is ever blocked on the gate, the main thread least of all: it ends trips ([close]) and
 * puts in new routes ([ifOpen]) while Ferrostar processes fixes on a thread of its own. A caller
 * that finds the gate held hands what it brought (an end, a new route) to the holder, which runs
 * it right after its own work, before it lets go: on the holder's thread, then, in the order they
 * came, and work only while the gate is still open. The call returns at once. Only a fix
 * ([ifOpenSuspending]) waits its turn, and it waits suspended, without holding a thread; the holder
 * hands it the gate when it is done.
 *
 * The state is a flag ([busy]) changed with compare-and-set and a queue of what was handed on;
 * nothing runs in the background and nothing is polled. A holder looks at the queue once more
 * after letting go, so nothing handed on in that moment is left behind. Handing on, rather than
 * posting to a thread of the gate's own, keeps the order with no thread to wake: what was handed
 * on runs after the work in progress and before the next, and an end before anything that comes
 * after it (which then finds the gate closed). The gate is not tied to a thread, so even a fix
 * that resumed on another thread would still let go of it.
 */
class SessionGate {
    @Volatile
    private var open = true

    /** Someone holds the gate: work is going into the session, or what was handed on is being run. */
    private val busy = AtomicBoolean(false)

    /**
     * The thread holding the gate, so that a call from inside the work it is doing goes straight
     * through (as with a reentrant lock); null while the gate is being handed to a fix.
     */
    @Volatile
    private var holder: Thread? = null

    /** What callers who found the gate held have handed to its holder, in the order they came. */
    private val handedOn = ConcurrentLinkedQueue<Pending>()

    private sealed interface Pending

    /** A [close] that came while the gate was held. */
    private class End(val end: () -> Unit) : Pending

    /** An [ifOpen] that came while the gate was held. */
    private class Work(val work: () -> Unit) : Pending

    /** A fix ([ifOpenSuspending]) waiting for the gate. */
    private class Turn : Pending {
        val state = AtomicInteger(WAITING)
        val wake = CompletableDeferred<Unit>()
    }

    /** False once [close] has been called: nothing more reaches the session. */
    val isOpen: Boolean get() = open

    /**
     * [work] (which calls into the session) while the session is open, never at the same time as
     * other work or the end. Never waits: with the gate free [work] runs now, on this thread; while
     * another thread holds it, [work] is handed to that thread, which runs it right after what it is
     * doing if the gate is still open then. From inside the work in progress it runs now.
     *
     * False, and [work] never run, when [close] has already been called; true otherwise (run, or
     * handed on).
     */
    fun ifOpen(work: () -> Unit): Boolean {
        if (!open) return false
        val me = Thread.currentThread()
        if (holder === me) {
            work()
            return true
        }
        if (!busy.compareAndSet(false, true)) {
            handOn(Work(work))?.let { throw it }
            return true
        }
        holder = me
        return holding {
            if (open) {
                work()
                true
            } else {
                false
            }
        }
    }

    /**
     * [ifOpen] for a fix handed on to Ferrostar's collector, which is a suspend call; true if
     * [work] ran. While another holds the gate the fix waits for it, suspended (its thread is free
     * meanwhile), and goes in when that holder is done, unless the gate was closed in the meantime.
     *
     * Ferrostar's collector processes each fix in one plain call (`FerrostarCore.startNavigation`
     * collects with `onLocationUpdated`, which never suspends), so [work] runs on one thread from
     * start to end, and a [close] or [ifOpen] from inside it is recognised by that thread.
     */
    suspend fun ifOpenSuspending(work: suspend () -> Unit): Boolean {
        if (!open) return false
        if (holder === Thread.currentThread()) {
            work()
            return true
        }
        if (!busy.compareAndSet(false, true) && !awaitTurn()) return false
        holder = Thread.currentThread()
        return holding {
            if (open) {
                work()
                true
            } else {
                false
            }
        }
    }

    /**
     * Ends the session: no more work is let in from now on, then [end] runs (Ferrostar's
     * `stopNavigation`), exactly once and never at the same time as work in the session. Never
     * waits: with the gate free [end] runs now, on this thread; while another thread holds it, [end]
     * is handed to that thread, which runs it as soon as the work in progress has finished. Called
     * from inside that work (a fix that ends the trip) [end] runs now, and the rest of that fix is
     * not handed on to Ferrostar ([whileOpen]).
     */
    fun close(end: () -> Unit) {
        open = false
        val me = Thread.currentThread()
        if (holder === me) {
            end()
            return
        }
        if (!busy.compareAndSet(false, true)) {
            handOn(End(end))?.let { throw it }
            return
        }
        holder = me
        holding(end)
    }

    /**
     * [block], with the gate held by this thread, then lets go of it ([release]). A failure of
     * [block] is thrown after that; so is the first failure of what was handed on, if [block] had none.
     */
    private inline fun <R> holding(block: () -> R): R {
        val result = try {
            block()
        } catch (t: Throwable) {
            release()?.let { if (it !== t) t.addSuppressed(it) }
            throw t
        }
        release()?.let { throw it }
        return result
    }

    /**
     * Hands [p] to the holder; if the holder let go just before, takes the gate and runs it here.
     * The first failure of what was run here, if any.
     */
    private fun handOn(p: Pending): Throwable? {
        handedOn.add(p)
        if (!busy.compareAndSet(false, true)) return null
        holder = Thread.currentThread()
        return release()
    }

    /** Waits, suspended, until the gate is handed over: true then, false if it closed meanwhile. */
    private suspend fun awaitTurn(): Boolean {
        val turn = Turn()
        handOn(turn)?.let { failure ->
            // Something handed on failed when run here; if the gate was then handed to this very fix,
            // it lets go of it before the failure is thrown.
            if (!turn.state.compareAndSet(WAITING, GONE) && turn.state.get() == GIVEN) {
                holder = Thread.currentThread()
                release()?.let { if (it !== failure) failure.addSuppressed(it) }
            }
            throw failure
        }
        try {
            turn.wake.await()
        } catch (e: CancellationException) {
            // The fix was cancelled while waiting (Ferrostar's stop): it gives up its turn, unless the
            // gate was handed to it at that same moment; then it lets go of the gate before leaving.
            if (!turn.state.compareAndSet(WAITING, GONE) && turn.state.get() == GIVEN) {
                holder = Thread.currentThread()
                release()?.let { if (it !== e) e.addSuppressed(it) }
            }
            throw e
        }
        return turn.state.get() == GIVEN
    }

    /**
     * Lets go of the gate: first runs what was handed on meanwhile (ends always, work only while the
     * gate is open), or hands the gate to a waiting fix and stops there. After letting go it looks
     * at the queue once more: something handed on just then, by a caller who still found the gate
     * held, is run here unless another has taken the gate (it runs it then).
     *
     * The first failure of what was run here, for the caller to throw once the gate is let go.
     */
    private fun release(): Throwable? {
        var failure: Throwable? = null
        val me = Thread.currentThread()
        while (true) {
            holder = me
            while (true) {
                when (val next = handedOn.poll() ?: break) {
                    is End -> failure = keepFirst(failure, next.end)
                    is Work -> if (open) failure = keepFirst(failure, next.work)
                    is Turn -> {
                        if (!open) {
                            if (next.state.compareAndSet(WAITING, REFUSED)) next.wake.complete(Unit)
                            continue
                        }
                        holder = null
                        if (next.state.compareAndSet(WAITING, GIVEN)) {
                            // The gate is that fix's now (still busy); it lets go of it in its turn.
                            next.wake.complete(Unit)
                            return failure
                        }
                        holder = me
                    }
                }
            }
            holder = null
            busy.set(false)
            if (handedOn.isEmpty() || !busy.compareAndSet(false, true)) return failure
        }
    }

    /** Runs [block]; the first failure is kept (and thrown once the gate is let go), the rest go on. */
    private fun keepFirst(failure: Throwable?, block: () -> Unit): Throwable? = try {
        block()
        failure
    } catch (t: Throwable) {
        failure ?: t
    }

    private companion object {
        const val WAITING = 0
        const val GIVEN = 1
        const val REFUSED = 2
        const val GONE = 3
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
