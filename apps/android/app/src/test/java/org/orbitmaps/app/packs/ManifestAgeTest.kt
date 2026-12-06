package org.orbitmaps.app.packs

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test

class ManifestAgeTest {
    private val minute = 60_000L

    @Test
    fun aListReadMinutesAgoIsUsedAnOlderOneIsReadAgain() {
        val at = 5_000_000L
        assertFalse(ManifestAge.stale(at, at))
        assertFalse(ManifestAge.stale(at, at + 9 * minute))
        // The app process lived on for hours while the packs were republished: read the list again.
        assertTrue(ManifestAge.stale(at, at + 11 * minute))
        assertTrue(ManifestAge.stale(at, at + 14 * 60 * minute))
        // Never read, or a clock that went backwards (a reboot).
        assertTrue(ManifestAge.stale(0, at))
        assertTrue(ManifestAge.stale(null, at))
        assertTrue(ManifestAge.stale(at, at - minute))
    }

    @Test
    fun anUpdateUsesTheRegionAsPublishedNow() {
        fun pack(id: String, sha: String) = RegionPack(
            id = id, name = id, bbox = listOf(76.8, 28.3, 77.6, 28.9), center = listOf(77.2, 28.6), version = "20261201",
            files = mapOf(PackKind.SEARCH to PackFile("$id-search.json", 10, sha.padEnd(64, '0'))),
        )
        val old = listOf(pack("delhi-ncr", "d049d8d0bf"), pack("goa", "aaaa"))
        // Republished under the same version with a new search file; Goa is gone from the list.
        val fresh = PackManifest(2, "2026-12-06T20:24:41Z", listOf(pack("delhi-ncr", "ff6a0f507b")))
        val current = ManifestAge.current(old, fresh)
        assertEquals(listOf("delhi-ncr"), current.map { it.id })
        assertTrue(current.single().files.getValue(PackKind.SEARCH).sha256.startsWith("ff6a0f507b"))
    }

    @Test
    fun aReadAgainWaitsAFewSecondsAtMost() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val m = PackManifest(2, "2026-12-06T20:24:41Z", emptyList())
            // Answers in time: the fresh list.
            assertSame(m, ManifestAge.readWithin(scope, 2_000) { m })
            // Offline: the read fails, the caller goes on with the list it has.
            assertNull(ManifestAge.readWithin(scope, 2_000) { throw java.io.IOException("offline") })
            // A slow server: the wait ends, it does not take the read's full time.
            val start = System.nanoTime()
            assertNull(ManifestAge.readWithin(scope, 100) { delay(30_000); m })
            assertTrue((System.nanoTime() - start) / 1_000_000 < 10_000)
        } finally {
            scope.cancel()
        }
    }
}
