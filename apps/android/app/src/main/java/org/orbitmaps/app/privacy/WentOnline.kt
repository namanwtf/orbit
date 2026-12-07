package org.orbitmaps.app.privacy

import org.json.JSONObject
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * Why a request went online, in the words of docs/privacy-charter.md's table
 * ("Network calls"). [key] is what the log file stores; [label] is shown.
 */
enum class OnlinePurpose(val key: String, val label: String) {
    MAP("map", "Online map"),
    MAP_LABELS("labels", "Map labels"),
    REGION_LIST("region-list", "Region list"),
    REGION_DOWNLOAD("region-download", "Region download"),
    SEARCH("search", "Online search"),
    ROUTE("route", "Online route"),
    MAP_REPORT("map-report", "Map report"),
    TIMETABLES("timetables", "Timetables"),
    UPDATE_CHECK("update-check", "Update check"),
    UPDATE_DOWNLOAD("update-download", "Update download"),
    SHORT_LINK("short-link", "Short link"),
    OTHER("other", "Other"),
    ;

    companion object {
        fun ofKey(key: String): OnlinePurpose = entries.firstOrNull { it.key == key } ?: OTHER
    }
}

/** Which of the app's three ways onto the network made a request. */
enum class OnlineSource {
    /** The app's HTTP client (AppHttp) and its copies. */
    APP,

    /** MapLibre's HTTP client (map/MapHttp): online tiles, TileJSON, sprites and glyphs. */
    MAP,

    /** The short link lookup (places/HttpUrlTransport). */
    SHORT_LINK,
}

/**
 * One line of the "Went online" log: when, which host (never a path or a
 * query), why, how much came back and whether it worked. Requests to the
 * same host for the same reason in the same minute are kept as one entry
 * with a [count], so a screen of map tiles is a line, not hundreds.
 *
 * [kept] is false for an entry made in Private mode: it stays in memory
 * until Orbit closes and is never written to the file.
 */
data class OnlineEntry(
    val timeMs: Long,
    val host: String,
    val purpose: OnlinePurpose,
    val bytes: Long,
    val ok: Boolean,
    val count: Int = 1,
    val kept: Boolean = true,
)

data class HostCount(val host: String, val count: Int, val failed: Int, val bytes: Long)

data class PurposeGroup(val purpose: OnlinePurpose, val count: Int, val bytes: Long, val hosts: List<HostCount>)

data class OnlineDay(val date: LocalDate, val count: Int, val bytes: Long, val purposes: List<PurposeGroup>)

/**
 * The pure logic of the "Went online" view (Settings › Privacy): host-only
 * extraction, the purpose of a request, bounding the log, its JSON lines,
 * the one-line summary and the day/purpose grouping. No Android, no I/O.
 */
object WentOnline {
    /** At most this many entries are kept... */
    const val MAX_ENTRIES = 500

    /** ...and none older than this (whichever leaves fewer). */
    const val MAX_AGE_MS = 30L * 24 * 60 * 60 * 1000

    /** How far back [add] looks for an entry of the same minute to fold a request into. */
    private const val MERGE_SCAN = 32

    private const val MINUTE_MS = 60_000L

    /**
     * The host of [url], lower case, without user info, port, path, query or
     * fragment: "https://u:p@Photon.Example:8080/api?q=x" → "photon.example".
     * Null when [url] has no host.
     */
    fun hostOf(url: String): String? {
        val start = url.indexOf("://").let { if (it < 0) return null else it + 3 }
        // The authority ends at the first '/', '?' or '#': an '@' or ':' in the query is never read.
        var end = url.length
        for (i in start until url.length) {
            val ch = url[i]
            if (ch == '/' || ch == '?' || ch == '#' || ch == '\\') {
                end = i
                break
            }
        }
        var authority = url.substring(start, end)
        authority = authority.substringAfterLast('@')
        val host = if (authority.startsWith("[")) {
            authority.substringBefore(']', "").let { if (it.isEmpty()) return null else "$it]" }
        } else {
            authority.substringBefore(':')
        }
        return cleanHost(host)
    }

    /**
     * [host] as stored: lower case, only the characters a host name or IP
     * address can have, at most 253 of them; null for anything else, so no
     * path, query or text can ever end up in the log.
     */
    fun cleanHost(host: String?): String? {
        val h = host?.trim()?.trimEnd('.')?.lowercase(Locale.ROOT) ?: return null
        if (h.isEmpty() || h.length > 253) return null
        return h.takeIf { HOST.matches(it) }
    }

