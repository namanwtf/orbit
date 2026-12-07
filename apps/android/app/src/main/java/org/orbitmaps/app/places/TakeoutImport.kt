package org.orbitmaps.app.places

import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.text.Normalizer
import java.util.zip.ZipInputStream

/** A file of a Google Takeout export, or the whole export's zip entry by entry. */
class TakeoutFile(val name: String, val bytes: ByteArray)

/**
 * One saved place of a Takeout export, as it was exported: [lat]/[lon] are
 * set when the file had a real position for it.
 */
data class TakeoutItem(
    val title: String,
    val address: String?,
    val note: String,
    val url: String?,
    val lat: Double?,
    val lon: Double?,
    /** The list it came from: the file's name ("Want to go", "Saved Places"). */
    val list: String,
)

class TakeoutParsed(val items: List<TakeoutItem>, val skippedFiles: List<String>)

/** A place a search found: name and position (the app maps its search hits to it). */
class NamedPoint(val name: String, val lat: Double, val lon: Double)

enum class TakeoutSource { FILE_POSITION, LINK, NAME_SEARCH }

class TakeoutResolved(
    val items: List<ImportItem>,
    val unresolved: List<TakeoutItem>,
    val counts: Map<TakeoutSource, Int>,
    val lists: List<String>,
)

/**
 * Reads what Google Takeout gives for saved places, entirely on the phone
 * (pure, unit-tested; no network):
 *
 * - "Maps (your places)": `Saved Places.json`, a GeoJSON FeatureCollection. A
 *   feature's `geometry.coordinates` are `[lon, lat]`, sometimes `[0, 0]` with
 *   the real position only in the link (`google_maps_url`) or in
 *   `Location → Geo Coordinates`; the name is `Title` or the location's name.
 *   Key spelling and case differ between export years, so keys are compared
 *   without case, spaces and underscores.
 * - "Saved": one CSV per list (`Title, Note, URL, Tags, Comment`); its links
 *   are often only a place name or an internal id.
 * - A `.zip` of the export is read directly: every `.csv` and GeoJSON `.json`
 *   inside is used, everything else is listed as skipped. A whole-account
 *   export also holds large files that are not places (location history,
 *   browser history): a `.csv`/`.json` outside the places folders ([placesPath])
 *   is read only up to [MAX_OTHER_BYTES], and any file past its limit, or past
 *   [MAX_ZIP_BYTES] for the zip as a whole, is listed as skipped instead of
 *   stopping the import.
 */
object TakeoutParser {
    const val MAX_FILE_BYTES = 64 * 1024 * 1024
    const val MAX_ZIP_BYTES = 256L * 1024 * 1024

    /** Largest `.csv`/`.json` read from a zip outside the places folders (a renamed or translated folder still fits). */
    const val MAX_OTHER_BYTES = 8 * 1024 * 1024
    const val MAX_ZIP_ENTRIES = 5000

    /** The file(s) behind [input]: a zip is expanded, anything else is one file. Throws IOException when unreadable. */
    @Throws(IOException::class)
    fun load(name: String, input: InputStream): List<TakeoutFile> {
        val buffered = input.buffered()
        buffered.mark(4)
        val head = ByteArray(4)
        val n = buffered.read(head)
        buffered.reset()
        val isZip = n == 4 && head[0] == 'P'.code.toByte() && head[1] == 'K'.code.toByte() && head[2].toInt() == 3 && head[3].toInt() == 4
        if (!isZip) return listOf(TakeoutFile(name, readCapped(buffered, MAX_FILE_BYTES.toLong())))
        val out = ArrayList<TakeoutFile>()
        var total = 0L
        ZipInputStream(buffered).use { zip ->
            var entries = 0
            while (true) {
                val e = zip.nextEntry ?: break
                if (++entries > MAX_ZIP_ENTRIES) throw IOException("Too many files in the zip")
                if (e.isDirectory) continue
                val lower = e.name.lowercase()
                // A zip of a zip is not opened; other files (photos, html) are not read at all.
                if (lower.startsWith("__macosx/") || !(lower.endsWith(".csv") || lower.endsWith(".json"))) {
                    out += TakeoutFile(e.name, ByteArray(0))
                    continue
                }
                // Too large for its kind, or for what is left of the zip's limit: skipped, the rest still read.
                val limit = minOf(if (placesPath(e.name)) MAX_FILE_BYTES.toLong() else MAX_OTHER_BYTES.toLong(), MAX_ZIP_BYTES - total)
                val bytes = if (e.size > limit) null else readUpTo(zip, limit)
                if (bytes == null) {
                    out += TakeoutFile(e.name, ByteArray(0))
                    continue
                }
                total += bytes.size
                out += TakeoutFile(e.name, bytes)
            }
        }
        return out
    }

