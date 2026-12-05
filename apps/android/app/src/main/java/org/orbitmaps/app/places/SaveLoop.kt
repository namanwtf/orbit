package org.orbitmaps.app.places

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.withContext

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
        var written = initial
        state.collectLatest { d ->
            if (d == written) failing.value = false
            var wait = retryMs
            while (d != written) {
                val ok = withContext(io) { runCatching { write(d) }.isSuccess }
                if (ok) {
                    written = d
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