    private val HOST = Regex("""[a-z0-9._\-]+|\[[0-9a-f:.]+]""")

    /**
     * Why a request without a purpose tag went online, from its [source] and
     * the path of [url] (read here only, never stored). Calls the app makes
     * carry their purpose as a tag; this covers MapLibre's requests and is
     * the fallback for any other.
     */
    fun purposeOf(source: OnlineSource, url: String): OnlinePurpose {
        if (source == OnlineSource.SHORT_LINK) return OnlinePurpose.SHORT_LINK
        val path = pathOf(url).lowercase(Locale.ROOT)
        if (source == OnlineSource.MAP) {
            return if ("/fonts/" in path || GLYPH_RANGE.containsMatchIn(path)) OnlinePurpose.MAP_LABELS else OnlinePurpose.MAP
        }
        val name = path.substringAfterLast('/')
        return when {
            name == "packs.json" -> OnlinePurpose.REGION_LIST
            name == "update.json" -> OnlinePurpose.UPDATE_CHECK
            name.endsWith(".apk") -> OnlinePurpose.UPDATE_DOWNLOAD
            name == "route" -> OnlinePurpose.ROUTE
            name == "api" || path.endsWith("/api/") -> OnlinePurpose.SEARCH
            "/notes" in path -> OnlinePurpose.MAP_REPORT
            "transit" in name -> OnlinePurpose.TIMETABLES
            PACK_FILE.containsMatchIn(name) -> OnlinePurpose.REGION_DOWNLOAD
            else -> OnlinePurpose.OTHER
        }
    }

    private val GLYPH_RANGE = Regex("""/\d+-\d+\.pbf$""")
    private val PACK_FILE = Regex("""\.(pmtiles|tar|gz|zip|db|sqlite|bin|idx|json)$""")

    /** The path of [url], without query or fragment ("" when it has none). */
    private fun pathOf(url: String): String {
        val start = url.indexOf("://").let { if (it < 0) 0 else it + 3 }
        val slash = url.indexOf('/', start)
        if (slash < 0) return ""
        val stop = listOf(url.indexOf('?', slash), url.indexOf('#', slash)).filter { it >= 0 }.minOrNull() ?: url.length
        return url.substring(slash, stop)
    }

    /** True for an HTTP answer that counts as worked (1xx–3xx; a redirect is a hop that worked). */
    fun okStatus(code: Int): Boolean = code in 100..399

    /**
     * [entries] (oldest first) with [entry] added: folded into an entry of the
     * same minute, host, purpose, outcome and [OnlineEntry.kept] when one is
     * near the end, else appended; then bounded with [prune].
     */
    fun add(
        entries: List<OnlineEntry>,
        entry: OnlineEntry,
        now: Long = entry.timeMs,
        maxEntries: Int = MAX_ENTRIES,
        maxAgeMs: Long = MAX_AGE_MS,
    ): List<OnlineEntry> {
        val minute = Math.floorDiv(entry.timeMs, MINUTE_MS)
        val from = maxOf(0, entries.size - MERGE_SCAN)
        for (i in entries.indices.reversed()) {
            if (i < from) break
            val e = entries[i]
            if (Math.floorDiv(e.timeMs, MINUTE_MS) != minute) continue
            if (e.host == entry.host && e.purpose == entry.purpose && e.ok == entry.ok && e.kept == entry.kept) {
                val merged = e.copy(count = e.count + entry.count, bytes = e.bytes + entry.bytes)
                return prune(entries.toMutableList().also { it[i] = merged }, now, maxEntries, maxAgeMs)
            }
        }
        return prune(entries + entry, now, maxEntries, maxAgeMs)
    }

    /** [entries] (oldest first) without those older than [maxAgeMs] before [now], then at most the last [maxEntries]. */
    fun prune(entries: List<OnlineEntry>, now: Long, maxEntries: Int = MAX_ENTRIES, maxAgeMs: Long = MAX_AGE_MS): List<OnlineEntry> {
        val fresh = entries.filter { now - it.timeMs <= maxAgeMs }
        return if (fresh.size > maxEntries) fresh.takeLast(maxEntries) else fresh
    }