    /**
     * Whether a zip entry is in a folder of the export that holds saved places:
     * "Saved" (one CSV per list), "Maps (your places)" (`Saved Places.json`) or
     * "My labeled places".
     */
    fun placesPath(path: String): Boolean {
        val p = path.lowercase().replace('\\', '/')
        return p.contains("/saved/") || p.startsWith("saved/") || "your places" in p || "labeled places" in p ||
            "labelled places" in p || p.substringAfterLast('/').startsWith("saved places")
    }

    private fun readCapped(input: InputStream, max: Long): ByteArray =
        readUpTo(input, max) ?: throw IOException("The file is too large")

    /** All of [input], or null (having read at most [max] bytes and one buffer) when it is longer than [max]. */
    private fun readUpTo(input: InputStream, max: Long): ByteArray? {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(64 * 1024)
        var total = 0L
        while (true) {
            val n = input.read(buf)
            if (n < 0) break
            total += n
            if (total > max) return null
            out.write(buf, 0, n)
        }
        return out.toByteArray()
    }

    /** Every place in [files]; files that hold none are named in `skippedFiles`. */
    fun parse(files: List<TakeoutFile>): TakeoutParsed {
        val items = ArrayList<TakeoutItem>()
        val skipped = ArrayList<String>()
        for (f in files) {
            val base = baseName(f.name)
            val lower = f.name.lowercase()
            val text = if (f.bytes.isEmpty()) null else String(f.bytes, Charsets.UTF_8).trimStart('﻿')
            val read = when {
                text == null -> null
                lower.endsWith(".csv") -> parseCsv(text, base)
                lower.endsWith(".json") -> parseJson(text, base)
                // A picked file with another or no extension: try both.
                else -> parseJson(text, base) ?: parseCsv(text, base)
            }
            if (read == null) skipped += f.name else items += read
        }
        return TakeoutParsed(items, skipped)
    }

    /** "Takeout/Saved/Want to go.csv" → "Want to go". */
    fun baseName(path: String): String {
        val file = path.substringAfterLast('/').substringAfterLast('\\')
        return file.substringBeforeLast('.', file).trim().ifEmpty { "Imported places" }
    }

    // ---- GeoJSON -----------------------------------------------------------------------

