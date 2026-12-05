package org.orbitmaps.app.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.orbitmaps.app.packs.DownloadStatus
import org.orbitmaps.app.settings.OrbitSettings

class RegionListStatusTest {
    @Test
    fun loadingThenWhatTheListHolds() {
        assertNull(RegionListStatus.text(loading = false, listed = false, error = null, available = 0, installed = 0))
        assertEquals(RegionListStatus.LOADING, RegionListStatus.text(loading = true, listed = false, error = null, available = 0, installed = 0))
        // A refresh of a list already shown says it is loading again.
        assertEquals(RegionListStatus.LOADING, RegionListStatus.text(loading = true, listed = true, error = null, available = 2, installed = 0))
        assertEquals("1 region available", RegionListStatus.text(false, true, null, available = 1, installed = 0))
        assertEquals("2 regions available", RegionListStatus.text(false, true, null, available = 2, installed = 0))
        assertEquals("5 regions available · 1 on this phone", RegionListStatus.text(false, true, null, available = 5, installed = 1))
        assertEquals("Every region is on this phone", RegionListStatus.text(false, true, null, available = 0, installed = 2))
        assertEquals("No regions on this server yet", RegionListStatus.text(false, true, null, available = 0, installed = 0))
    }

    @Test
    fun anErrorIsTheStatus() {
        val e = "Could not load the pack list from http://10.0.2.2:8080/packs (timeout)"
        assertEquals(e, RegionListStatus.text(loading = false, listed = false, error = e, available = 0, installed = 0))
        // The list from before stays on screen; the line says why it was not refreshed.
        assertEquals(e, RegionListStatus.text(loading = false, listed = true, error = e, available = 3, installed = 0))
    }

    @Test
    fun statusNeverReusesTheTextsTheEmulatorTestLooksFor() {
        val all = listOf(
            RegionListStatus.text(true, false, null, 0, 0),
            RegionListStatus.text(false, true, null, 1, 0),
            RegionListStatus.text(false, true, null, 3, 2),
            RegionListStatus.text(false, true, null, 0, 1),
            RegionListStatus.text(false, true, null, 0, 0),
        ).map { it!! }
        for (s in all) {
            assertFalse(s, s.contains("on the map"))
            assertNotEquals("Download", s)
            assertNotEquals("Refresh", s)
        }
    }

    private fun key(
        status: String? = "1 region available",
        rows: List<String> = listOf("s-amsterdam"),
        active: String? = null,
        jobs: Map<String, DownloadStatus> = emptyMap(),
        checking: Set<String> = emptySet(),
        freeKnown: Boolean = true,
    ) = RegionListStatus.treeKey(status, rows, active, jobs, checking, freeKnown)

    @Test
    fun theTreeKeyChangesWithTheListNotWithProgress() {
        val loading = key(status = RegionListStatus.LOADING, rows = emptyList())
        val loaded = key()
        assertNotEquals("loading -> loaded sends an event", loading, loaded)

        // The same download at 10 % and at 60 %: same key, no event per percent.
        val running = key(jobs = mapOf("amsterdam" to DownloadStatus.RUNNING))
        assertEquals(running, key(jobs = mapOf("amsterdam" to DownloadStatus.RUNNING)))
        assertNotEquals(loaded, running)
        assertNotEquals(running, key(jobs = mapOf("amsterdam" to DownloadStatus.WAITING_FOR_WIFI)))

        // Installed and on the map: the row moves and says "on the map".
        val installed = key(status = "Every region is on this phone", rows = listOf("i-amsterdam"))
        assertNotEquals(installed, key(status = "Every region is on this phone", rows = listOf("i-amsterdam"), active = "amsterdam"))
        // An update becoming available marks the row.
        assertNotEquals(installed, key(status = "Every region is on this phone", rows = listOf("i-amsterdam+")))
        assertNotEquals(loaded, key(checking = setOf("amsterdam")))
        assertNotEquals(loaded, key(freeKnown = false))
    }

    @Test
    fun theTreeKeyDoesNotDependOnMapOrder() {
        val a = key(jobs = linkedMapOf("a" to DownloadStatus.QUEUED, "b" to DownloadStatus.RUNNING), checking = linkedSetOf("x", "y"))
        val b = key(jobs = linkedMapOf("b" to DownloadStatus.RUNNING, "a" to DownloadStatus.QUEUED), checking = linkedSetOf("y", "x"))
        assertEquals(a, b)
        assertTrue(a.isNotEmpty())
    }

    @Test
    fun theServerAddressIsNeverShownAndTheFooterIsShort() {
        // Orbit's own server: no line at all (with or without the trailing slash).
        assertNull(RegionListStatus.source(OrbitSettings.DEFAULT_PACKS_URL))
        assertNull(RegionListStatus.source(OrbitSettings.DEFAULT_PACKS_URL.trimEnd('/')))
        // Another server: a plain note, never the address.
        val own = RegionListStatus.source(OrbitSettings.EMULATOR_PACKS_URL)
        assertTrue(own != null && "own server" in own)
        assertFalse(own!!.contains("http") || own.contains("10.0.2.2") || own.contains("/"))
        // The footer: two short sentences instead of a paragraph, still the privacy promise.
        val words = RegionListStatus.FOOTER.split(Regex("\\s+")).size
        assertTrue("$words words", words <= 30)
        assertTrue("stay on this phone" in RegionListStatus.FOOTER)
        assertFalse("SHA-256" in RegionListStatus.FOOTER)
    }
}
