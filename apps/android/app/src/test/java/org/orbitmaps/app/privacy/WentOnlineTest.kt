package org.orbitmaps.app.privacy

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.Locale

class WentOnlineTest {
    private val utc: ZoneId = ZoneOffset.UTC

    /** 2026-12-07 10:00 UTC. */
    private val now = 1_796_637_600_000L
    private val minute = 60_000L
    private val day = 24 * 60 * minute

    private fun entry(
        t: Long = now,
        host: String = "tiles.openfreemap.org",
        p: OnlinePurpose = OnlinePurpose.MAP,
        bytes: Long = 100,
        ok: Boolean = true,
        count: Int = 1,
        kept: Boolean = true,
    ) = OnlineEntry(t, host, p, bytes, ok, count, kept)

    @Test
    fun hostOfKeepsOnlyTheHostEvenWithAQuery() {
        assertEquals("photon.komoot.io", WentOnline.hostOf("https://photon.komoot.io/api?q=12+Baker+Street&lat=51.52&lon=-0.16"))
        assertEquals("photon.komoot.io", WentOnline.hostOf("https://photon.komoot.io?q=home"))
        assertEquals("photon.komoot.io", WentOnline.hostOf("https://photon.komoot.io#q=home"))
        assertEquals("photon.example", WentOnline.hostOf("https://user:secret@Photon.Example:8080/api?q=x"))
        // An '@' or a URL inside the query is never taken for the host.
        assertEquals("maps.app.goo.gl", WentOnline.hostOf("https://maps.app.goo.gl/abc?u=me@example.com&next=https://evil.example/"))
        assertEquals("[::1]", WentOnline.hostOf("http://[::1]:8002/route"))
        assertEquals("127.0.0.1", WentOnline.hostOf("http://127.0.0.1:1234/packs.json"))
        assertEquals("tiles.openfreemap.org", WentOnline.hostOf("https://tiles.openfreemap.org./planet"))
        assertNull(WentOnline.hostOf("not a url"))
        assertNull(WentOnline.hostOf("https:///path"))
        assertNull(WentOnline.hostOf("https://bad host/x"))
    }

    @Test
    fun cleanHostRefusesAnythingButAHostName() {
        assertEquals("api.openstreetmap.org", WentOnline.cleanHost("API.OpenStreetMap.org"))
        assertNull(WentOnline.cleanHost("photon.komoot.io/api?q=home"))
        assertNull(WentOnline.cleanHost("my house"))
        assertNull(WentOnline.cleanHost(""))
        assertNull(WentOnline.cleanHost(null))
        assertNull(WentOnline.cleanHost("a".repeat(254)))
    }