    /** The places of a `Saved Places.json`, or null when [text] is not a GeoJSON feature collection. */
    fun parseJson(text: String, list: String): List<TakeoutItem>? {
        val root = runCatching { JSONObject(text) }.getOrNull() ?: return null
        if (!root.optString("type").equals("FeatureCollection", ignoreCase = true)) return null
        val features = root.optJSONArray("features") ?: return null
        val out = ArrayList<TakeoutItem>(features.length())
        for (i in 0 until features.length()) {
            val f = features.optJSONObject(i) ?: continue
            val props = f.optJSONObject("properties") ?: JSONObject()
            val loc = ci(props, "location") as? JSONObject
            var lat: Double? = null
            var lon: Double? = null
            f.optJSONObject("geometry")?.optJSONArray("coordinates")?.let { c ->
                lon = c.optDouble(0, Double.NaN)
                lat = c.optDouble(1, Double.NaN)
            }
            if (!usable(lat, lon)) {
                lat = null; lon = null
                val geo = loc?.let { ci(it, "geocoordinates") } as? JSONObject
                val glat = geo?.let { num(ci(it, "latitude")) }
                val glon = geo?.let { num(ci(it, "longitude")) }
                if (usable(glat, glon)) { lat = glat; lon = glon }
            }
            val title = text(ci(props, "title")) ?: loc?.let { text(ci(it, "name")) ?: text(ci(it, "businessname")) }
            out += TakeoutItem(
                title = title ?: loc?.let { text(ci(it, "address")) } ?: "",
                address = loc?.let { text(ci(it, "address")) },
                note = listOfNotNull(text(ci(props, "note")), text(ci(props, "comment"))).distinct().joinToString("\n"),
                url = text(ci(props, "googlemapsurl")) ?: text(ci(props, "url")),
                lat = lat, lon = lon,
                list = list,
            )
        }
        return out
    }

    private fun usable(lat: Double?, lon: Double?): Boolean =
        lat != null && lon != null && lat.isFinite() && lon.isFinite() && lat in -90.0..90.0 && lon in -180.0..180.0 && !(lat == 0.0 && lon == 0.0)

    private fun norm(key: String) = key.lowercase().filter { it.isLetterOrDigit() }

    /** The value of the key that matches [name] ignoring case, spaces and underscores. */
    private fun ci(o: JSONObject, name: String): Any? {
        val keys = o.keys()
        while (keys.hasNext()) {
            val k = keys.next()
            if (norm(k) == name) return o.opt(k)
        }
        return null
    }

    private fun text(v: Any?): String? = (v as? String)?.trim()?.takeIf { it.isNotEmpty() }

    private fun num(v: Any?): Double? = when (v) {
        is Number -> v.toDouble()
        is String -> v.trim().toDoubleOrNull()
        else -> null
    }

    // ---- CSV -----------------------------------------------------------------------------

    /** The places of a list's CSV (needs a Title or URL column), or null when [text] is not one. */
    fun parseCsv(text: String, list: String): List<TakeoutItem>? {
        val rows = Csv.parse(text)
        val header = rows.firstOrNull()?.map { norm(it) } ?: return null
        val title = header.indexOf("title")
        val url = header.indexOf("url")
        if (title < 0 && url < 0) return null
        val note = header.indexOf("note")
        val comment = header.indexOf("comment")
        val out = ArrayList<TakeoutItem>()
        for (r in rows.drop(1)) {
            fun cell(i: Int) = if (i >= 0) r.getOrNull(i)?.trim()?.takeIf { it.isNotEmpty() } else null
            val t = cell(title)
            val u = cell(url)
            if (t == null && u == null) continue
            out += TakeoutItem(
                title = t ?: "",
                address = null,
                note = listOfNotNull(cell(note), cell(comment)).distinct().joinToString("\n"),
                url = u, lat = null, lon = null, list = list,
            )
        }
        return out
    }

