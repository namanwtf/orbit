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
 * A one-off notice (an alert in Alerts only, which binds the engine just for it) that comes before
 * the engine is ready is held the same way, up to [MAX_HELD_NOTICES] of them in order, and said
 * after the held turn prompt; only a free forgets them (a trip that stops still says its arrival).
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
    private val speakNotice: (String) -> Unit = {},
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

    /** Notices waiting for the engine, oldest first, with when each came (speech thread only). */
    private val heldNotices = ArrayList<Pair<String, Long>>()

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
            heldNotices.clear()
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
            val notices = heldNotices.toList()
            heldNotices.clear()
            for ((text, at) in notices) if (clockMs() - at <= HOLD_MS) speakNotice(text)
        }
    }

    /** A turn prompt: said now when the engine is ready, else held in place of any older one. */
    fun turnPrompt(text: String) {
        queue.execute {
            if (ready) speakTurn(text) else held = text to clockMs()
        }
    }

    /** A notice: said now when the engine is ready, else held behind any others. Speech thread. */
    fun notice(text: String) {
        if (ready) {
            speakNotice(text)
            return
        }
        if (heldNotices.size >= MAX_HELD_NOTICES) heldNotices.removeAt(0)
        heldNotices += text to clockMs()
    }

    /** The trip stopped or its route was replaced: a held prompt is no longer for this trip. Speech thread. */
    fun dropHeld() {
        held = null
    }

    companion object {
        /** A held prompt older than this is not said: the car may already be past the turn. */
        const val HOLD_MS = 10_000L

        /** Notices held at most while the engine binds; an older one makes way for a newer. */
        const val MAX_HELD_NOTICES = 3
    }
}