    @Test
    fun purposeFromSourceAndPath() {
        val app = OnlineSource.APP
        assertEquals(OnlinePurpose.REGION_LIST, WentOnline.purposeOf(app, "https://github.com/namanwtf/orbit/releases/download/packs-latest/packs.json"))
        assertEquals(OnlinePurpose.REGION_DOWNLOAD, WentOnline.purposeOf(app, "https://github.com/x/releases/download/packs-latest/delhi-ncr.pmtiles"))
        assertEquals(OnlinePurpose.REGION_DOWNLOAD, WentOnline.purposeOf(app, "https://example.org/packs/delhi-ncr-valhalla.tar.gz?x=1"))
        assertEquals(OnlinePurpose.SEARCH, WentOnline.purposeOf(app, "https://photon.komoot.io/api?q=route&lang=en"))
        assertEquals(OnlinePurpose.SEARCH, WentOnline.purposeOf(app, "https://my.server/photon/api/?q=x"))
        assertEquals(OnlinePurpose.ROUTE, WentOnline.purposeOf(app, "https://valhalla1.openstreetmap.de/route"))
        assertEquals(OnlinePurpose.MAP_REPORT, WentOnline.purposeOf(app, "https://api.openstreetmap.org/api/0.6/notes.json"))
        assertEquals(OnlinePurpose.UPDATE_CHECK, WentOnline.purposeOf(app, "https://github.com/namanwtf/orbit/releases/latest/download/update.json"))
        assertEquals(OnlinePurpose.UPDATE_DOWNLOAD, WentOnline.purposeOf(app, "https://github.com/namanwtf/orbit/releases/download/v1/orbit-arm64.apk"))
        assertEquals(OnlinePurpose.TIMETABLES, WentOnline.purposeOf(app, "https://example.org/packs/delhi-ncr-transit.db"))
        assertEquals(OnlinePurpose.OTHER, WentOnline.purposeOf(app, "https://example.org/"))
        // A query that looks like another purpose does not change it.
        assertEquals(OnlinePurpose.OTHER, WentOnline.purposeOf(app, "https://example.org/x?f=packs.json"))

        assertEquals(OnlinePurpose.MAP, WentOnline.purposeOf(OnlineSource.MAP, "https://tiles.openfreemap.org/planet"))
        assertEquals(OnlinePurpose.MAP, WentOnline.purposeOf(OnlineSource.MAP, "https://tiles.openfreemap.org/planet/20251203_001001_pt/9/360/215.pbf"))
        assertEquals(OnlinePurpose.MAP_LABELS, WentOnline.purposeOf(OnlineSource.MAP, "https://tiles.openfreemap.org/fonts/Noto%20Sans%20Regular/19968-20223.pbf"))
        assertEquals(OnlinePurpose.MAP_LABELS, WentOnline.purposeOf(OnlineSource.MAP, "https://glyphs.example/Noto Sans/0-255.pbf"))
        assertEquals(OnlinePurpose.SHORT_LINK, WentOnline.purposeOf(OnlineSource.SHORT_LINK, "https://maps.app.goo.gl/abc"))
    }

    @Test
    fun okStatusCountsRedirectsAsWorked() {
        assertTrue(WentOnline.okStatus(200))
        assertTrue(WentOnline.okStatus(206))
        assertTrue(WentOnline.okStatus(302))
        assertFalse(WentOnline.okStatus(404))
        assertFalse(WentOnline.okStatus(503))
        assertFalse(WentOnline.okStatus(0))
    }

    @Test
    fun requestsOfTheSameMinuteHostAndPurposeFoldIntoOneEntry() {
        var log = emptyList<OnlineEntry>()
        repeat(40) { log = WentOnline.add(log, entry(t = now + it * 100)) }
        assertEquals(1, log.size)
        assertEquals(40, log[0].count)
        assertEquals(4000L, log[0].bytes)
        // Interleaved with glyphs, still folded.
        log = WentOnline.add(log, entry(p = OnlinePurpose.MAP_LABELS))
        log = WentOnline.add(log, entry(t = now + 5_000))
        assertEquals(2, log.size)
        assertEquals(41, log[0].count)
        // A failure, another host, a Private-mode entry or the next minute: their own lines.
        log = WentOnline.add(log, entry(ok = false))
        log = WentOnline.add(log, entry(host = "photon.komoot.io", p = OnlinePurpose.SEARCH))
        log = WentOnline.add(log, entry(kept = false))
        log = WentOnline.add(log, entry(t = now + minute))
        assertEquals(6, log.size)
    }

    @Test
    fun theLogKeepsAtMost500EntriesAnd30Days() {
        var log = emptyList<OnlineEntry>()
        for (i in 0 until 600) log = WentOnline.add(log, entry(t = now + i * minute))
        assertEquals(500, log.size)
        assertEquals(now + 100 * minute, log.first().timeMs)
        assertEquals(now + 599 * minute, log.last().timeMs)

        val old = listOf(entry(t = now - 31 * day), entry(t = now - 29 * day), entry(t = now))
        assertEquals(listOf(now - 29 * day, now), WentOnline.prune(old, now).map { it.timeMs })
        // Whichever is smaller wins.
        assertEquals(listOf(now), WentOnline.prune(old, now, maxEntries = 1).map { it.timeMs })
    }

