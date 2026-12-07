package org.orbitmaps.app.privacy

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

/** The store with every write run at once (Unconfined, no flush delay), so the file can be checked right after. */
class WentOnlineStoreTest {
    private val dir: File = Files.createTempDirectory("went-online").toFile().also { it.deleteOnExit() }
    private val file = File(dir, WentOnlineLog.FILE_NAME)
    private var clock = 1_796_637_600_000L
    private var privateMode = false

    private fun store() = WentOnlineStore(CoroutineScope(Dispatchers.Unconfined), Dispatchers.Unconfined, now = { clock }, flushDelayMs = 0)

    @Test
    fun aRequestIsKeptInMemoryAndInTheFileAsAHostOnly() {
        val s = store()
        s.attach(file) { privateMode }
        s.record("Photon.Komoot.IO", OnlinePurpose.SEARCH, 120, ok = true)
        assertEquals(listOf("photon.komoot.io"), s.entries.value.map { it.host })
        val text = file.readText()
        assertEquals(1, text.lines().count { it.isNotBlank() })
        assertEquals(s.entries.value, WentOnline.parse(text))
        // Something that is not a host name is never written as one.
        s.record("photon.komoot.io/api?q=home", OnlinePurpose.SEARCH, 0, ok = true)
        assertFalse(file.readText().contains("home"))
        assertEquals(WentOnlineStore.UNKNOWN_HOST, s.entries.value.last().host)
    }

    @Test
    fun privateModeKeepsEntriesInMemoryOnly() {
        val s = store()
        s.attach(file) { privateMode }
        privateMode = true
        s.record("tiles.openfreemap.org", OnlinePurpose.MAP, 10, ok = true)
        assertEquals(1, s.entries.value.size)
        assertFalse(file.exists())
        // Private mode off again: what was recorded in it is still never written.
        privateMode = false
        s.record("github.com", OnlinePurpose.REGION_LIST, 10, ok = true)
        assertEquals(2, s.entries.value.size)
        assertEquals(listOf("github.com"), WentOnline.parse(file.readText()).map { it.host })
    }

    @Test
    fun nothingIsWrittenBeforeTheLogIsSetUp() {
        val s = store()
        s.record("github.com", OnlinePurpose.REGION_LIST, 10, ok = true)
        assertFalse(file.exists())
        assertFalse(s.entries.value.single().kept)
    }

    @Test
    fun theFileIsReadBackAfterARestartWithoutOldEntries() {
        val day = 24 * 60 * 60_000L
        file.writeText(
            WentOnline.encodeAll(
                listOf(
                    OnlineEntry(clock - 40 * day, "old.example", OnlinePurpose.MAP, 1, true),
                    OnlineEntry(clock - day, "github.com", OnlinePurpose.REGION_LIST, 1, true),
                ),
            ) + "damaged line\n",
        )
        val s = store()
        s.attach(file) { privateMode }
        assertEquals(listOf("github.com"), s.entries.value.map { it.host })
        assertEquals(listOf("github.com"), WentOnline.parse(file.readText()).map { it.host })
    }

    @Test
    fun clearEmptiesMemoryAndFile() {
        val s = store()
        s.attach(file) { privateMode }
        s.record("github.com", OnlinePurpose.REGION_LIST, 10, ok = true)
        assertTrue(file.exists())
        s.clear()
        assertTrue(s.entries.value.isEmpty())
        assertFalse(file.exists())
    }
}
