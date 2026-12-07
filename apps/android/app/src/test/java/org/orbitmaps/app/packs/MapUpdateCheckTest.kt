package org.orbitmaps.app.packs

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.nio.file.Files

class MapUpdateCheckTest {
    private lateinit var dir: File

    @Before
    fun setUp() {
        dir = Files.createTempDirectory("updates").toFile()
    }

    @After
    fun tearDown() {
        dir.deleteRecursively()
    }

    private fun sha(c: Char) = c.toString().repeat(64)

    private fun file(name: String, bytes: Long, hash: Char, gz: Long? = null) =
        PackFile(name, bytes, sha(hash), gz?.let { PackFile("$name.gz", it, sha('f')) })

    private fun pack(id: String, version: String, mapHash: Char = 'a', map: Long = 10_000_000, extra: Map<PackKind, PackFile> = emptyMap(), superseded: List<String> = emptyList()) =
        RegionPack(
            id = id, name = id.replaceFirstChar { it.uppercase() }, bbox = listOf(1.0, 2.0, 3.0, 4.0), center = listOf(2.0, 3.0), version = version,
            files = mapOf(
                PackKind.MAP to file("$id.pmtiles", map, mapHash),
                PackKind.SEARCH to file("$id-search.json", 1000, 'b'),
                PackKind.FEATURES to file("$id-features.json", 1000, 'c'),
                PackKind.ROUTING to file("$id-valhalla.tar", 5000, 'd'),
            ) + extra,
            supersededBy = superseded,
        )

    /** The pack as installed: every file present on disk at its listed size. */
    private fun installed(p: RegionPack): InstalledRegion {
        val d = File(dir, p.id).apply { mkdirs() }
        p.files.values.forEach { File(d, it.name).apply { createNewFile() }.let { f -> java.io.RandomAccessFile(f, "rw").use { r -> r.setLength(it.bytes) } } }
        return InstalledRegion(p, d)
    }

    private fun manifest(vararg regions: RegionPack) = PackManifest(2, "2026-12-05T00:00:00Z", regions.toList())

    @Test
    fun aRegionWithNewFilesIsAnUpdateWithTheBytesItWouldDownload() {
        val old = installed(pack("delhi", "20261101", mapHash = 'a', map = 10_000_000))
        val new = pack("delhi", "20261202", mapHash = '9', map = 12_000_000)
        val u = MapUpdateCheck.updates(listOf(old), manifest(new))
        assertEquals(1, u.size)
        assertEquals("delhi", u[0].region.id)
        assertEquals(12_000_000L, u[0].downloadBytes) // only the changed map file
    }

    @Test
    fun theDownloadSizeIsTheGzipSizeWhereThereIsACopy() {
        val old = installed(pack("delhi", "20261101"))
        val new = pack("delhi", "20261202", extra = emptyMap()).let { p ->
            p.copy(files = p.files + (PackKind.MAP to file("delhi.pmtiles", 20_000_000, '9', gz = 8_000_000)))
        }
        assertEquals(8_000_000L, MapUpdateCheck.updates(listOf(old), manifest(new)).single().downloadBytes)
    }

    @Test
    fun unchangedOrMissingOrSupersededRegionsAreNotUpdates() {
        val same = installed(pack("delhi", "20261101"))
        val gone = installed(pack("goa", "20261101"))
        val split = installed(pack("netherlands", "20261101"))
        val m = manifest(
            pack("delhi", "20261101"),
            pack("netherlands", "20261202", mapHash = '8', superseded = listOf("netherlands-drenthe")),
        )
        assertTrue(MapUpdateCheck.updates(listOf(same, gone, split), m).isEmpty())
    }

    @Test
    fun anIncompleteFirstDownloadIsNotCompared() {
        val p = pack("delhi", "20261101")
        val partial = installed(p).copy(pending = setOf(PackKind.ROUTING))
        assertTrue(MapUpdateCheck.updates(listOf(partial), manifest(pack("delhi", "20261202", mapHash = '9'))).isEmpty())
    }

