package org.orbitmaps.app.places

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicReference

/**
 * The writer behind the saved-places and tracks books: every new value of a state is written to disk
 * in order, on the IO dispatcher, and a value counts as written only once [write] has returned.
 *
 * A write that fails (a full disk, storage gone) is tried again after [retryMs], doubling up to
 * [MAX_RETRY_MS], until it works or a newer value replaces it (the newer value is written instead; it
 * carries the earlier edit too). [failing] is true while the newest value is not on disk, so the app
 * can tell the user instead of losing the edit silently when the process ends.
 */
object SaveLoop {
    const val RETRY_MS = 5_000L
    const val MAX_RETRY_MS = 60_000L

    suspend fun <T> run(
        state: StateFlow<T>,
        initial: T,
        io: CoroutineDispatcher,
        failing: MutableStateFlow<Boolean>,
        retryMs: Long = RETRY_MS,
        write: (T) -> Unit,
    ) {
        // What is on disk now. Recorded on the IO thread as soon as [write] returns: a newer value
        // cancels this collector, and a write that already landed must still count even when the
        // cancelled collector never resumes to see it. Otherwise going back to the value from before
        // (Discard just after a write) would be taken as already on disk and the file left as it was.
        val written = AtomicReference(initial)
        state.collectLatest { d ->
            if (d == written.get()) failing.value = false
            var wait = retryMs
            while (d != written.get()) {
                val ok = withContext(io) { runCatching { write(d) }.isSuccess.also { if (it) written.set(d) } }
                if (ok) {
                    failing.value = false
                } else {
                    failing.value = true
                    delay(wait)
                    wait = (wait * 2).coerceAtMost(MAX_RETRY_MS)
                }
            }
        }
    }
}
