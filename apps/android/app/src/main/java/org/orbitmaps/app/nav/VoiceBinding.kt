package org.orbitmaps.app.nav

import java.util.concurrent.Executor

/**
 * When the speech engine may be spoken to, and what happens to a turn prompt that comes before.
 *
 * Binding a speech engine takes a moment, and a trip's first prompt comes in the same call that
 * starts the trip. So readiness is the app's own ([isReady], set once the engine reports it is
 * initialized, after its voice is chosen), and the latest turn prompt that comes before is held
 * and said once the engine is ready, unless a newer one replaced it, the trip stopped meanwhile
 * ([dropHeld]) or it is older than [HOLD_MS] (by then the car may be past the turn).
 *
 * Starting and freeing the engine run on [queue], the one speech thread, in the order asked: a
 * free asked before a start always runs before it, however long the thread is busy (loading a
 * voice can take seconds), so a later start can never be undone by an earlier free.
 *
 * [prepare] and [release] are called on the main thread; everything else runs on [queue].
 */
class VoiceBinding(
    private val queue: Executor,
    private val startEngine: () -> Unit,
    private val shutdownEngine: () -> Unit,
    private val speakTurn: (String) -> Unit,
    private val clockMs: () -> Long = { System.nanoTime() / 1_000_000 },
) {
    /** A start has been asked and no free since (main thread). */
    @Volatile
    var started = false
        private set

    @Volatile
    private var ready = false

    /** The latest turn prompt waiting for the engine, with when it came (speech thread only). */
    private var held: Pair<String, Long>? = null

    /** The engine is bound and its voice chosen: prompts go to it. */
    val isReady: Boolean get() = ready

    /** Bind a speech engine, unless one is bound or being bound. */
    fun prepare() {
        if (started) return
        started = true
        queue.execute {
            ready = false
            startEngine()
        }
    }

    /** Free the speech engine (after anything already queued); [before] runs first on the speech thread. */
    fun release(before: () -> Unit = {}) {
        if (!started) return
        started = false
        queue.execute {
            ready = false
            held = null
            before()
            shutdownEngine()
        }
    }

    /**
     * The engine reported it is initialized. Queued behind its voice set-up; [isCurrent] says on the
     * speech thread whether it is still the bound engine (not one freed since). Then the held prompt
     * is said, if it is still fresh.
     */
    fun onInitialized(isCurrent: () -> Boolean) {
        queue.execute {
            if (!isCurrent()) return@execute
            ready = true
            val h = held
            held = null
            if (h != null && clockMs() - h.second <= HOLD_MS) speakTurn(h.first)
        }
    }

    /** A turn prompt: said now when the engine is ready, else held in place of any older one. */
    fun turnPrompt(text: String) {
        queue.execute {
            if (ready) speakTurn(text) else held = text to clockMs()
        }
    }

    /** The trip stopped or its route was replaced: a held prompt is no longer for this trip. Speech thread. */
    fun dropHeld() {
        held = null
    }

    companion object {
        /** A held prompt older than this is not said: the car may already be past the turn. */
        const val HOLD_MS = 10_000L
    }
}