    /** Resolves positions without any network: file position, then the link, then an offline name search. */
    suspend fun resolve(
        items: List<TakeoutItem>,
        search: suspend (String) -> List<NamedPoint>,
        progress: (done: Int, total: Int) -> Unit = { _, _ -> },
    ): TakeoutResolved {
        val resolved = ArrayList<ImportItem>(items.size)
        val unresolved = ArrayList<TakeoutItem>()
        val counts = HashMap<TakeoutSource, Int>()
        fun count(s: TakeoutSource) { counts[s] = (counts[s] ?: 0) + 1 }
        items.forEachIndexed { i, item ->
            progress(i, items.size)
            var lat = item.lat
            var lon = item.lon
            var how = TakeoutSource.FILE_POSITION
            var linkName: String? = null
            if (lat == null || lon == null) {
                lat = null; lon = null
                val target = item.url?.let { MapLinks.parse(it) }
                when (target) {
                    is LinkTarget.Point -> { lat = target.lat; lon = target.lon; how = TakeoutSource.LINK }
                    is LinkTarget.Search -> linkName = target.query
                    else -> Unit
                }
                if (lat == null) {
                    val hit = findByName(item, linkName, search)
                    if (hit != null) { lat = hit.lat; lon = hit.lon; how = TakeoutSource.NAME_SEARCH }
                }
            }
            if (lat == null || lon == null) {
                unresolved += item
            } else {
                count(how)
                val name = item.title.ifEmpty { linkName ?: Places.UNNAMED }
                resolved += ImportItem(name = name, lat = lat, lon = lon, note = item.note, lists = listOf(item.list))
            }
        }
        progress(items.size, items.size)
        return TakeoutResolved(resolved, unresolved, counts, items.map { it.list }.distinct())
    }

    private suspend fun findByName(item: TakeoutItem, linkName: String?, search: suspend (String) -> List<NamedPoint>): NamedPoint? {
        val names = listOfNotNull(item.title.ifEmpty { null }, linkName).distinct()
        if (names.isEmpty()) return null
        val queries = ArrayList<String>()
        item.address?.let { a -> names.firstOrNull()?.let { queries += "$it $a" } }
        queries += names
        for (q in queries.distinct()) {
            val hits = runCatching { search(q) }.getOrDefault(emptyList())
            hits.firstOrNull { h -> names.any { sameName(it, h.name) } }?.let { return it }
        }
        return null
    }

    /** Whether a search hit is the place [wanted] (one name holds the other, or most of the words match). */
    internal fun sameName(wanted: String, found: String): Boolean {
        val a = plain(wanted)
        val b = plain(found)
        if (a.isEmpty() || b.isEmpty()) return false
        if (a.contains(b) || b.contains(a)) return true
        val ta = a.split(' ').filter { it.length >= 3 }.toSet()
        val tb = b.split(' ').filter { it.length >= 3 }.toSet()
        if (ta.isEmpty() || tb.isEmpty()) return false
        val common = ta.intersect(tb).size
        return common >= 1 && common * 3 >= minOf(ta.size, tb.size) * 2
    }

    private fun plain(s: String): String =
        Normalizer.normalize(s, Normalizer.Form.NFD).replace(Regex("\\p{M}+"), "").lowercase()
            .map { if (it.isLetterOrDigit()) it else ' ' }.joinToString("").trim().replace(Regex(" +"), " ")
}

/** RFC 4180 CSV: quoted fields, doubled quotes, newlines inside quotes, CRLF or LF. */
object Csv {
    fun parse(text: String): List<List<String>> {
        val rows = ArrayList<List<String>>()
        var row = ArrayList<String>()
        val cell = StringBuilder()
        var quoted = false
        var i = 0
        var any = false
        fun endCell() { row.add(cell.toString()); cell.setLength(0) }
        fun endRow() {
            endCell()
            if (!(row.size == 1 && row[0].isEmpty())) rows += row
            row = ArrayList()
            any = false
        }
        while (i < text.length) {
            val c = text[i]
            when {
                quoted -> when {
                    c == '"' && text.getOrNull(i + 1) == '"' -> { cell.append('"'); i++ }
                    c == '"' -> quoted = false
                    else -> cell.append(c)
                }
                c == '"' && cell.isEmpty() -> { quoted = true; any = true }
                c == ',' -> { endCell(); any = true }
                c == '\r' -> { if (text.getOrNull(i + 1) == '\n') i++; endRow() }
                c == '\n' -> endRow()
                else -> { cell.append(c); any = true }
            }
            i++
        }
        if (any || cell.isNotEmpty() || row.isNotEmpty()) endRow()
        return rows
    }
}