    @Test
    fun installedTerrainIsComparedButTerrainNotInstalledIsNot() {
        val terrain = mapOf(PackKind.TERRAIN to file("delhi-terrain.pmtiles", 30_000_000, '1'), PackKind.CONTOURS to file("delhi-contours.pmtiles", 9_000_000, '2'))
        // Terrain not installed, and the server has some: not an update, it is an opt-in download.
        val plain = installed(pack("delhi", "20261101"))
        assertTrue(MapUpdateCheck.updates(listOf(plain), manifest(pack("delhi", "20261101", extra = terrain))).isEmpty())
        // Terrain installed, and its tiles changed: counted.
        val withTerrain = installed(pack("delhi", "20261101", extra = terrain))
        val newer = terrain + (PackKind.TERRAIN to file("delhi-terrain.pmtiles", 31_000_000, '3'))
        val u = MapUpdateCheck.updates(listOf(withTerrain), manifest(pack("delhi", "20261101", extra = newer)))
        assertEquals(31_000_000L, u.single().downloadBytes)
    }

    @Test
    fun notificationTexts() {
        fun update(name: String, bytes: Long) = MapUpdate(pack(name.lowercase().replace(" ", "-"), "20261202").copy(name = name), bytes)
        assertEquals("Map updates available for Delhi NCR (12 MB)", MapUpdateCheck.notificationText(listOf(update("Delhi NCR", 12_000_000))))
        assertEquals("Map updates available for Delhi NCR and Goa (15 MB)", MapUpdateCheck.notificationText(listOf(update("Delhi NCR", 12_000_000), update("Goa", 3_000_000))))
        assertEquals("Map updates available for 3 regions (6 MB)", MapUpdateCheck.notificationText(listOf(update("A", 2_000_000), update("B", 2_000_000), update("C", 2_000_000))))
        assertEquals("1 MB", MapUpdateCheck.megabytes(10_000))
    }

    /** The weekly check as MapUpdateService runs it: the updates found, and the fingerprint stored once announced. */
    private fun check(installed: List<InstalledRegion>, m: PackManifest, last: String?): Pair<Boolean, String?> {
        val u = MapUpdateCheck.updates(installed, m)
        val notify = MapUpdateCheck.shouldNotify(u, last)
        return notify to if (notify) MapUpdateCheck.fingerprint(u) else if (u.isEmpty()) null else MapUpdateCheck.migrated(u, last)
    }

    @Test
    fun anUpdateAnnouncedBeforeTheUpgradeIsNotAnnouncedAgain() {
        // 1.1.13 announced Delhi NCR and Goa and stored "delhi:20261202,goa:20261202"; the user has not updated yet.
        val installedNow = listOf(installed(pack("delhi", "20261101")), installed(pack("goa", "20261101")))
        val m = manifest(pack("goa", "20261202", mapHash = '8'), pack("delhi", "20261202", mapHash = '9'))
        val updates = MapUpdateCheck.updates(installedNow, m)
        val legacy = "delhi:20261202,goa:20261202"
        assertEquals(legacy, MapUpdateCheck.legacyFingerprint(updates))
        val (notify, stored) = check(installedNow, m, legacy)
        assertFalse(notify)
        // Kept in today's form: still quiet the week after, and a later republish is news again.
        assertEquals(MapUpdateCheck.fingerprint(updates), stored)
        assertFalse(check(installedNow, m, stored).first)
        // An old fingerprint for other versions does not hold back a newer update.
        assertTrue(check(installedNow, m, "delhi:20261101,goa:20261202").first)
        assertEquals("other", MapUpdateCheck.migrated(updates, "other"))
    }

    /** [p] with its search file rebuilt (new places): same version, new hash and size. */
    private fun newSearch(p: RegionPack, hash: Char) = p.copy(files = p.files + (PackKind.SEARCH to file("${p.id}-search.json", 2000, hash)))