    @Test
    fun jsonLinesRoundTripAndSkipDamagedLines() {
        val e = entry(host = "photon.komoot.io", p = OnlinePurpose.SEARCH, bytes = 1234, ok = false, count = 3)
        val line = WentOnline.encode(e)
        assertFalse(line.contains('\n'))
        assertEquals(e, WentOnline.decode(line))
        assertNull(WentOnline.decode("{broken"))
        assertNull(WentOnline.decode("""{"t":1,"h":"photon.komoot.io/api?q=home","p":"search"}"""))
        assertEquals(OnlinePurpose.OTHER, WentOnline.decode("""{"t":1,"h":"x.org","p":"future"}""")!!.purpose)
        val text = WentOnline.encodeAll(listOf(entry(t = now), entry(t = now - 10, kept = false), entry(t = now - 20, host = "github.com")))
        assertEquals(2, text.lines().count { it.isNotBlank() })
        assertEquals(listOf("github.com", "tiles.openfreemap.org"), WentOnline.parse(text + "garbage\n\n").map { it.host })
    }

    @Test
    fun summaryLine() {
        assertEquals("Nothing went online today", WentOnline.summary(emptyList(), now, utc))
        assertEquals("Nothing went online today", WentOnline.summary(listOf(entry(t = now - day)), now, utc))
        assertEquals("1 request today: online map", WentOnline.summary(listOf(entry()), now, utc))
        val log = listOf(
            entry(count = 10),
            entry(host = "photon.komoot.io", p = OnlinePurpose.SEARCH, count = 2),
            entry(t = now - day, p = OnlinePurpose.ROUTE, count = 50),
        )
        assertEquals("12 requests today: online map, online search", WentOnline.summary(log, now, utc))
        val many = OnlinePurpose.entries.take(5).map { entry(p = it) }
        assertEquals("5 requests today: online map, map labels, region list and 2 more", WentOnline.summary(many, now, utc))
    }

    @Test
    fun groupedByDayThenPurposeThenHost() {
        val log = listOf(
            entry(t = now - day, host = "github.com", p = OnlinePurpose.REGION_LIST),
            entry(t = now - day, host = "release-assets.githubusercontent.com", p = OnlinePurpose.REGION_LIST, bytes = 5000),
            entry(t = now, count = 30, bytes = 3000),
            entry(t = now, host = "tiles.example", count = 2, ok = false, bytes = 0),
            entry(t = now, host = "photon.komoot.io", p = OnlinePurpose.SEARCH, count = 3),
        )
        val days = WentOnline.days(log, utc)
        assertEquals(listOf(LocalDate.of(2026, 12, 7), LocalDate.of(2026, 12, 6)), days.map { it.date })
        val today = days[0]
        assertEquals(35, today.count)
        assertEquals(listOf(OnlinePurpose.MAP, OnlinePurpose.SEARCH), today.purposes.map { it.purpose })
        val map = today.purposes[0]
        assertEquals(32, map.count)
        assertEquals(
            listOf(HostCount("tiles.openfreemap.org", 30, 0, 3000), HostCount("tiles.example", 2, 2, 0)),
            map.hosts,
        )
        assertEquals(2, days[1].purposes[0].hosts.size)
        assertEquals(5100L, days[1].bytes)
    }

    @Test
    fun dayLabelsAndCountLines() {
        val today = LocalDate.of(2026, 12, 7)
        assertEquals("Today", WentOnline.dayLabel(today, today, Locale.UK))
        assertEquals("Yesterday", WentOnline.dayLabel(today.minusDays(1), today, Locale.UK))
        assertEquals("Monday 30 November", WentOnline.dayLabel(LocalDate.of(2026, 11, 30), today, Locale.UK))
        assertEquals("Wednesday 31 December 2025", WentOnline.dayLabel(LocalDate.of(2025, 12, 31), today, Locale.UK))
        assertEquals("1 request", WentOnline.countLine(1))
        assertEquals("12 requests, 2 failed", WentOnline.countLine(12, 2))
    }
}
