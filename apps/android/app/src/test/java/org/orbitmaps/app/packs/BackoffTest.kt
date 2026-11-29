package org.orbitmaps.app.packs

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.FileNotFoundException
import java.io.IOException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import kotlin.random.Random

class BackoffTest {
    @Test
    fun delaysDoubleUpToTheCap() {
        val b = Backoff(baseMs = 2_000, maxMs = 60_000, jitter = 0.0)
        assertEquals(listOf(2_000L, 4_000L, 8_000L, 16_000L, 32_000L, 60_000L, 60_000L), (1..7).map(b::delayMs))
        // No overflow for absurd attempt numbers.
        assertEquals(60_000L, b.delayMs(10_000))
    }

    @Test
    fun jitterStaysWithinItsBand() {
        val b = Backoff(baseMs = 10_000, maxMs = 600_000, jitter = 0.2, random = Random(7))
        repeat(200) {
            val d = b.delayMs(1)
            assertTrue("$d", d in 8_000..12_000)
        }
        val spread = (1..50).map { b.delayMs(3) }.toSet()
        assertTrue("jitter spreads retries", spread.size > 10)
    }

    @Test
    fun networkTroubleAndServerErrorsAreRetried() {
        val b = Backoff(maxAttempts = 5)
        assertTrue(b.shouldRetry(1, IOException("unexpected end of stream")))
        assertTrue(b.shouldRetry(1, SocketTimeoutException()))
        assertTrue(b.shouldRetry(1, UnknownHostException("github.com")))
        assertTrue(b.shouldRetry(1, PackHttpException(503, "HTTP 503")))
        assertTrue(b.shouldRetry(1, PackHttpException(429, "HTTP 429")))
        assertTrue(b.shouldRetry(4, IOException()))
        assertFalse("attempts are capped", b.shouldRetry(5, IOException()))
    }

    @Test
    fun permanentErrorsAreNot() {
        val b = Backoff()
        assertFalse(b.shouldRetry(1, PackHttpException(404, "HTTP 404")))
        assertFalse(b.shouldRetry(1, PackHttpException(403, "HTTP 403")))
        assertFalse(b.shouldRetry(1, FileNotFoundException("/data/…/amsterdam.pmtiles.part")))
        assertFalse(b.shouldRetry(1, IOException("write failed: ENOSPC (No space left on device)")))
        assertFalse(b.shouldRetry(1, RuntimeException("wrapped", IOException("No space left on device"))))
        assertFalse(b.shouldRetry(1, IllegalStateException("bug")))
    }

    @Test
    fun aChecksumFailureIsRetriedOnce() {
        val b = Backoff()
        val e = PackIntegrityException("amsterdam.pmtiles: expected …")
        assertTrue(b.shouldRetry(1, e, integrityFailures = 1))
        assertFalse(b.shouldRetry(2, e, integrityFailures = 2))
    }
}