    @Test
    fun theSameUpdatesAreAnnouncedOnce() {
        val delhi = installed(pack("delhi", "20261101"))
        val goa = installed(pack("goa", "20261101"))
        val a = MapUpdateCheck.updates(listOf(delhi), manifest(pack("delhi", "20261202", mapHash = '9'))).single()
        val b = MapUpdateCheck.updates(listOf(goa), manifest(pack("goa", "20261202", mapHash = '8'))).single()
        // The order the regions come in does not matter.
        val fp = MapUpdateCheck.fingerprint(listOf(b, a))
        assertEquals(fp, MapUpdateCheck.fingerprint(listOf(a, b)))
        assertEquals(64, fp.length)
        assertTrue(MapUpdateCheck.shouldNotify(listOf(a, b), null))
        assertFalse(MapUpdateCheck.shouldNotify(listOf(a, b), fp))
        // Newer files for a region already announced are news again.
        val a2 = MapUpdateCheck.updates(listOf(delhi), manifest(pack("delhi", "20261209", mapHash = '7'))).single()
        assertTrue(MapUpdateCheck.shouldNotify(listOf(a2, b), fp))
        assertFalse(MapUpdateCheck.shouldNotify(emptyList(), null))
    }

    @Test
    fun aRepublishUnderTheSameVersionIsAnnouncedOnce() {
        // The 20261201 update is announced, and the user installs it before the next weekly check.
        val dec1 = pack("delhi", "20261201", mapHash = '9')
        val (announced, announcedFp) = check(listOf(installed(pack("delhi", "20261101"))), manifest(dec1), null)
        assertTrue(announced)
        val delhi = installed(dec1)
        // Then Delhi NCR is rebuilt from the same OpenStreetMap data with new search places: the version (the
        // data date) stays 20261201, only the search file changes. The old fingerprint was "delhi:20261201",
        // the same as the one stored for the first announcement, so this update was never announced.
        val republished = manifest(newSearch(dec1, '6'))
        val (first, stored) = check(listOf(delhi), republished, announcedFp)
        assertTrue(first)
        assertEquals(setOf(PackKind.SEARCH), MapUpdateCheck.updates(listOf(delhi), republished).single().files.keys)
        // Unchanged the week after: not again.
        val (second, storedAfter) = check(listOf(delhi), republished, stored)
        assertFalse(second)
        assertEquals(stored, storedAfter)
    }

    @Test
    fun nothingChangedIsNotAnnounced() {
        val p = pack("delhi", "20261201")
        val (notify, stored) = check(listOf(installed(p)), manifest(p), null)
        assertFalse(notify)
        assertNull(stored)
    }

    @Test
    fun announcedThenUnchangedIsNotAnnouncedAgain() {
        val p = pack("delhi", "20261201")
        val delhi = installed(p)
        val m = manifest(newSearch(p, '6'))
        val (first, stored) = check(listOf(delhi), m, null)
        assertTrue(first)
        repeat(3) { assertFalse(check(listOf(delhi), m, stored).first) }
        // Once installed (the check finds nothing), a later republish is announced again.
        val updated = installed(newSearch(p, '6'))
        val (none, cleared) = check(listOf(updated), m, stored)
        assertFalse(none)
        assertNull(cleared)
        assertTrue(check(listOf(updated), manifest(newSearch(p, '7')), cleared).first)
    }

