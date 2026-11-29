package org.orbitmaps.app.packs

import java.io.EOFException
import java.io.FileNotFoundException
import java.io.IOException
import kotlin.random.Random

/**
 * Retry policy for region downloads: exponential backoff with jitter
 * ([baseMs], doubling up to [maxMs]) for up to [maxAttempts] failed attempts.
 * Network trouble and server errors (5xx, 408, 429) are retried; a missing file
 * (404) or a full disk are not. A file that fails its checksum is downloaded
 * once more (bytes can be damaged on the way), then the download stops: the
 * server is publishing a broken file. Each retry resumes where the previous
 * attempt stopped (PackStore keeps the bytes received so far).
 */
class Backoff(
    val baseMs: Long = 2_000,
    val maxMs: Long = 5 * 60_000,
    val maxAttempts: Int = 8,
    /** ± fraction of the delay, so phones that lost the same network do not all retry at once. */
    val jitter: Double = 0.2,
    private val random: Random = Random.Default,
) {
    init {
        require(baseMs > 0 && maxMs >= baseMs && maxAttempts >= 1 && jitter in 0.0..1.0) { "Invalid backoff" }
    }

    /** Delay before retry number [attempt] (1 after the first failure). */
    fun delayMs(attempt: Int): Long {
        val exp = (attempt - 1).coerceIn(0, 30)
        val plain = minOf(maxMs.toDouble(), baseMs * Math.pow(2.0, exp.toDouble()))
        val spread = if (jitter > 0) plain * jitter * (random.nextDouble() * 2 - 1) else 0.0
        return (plain + spread).toLong().coerceIn(1, maxMs)
    }

    /**
     * Whether to try again after [attempt] failed attempts, the last ending in
     * [error]; [integrityFailures] of them were checksum failures.
     */
    fun shouldRetry(attempt: Int, error: Throwable, integrityFailures: Int = 0): Boolean {
        if (attempt >= maxAttempts) return false
        if (isOutOfSpace(error)) return false
        if (error is PackIntegrityException) return integrityFailures <= MAX_INTEGRITY_RETRIES
        return isTransient(error)
    }

    companion object {
        const val MAX_INTEGRITY_RETRIES = 1

        /** Errors a later attempt can get past. */
        fun isTransient(error: Throwable): Boolean = when {
            isOutOfSpace(error) -> false
            error is PackHttpException -> error.code >= 500 || error.code == 408 || error.code == 429
            error is PackIntegrityException -> false
            // A local file that cannot be opened is not a network problem.
            error is FileNotFoundException -> false
            error is EOFException -> true
            error is IOException -> true
            else -> false
        }

        /** "No space left on device" (ENOSPC) while writing a file. */
        fun isOutOfSpace(error: Throwable): Boolean {
            var e: Throwable? = error
            var depth = 0
            while (e != null && depth++ < 8) {
                val m = e.message.orEmpty()
                if (m.contains("ENOSPC") || m.contains("No space left", ignoreCase = true)) return true
                e = e.cause
            }
            return false
        }
    }
}