    /** One JSON line: `{"t":…,"h":"host","p":"map","b":…,"ok":true,"n":…}`. */
    fun encode(e: OnlineEntry): String = JSONObject()
        .put("t", e.timeMs)
        .put("h", e.host)
        .put("p", e.purpose.key)
        .put("b", e.bytes)
        .put("ok", e.ok)
        .put("n", e.count)
        .toString()

    /** The entry on [line], or null for a damaged line or one whose host is not a plain host name. */
    fun decode(line: String): OnlineEntry? = runCatching {
        val o = JSONObject(line)
        OnlineEntry(
            timeMs = o.getLong("t"),
            host = cleanHost(o.getString("h")) ?: return null,
            purpose = OnlinePurpose.ofKey(o.optString("p")),
            bytes = o.optLong("b", 0L).coerceAtLeast(0L),
            ok = o.optBoolean("ok", true),
            count = o.optInt("n", 1).coerceAtLeast(1),
        )
    }.getOrNull()

    /** Every readable line of [text], oldest first. */
    fun parse(text: String): List<OnlineEntry> =
        text.lineSequence().filter { it.isNotBlank() }.mapNotNull(::decode).sortedBy { it.timeMs }.toList()

    /** The file's text for [entries]: the kept ones only, one per line. */
    fun encodeAll(entries: List<OnlineEntry>): String = buildString {
        for (e in entries) if (e.kept) append(encode(e)).append('\n')
    }

    /**
     * The line under "Went online" in Settings: "Nothing went online today",
     * or "12 requests today: online map, online search" (the reasons, most
     * requests first, at most three).
     */
    fun summary(entries: List<OnlineEntry>, now: Long, zone: ZoneId): String {
        val today = dayOf(now, zone)
        val todays = entries.filter { dayOf(it.timeMs, zone) == today }
        val total = todays.sumOf { it.count }
        if (total == 0) return "Nothing went online today"
        val reasons = byPurpose(todays).map { it.first.label.lowercase(Locale.ROOT) }
        val shown = reasons.take(3).joinToString(", ") + if (reasons.size > 3) " and ${reasons.size - 3} more" else ""
        return "$total ${if (total == 1) "request" else "requests"} today: $shown"
    }

    /** [entries] grouped by local day (newest first), then by purpose (most requests first), then by host. */
    fun days(entries: List<OnlineEntry>, zone: ZoneId): List<OnlineDay> =
        entries.groupBy { dayOf(it.timeMs, zone) }
            .toSortedMap(reverseOrder())
            .map { (date, list) ->
                val purposes = byPurpose(list).map { (purpose, items) ->
                    val hosts = items.groupBy { it.host }.map { (host, hs) ->
                        HostCount(host, hs.sumOf { it.count }, hs.filter { !it.ok }.sumOf { it.count }, hs.sumOf { it.bytes })
                    }.sortedWith(compareByDescending<HostCount> { it.count }.thenBy { it.host })
                    PurposeGroup(purpose, items.sumOf { it.count }, items.sumOf { it.bytes }, hosts)
                }
                OnlineDay(date, list.sumOf { it.count }, list.sumOf { it.bytes }, purposes)
            }

    /** "Today", "Yesterday", "Monday 30 November" (with the year when it is not this year's). */
    fun dayLabel(date: LocalDate, today: LocalDate, locale: Locale = Locale.getDefault()): String = when (date) {
        today -> "Today"
        today.minusDays(1) -> "Yesterday"
        else -> date.format(DateTimeFormatter.ofPattern(if (date.year == today.year) "EEEE d MMMM" else "EEEE d MMMM yyyy", locale))
    }

    /** "1 request", "12 requests", with ", 2 failed" when some did not work. */
    fun countLine(count: Int, failed: Int = 0): String =
        "$count ${if (count == 1) "request" else "requests"}" + if (failed > 0) ", $failed failed" else ""

    fun dayOf(timeMs: Long, zone: ZoneId): LocalDate = Instant.ofEpochMilli(timeMs).atZone(zone).toLocalDate()

    private fun byPurpose(entries: List<OnlineEntry>): List<Pair<OnlinePurpose, List<OnlineEntry>>> =
        entries.groupBy { it.purpose }.toList()
            .sortedWith(compareByDescending<Pair<OnlinePurpose, List<OnlineEntry>>> { p -> p.second.sumOf { it.count } }.thenBy { it.first.ordinal })
}