    @Test
    fun updateNotes() {
        val old = pack("delhi", "20261201")
        // A later data date: the date, as before.
        assertEquals("Newer data (8 Dec 2026)", UpdateNote.line(old, pack("delhi", "20261208", mapHash = '9'), setOf(PackKind.MAP)))
        // Same data date, rebuilt: what changed and the day it was built, never "Newer data (1 Dec 2026)" again.
        val rebuilt = newSearch(old, '6').copy(builtAt = "2026-12-06T09:14:00Z")
        assertEquals("Updated place search (built 6 Dec 2026)", UpdateNote.line(old, rebuilt, setOf(PackKind.SEARCH)))
        assertEquals("Updated map and place search (built 6 Dec 2026)", UpdateNote.line(old, rebuilt, setOf(PackKind.SEARCH, PackKind.MAP)))
        assertEquals("Updated region data (built 6 Dec 2026)", UpdateNote.line(old, rebuilt, PackKind.DEFAULT))
        // A manifest without "built_at" (older pipeline): no date rather than a wrong one.
        assertEquals("Updated place search", UpdateNote.line(old, newSearch(old, '6'), setOf(PackKind.SEARCH)))
        // An older data date on the server is not "newer".
        assertEquals("Updated map", UpdateNote.line(old, pack("delhi", "20261101", mapHash = '9'), setOf(PackKind.MAP)))
        // Versions that are not dates: any other one is newer, shown as it is.
        assertEquals("Newer data (nightly-2)", UpdateNote.line(pack("delhi", "nightly-1"), pack("delhi", "nightly-2"), setOf(PackKind.MAP)))
    }

    @Test
    fun aBlankVersionIsNeverNewerData() {
        // The built-in region index has no version: never "Newer data ()" for a region on the phone.
        assertFalse(UpdateNote.newerData("20261201", ""))
        assertFalse(UpdateNote.newerData("nightly-1", " "))
        assertTrue(UpdateNote.newerData("20261201", "20261208"))
        assertFalse(UpdateNote.line(pack("delhi", "20261201"), pack("delhi", "", mapHash = '9'), setOf(PackKind.MAP)).startsWith("Newer data"))
    }

    @Test
    fun atMostOnceAWeekAndNeverInPrivateMode() {
        val day = 24L * 60 * 60 * 1000
        val now = 100 * day
        assertTrue(MapUpdateCheck.due(now, 0))
        assertFalse(MapUpdateCheck.due(now, now - 3 * day))
        assertFalse(MapUpdateCheck.due(now, now - 6 * day))
        assertTrue(MapUpdateCheck.due(now, now - 7 * day))
        // A last check in the future (the clock was set back) does not stop checks for good.
        assertTrue(MapUpdateCheck.due(now, now + 5 * day))
        assertTrue(MapUpdateCheck.mayCheck(enabled = true, privateMode = false))
        assertFalse(MapUpdateCheck.mayCheck(enabled = true, privateMode = true))
        assertFalse(MapUpdateCheck.mayCheck(enabled = false, privateMode = false))
    }

    @Test
    fun packDates() {
        assertEquals("2 Dec 2026", PackDate.format("20261202"))
        assertEquals("29 Feb 2028", PackDate.format("20280229"))
        assertNull(PackDate.format("20270229"))
        assertNull(PackDate.format("20261302"))
        assertNull(PackDate.format("2026-12-02"))
        assertNull(PackDate.format(""))
        assertEquals("Map data from 2 Dec 2026", PackDate.line("20261202"))
        // An installed region's line on Offline regions: a date people read, never the raw "20261204".
        assertEquals("Map data from 4 Dec 2026", PackDate.line("20261204"))
        assertEquals("Version nightly", PackDate.line("nightly"))
    }

    @Test
    fun theNotificationOpensOfflineRegions() {
        // It says "Open Offline regions to update": a tap goes there, not to the map.
        fun source(path: String) = listOf(File("src/main/java/org/orbitmaps/app/" + path), File("app/src/main/java/org/orbitmaps/app/" + path)).first { it.isFile }.readText()
        assertTrue(source("packs/MapUpdates.kt").contains("setAction(MainActivity.ACTION_OFFLINE_REGIONS)"))
        val activity = source("MainActivity.kt")
        val handled = activity.indexOf("if (intent.action == ACTION_OFFLINE_REGIONS) {")
        assertTrue(handled > 0)
        assertTrue(activity.indexOf("vm.show(Screen.PACKS)", handled) in handled..handled + 120)
        assertEquals("org.orbitmaps.app.action.OFFLINE_REGIONS", org.orbitmaps.app.MainActivity.ACTION_OFFLINE_REGIONS)
    }
}
