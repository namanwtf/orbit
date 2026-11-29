package org.orbitmaps.app.nav

import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.TimeUnit

/**
 * The one thread every call into the speech engine runs on (language loading, speak, stop,
 * mute, shutdown). Android's TextToSpeech methods share one lock in the engine connection, so
 * a speak issued while a voice is still loading waits for it: on this thread it waits here,
 * never on the main thread or Ferrostar's location pipeline.
 *
 * One thread keeps the calls in the order they were made. After [close] nothing more runs:
 * later calls are dropped (the engine is gone), so no work reaches a shut-down executor.
 */
class SpeechQueue(
    private val executor: ExecutorService = Executors.newSingleThreadExecutor { r ->
        Thread(r, "orbit-voice-setup").apply { isDaemon = true }
    },
) : java.util.concurrent.Executor {
    @Volatile
    private var closed = false

    val isClosed: Boolean get() = closed

    /** Run [command] on the speech thread, after everything posted before it; dropped once closed. */
    @Synchronized
    override fun execute(command: Runnable) {
        if (closed) return
        try {
            executor.execute { runCatching { command.run() } }
        } catch (_: RejectedExecutionException) {
            // The executor was stopped elsewhere: nothing more may run.
        }
    }

    /**
     * Run [last] (the engine's shutdown) after everything already posted, then stop the thread.
     * Returns at once; the caller never waits for the engine.
     */
    @Synchronized
    fun close(last: () -> Unit = {}) {
        if (closed) return
        try {
            executor.execute { runCatching { last() } }
        } catch (_: RejectedExecutionException) {
        }
        closed = true
        executor.shutdown()
    }

    /** For tests: wait until the thread has finished after [close]. */
    fun awaitClosed(timeoutMs: Long): Boolean = executor.awaitTermination(timeoutMs, TimeUnit.MILLISECONDS)
}
