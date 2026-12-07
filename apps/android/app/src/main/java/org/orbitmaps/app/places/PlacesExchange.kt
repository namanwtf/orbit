package org.orbitmaps.app.places

import org.json.JSONArray
import org.json.JSONObject
import org.orbitmaps.app.geo.LngLat
import org.orbitmaps.app.tracks.GpxWriter
import org.w3c.dom.Element
import java.io.ByteArrayInputStream
import java.time.Instant
import java.time.format.DateTimeFormatter
import java.util.Locale
import javax.xml.parsers.DocumentBuilderFactory
import kotlin.math.abs

/** One place read from a file, before it is merged into the saved places. */
data class ImportItem(
    val name: String,
    val lat: Double,
    val lon: Double,
    val kind: String? = null,
    val note: String = "",
    /** Names of the lists it belongs to. */
    val lists: List<String> = emptyList(),
    /** Only a backup file knows it; anything else is a plain saved place. */
    val role: PlaceRole? = null,
)

/** A list described by a backup file (the colour as a [ListColors] id). */
data class ListSpec(val name: String, val color: String? = null, val onMap: Boolean? = null)

class ParsedPlaces(val items: List<ImportItem>, val lists: List<ListSpec>, val skipped: Int = 0)

data class MergeResult(val data: PlacesData, val added: Int, val merged: Int)

/**
 * Adds imported places to the saved places (pure, unit-tested). A place that
 * is already saved (on the very spot, or with the same name within
 * [PlacesData.SAME_SPOT_M]; see [Places.sameSpot]) is not added again: it gets the lists of the import and its note when it had none, so
 * importing the same file twice changes nothing. Lists are matched by name
 * (ignoring case); a list the import names that does not exist yet is created.
 */
object PlacesMerge {
    fun apply(data: PlacesData, items: List<ImportItem>, specs: List<ListSpec>, now: Long, newId: () -> String): MergeResult {
        var lists = data.lists
        fun listId(name: String, spec: ListSpec?): String? {
            val clean = name.trim().take(Places.MAX_LIST_NAME)
            if (clean.isEmpty()) return null
            lists.firstOrNull { it.name.equals(clean, ignoreCase = true) }?.let { return it.id }
            if (lists.size >= Places.MAX_LISTS) return null
            val color = ListColors.valid(spec?.color) ?: ListColors.PALETTE[lists.size % ListColors.PALETTE.size].first
            val created = PlaceList(newId(), clean, color, spec?.onMap ?: true)
            lists = lists + created
            return created.id
        }
        // Lists a backup describes are made first, with their colours, even when empty.
        for (s in specs) listId(s.name, s)
        val specByName = specs.associateBy { it.name.trim().lowercase() }

        val saved = ArrayList(data.saved)
        var homeTaken = saved.any { it.role == PlaceRole.HOME }
        var workTaken = saved.any { it.role == PlaceRole.WORK }
        var added = 0
        var merged = 0
        for (item in items) {
            val p = LngLat(item.lon, item.lat)
            if (!Places.valid(p)) continue
            val ids = item.lists.mapNotNull { listId(it, specByName[it.trim().lowercase()]) }
            val at = nearest(saved, item.lat, item.lon, item.name.trim().take(Places.MAX_NAME).ifEmpty { Places.UNNAMED })
            if (at >= 0) {
                val e = saved[at]
                saved[at] = e.copy(
                    note = e.note.ifEmpty { item.note.trim().take(Places.MAX_NOTE) },
                    lists = e.lists + ids.distinct().filter { it !in e.lists },
                )
                merged++
                continue
            }
            var role = item.role ?: PlaceRole.STARRED
            if (role == PlaceRole.HOME) { if (homeTaken) role = PlaceRole.STARRED else homeTaken = true }
            if (role == PlaceRole.WORK) { if (workTaken) role = PlaceRole.STARRED else workTaken = true }
            saved += SavedPlace(
                id = newId(),
                name = item.name.trim().take(Places.MAX_NAME).ifEmpty { Places.UNNAMED },
                kind = item.kind?.ifEmpty { null },
                lat = item.lat,
                lon = item.lon,
                role = role,
                savedAt = now,
                note = item.note.trim().take(Places.MAX_NOTE),
                lists = ids.distinct(),
            )
            added++
        }
        return MergeResult(data.copy(saved = saved, lists = lists), added, merged)
    }

    /** Index of the saved place that is this one, or -1; a cheap latitude test first, so thousands of places stay fast. */
    private fun nearest(saved: List<SavedPlace>, lat: Double, lon: Double, name: String): Int {
        var best = -1
        var bestD = Double.MAX_VALUE
        for (i in saved.indices) {
            val s = saved[i]
            if (abs(s.lat - lat) > 0.0003) continue
            val d = org.orbitmaps.app.geo.haversine(s.position, LngLat(lon, lat))
            if (d < bestD && Places.sameSpot(d, s.name, name, PlacesData.SAME_SPOT_M)) { best = i; bestD = d }
        }
        return best
    }
}

/**
 * Saved places as files, for a backup the user keeps (pure, unit-tested):
 *
 * - GeoJSON: one Point feature per place (`name`, `kind`, `role`, `note`,
 *   `lists` by name, `savedAt`), plus an `orbit` member with the lists and their
 *   colours. Every Orbit field is in it, so it restores the places as they were.
 * - GPX: one waypoint per place and list (`name`, `desc` = the note, `type` =
 *   the list), readable by other map apps; a place in two lists is two
 *   waypoints, which importing here puts back as one place in two lists.
 *
 * Reading ([parse]) takes either, and also plain GeoJSON / GPX waypoints from
 * other tools. Nothing is fetched or sent.
 */
object PlacesExchange {
    const val FILE_BASE = "orbit-saved-places"
    const val MAX_BYTES = 32 * 1024 * 1024

    fun geoJson(data: PlacesData): String {
        val names = data.lists.associate { it.id to it.name }
        val features = JSONArray()
        for (s in data.saved) {
            val props = JSONObject()
                .put("name", s.name).put("kind", s.kind ?: JSONObject.NULL).put("role", s.role.id)
                .put("note", s.note).put("lists", JSONArray(s.lists.mapNotNull { names[it] })).put("savedAt", s.savedAt)
            features.put(
                JSONObject().put("type", "Feature").put("id", s.id).put("properties", props)
                    .put("geometry", JSONObject().put("type", "Point").put("coordinates", JSONArray().put(s.lon).put(s.lat))),
            )
        }
        val lists = JSONArray()
        for (l in data.lists) lists.put(JSONObject().put("name", l.name).put("color", l.color).put("hex", ListColors.hex(l.color)).put("onMap", l.onMap))
        return JSONObject()
            .put("type", "FeatureCollection")
            .put("name", "Orbit saved places")
            .put("orbit", JSONObject().put("version", 1).put("lists", lists))
            .put("features", features)
            .toString(1)
    }

    fun gpx(data: PlacesData): String {
        val names = data.lists.associate { it.id to it.name }
        val sb = StringBuilder(data.saved.size * 160 + 300)
        sb.append("""<?xml version="1.0" encoding="UTF-8"?>""").append('\n')
        sb.append("""<gpx version="1.1" creator="Orbit" xmlns="http://www.topografix.com/GPX/1/1">""").append('\n')
        sb.append("  <metadata><name>Orbit saved places</name></metadata>\n")
        for (s in data.saved) {
            val listNames = s.lists.mapNotNull { names[it] }
            for (listName in listNames.ifEmpty { listOf(null) }) {
                sb.append("  <wpt lat=\"").append(num(s.lat)).append("\" lon=\"").append(num(s.lon)).append("\">")
                if (s.savedAt > 0) sb.append("<time>").append(DateTimeFormatter.ISO_INSTANT.format(Instant.ofEpochMilli(s.savedAt))).append("</time>")
                sb.append("<name>").append(GpxWriter.escape(s.name)).append("</name>")
                if (s.note.isNotEmpty()) sb.append("<desc>").append(GpxWriter.escape(s.note)).append("</desc>")
                if (listName != null) sb.append("<type>").append(GpxWriter.escape(listName)).append("</type>")
                sb.append("</wpt>\n")
            }
        }
        sb.append("</gpx>\n")
        return sb.toString()
    }

    private fun num(v: Double): String = String.format(Locale.ROOT, "%.7f", v).trimEnd('0').trimEnd('.')

    /** Places in a GeoJSON or GPX file; null when it is neither. */
    fun parse(bytes: ByteArray): ParsedPlaces? {
        if (bytes.isEmpty() || bytes.size > MAX_BYTES) return null
        val text = String(bytes, Charsets.UTF_8).trimStart('﻿', ' ', '\n', '\r', '\t')
        return when {
            text.startsWith("{") -> runCatching { parseGeoJson(text) }.getOrNull()
            text.startsWith("<") -> parseGpx(bytes)
            else -> null
        }
    }

    fun parseGeoJson(text: String): ParsedPlaces? {
        val root = JSONObject(text)
        val features = when (root.optString("type")) {
            "FeatureCollection" -> root.optJSONArray("features") ?: return null
            "Feature" -> JSONArray().put(root)
            else -> return null
        }
        val specs = ArrayList<ListSpec>()
        root.optJSONObject("orbit")?.optJSONArray("lists")?.let { a ->
            for (i in 0 until a.length()) {
                val e = a.optJSONObject(i) ?: continue
                val name = e.optString("name", "").trim().ifEmpty { continue }
                specs += ListSpec(name, ListColors.valid(e.optString("color", "")) ?: ListColors.fromHex(e.optString("hex", "")), if (e.has("onMap")) e.optBoolean("onMap", true) else null)
            }
        }
        val items = ArrayList<ImportItem>()
        var skipped = 0
        for (i in 0 until features.length()) {
            val f = features.optJSONObject(i) ?: continue
            val coords = f.optJSONObject("geometry")?.takeIf { it.optString("type") == "Point" }?.optJSONArray("coordinates")
            val lon = coords?.optDouble(0, Double.NaN) ?: Double.NaN
            val lat = coords?.optDouble(1, Double.NaN) ?: Double.NaN
            if (!Places.valid(LngLat(lon, lat))) { skipped++; continue }
            val p = f.optJSONObject("properties") ?: JSONObject()
            val lists = ArrayList<String>()
            p.optJSONArray("lists")?.let { a -> for (j in 0 until a.length()) a.optString(j, "").trim().takeIf { it.isNotEmpty() }?.let(lists::add) }
            first(p, "list")?.let { if (it !in lists) lists += it }
            items += ImportItem(
                name = first(p, "name", "Name", "title", "Title") ?: "",
                lat = lat, lon = lon,
                kind = first(p, "kind"),
                note = first(p, "note", "description", "desc", "comment", "Comment") ?: "",
                lists = lists,
                role = PlaceRole.entries.firstOrNull { it.id == p.optString("role", "") },
            )
        }
        return ParsedPlaces(items, specs, skipped)
    }

    private fun first(p: JSONObject, vararg keys: String): String? {
        for (k in keys) {
            if (p.isNull(k)) continue
            val v = p.optString(k, "").trim()
            if (v.isNotEmpty()) return v
        }
        return null
    }

    fun parseGpx(bytes: ByteArray): ParsedPlaces? {
        // Checked on the bytes first: on Android the parser switches below are not applied (see XmlGuard).
        if (!org.orbitmaps.app.tracks.XmlGuard.safe(bytes)) return null
        val root = runCatching {
            val factory = DocumentBuilderFactory.newInstance()
            // Untrusted file: no DOCTYPE, no external entities.
            for (f in listOf(
                "http://apache.org/xml/features/disallow-doctype-decl" to true,
                "http://xml.org/sax/features/external-general-entities" to false,
                "http://xml.org/sax/features/external-parameter-entities" to false,
            )) runCatching { factory.setFeature(f.first, f.second) }
            runCatching { factory.isExpandEntityReferences = false }
            runCatching { factory.isXIncludeAware = false }
            factory.newDocumentBuilder().parse(ByteArrayInputStream(bytes)).documentElement
        }.getOrNull() ?: return null
        if (!root.nodeName.substringAfter(':').equals("gpx", ignoreCase = true)) return null
        val items = ArrayList<ImportItem>()
        var skipped = 0
        val wpts = root.getElementsByTagName("wpt")
        for (i in 0 until wpts.length) {
            val e = wpts.item(i) as? Element ?: continue
            val lat = e.getAttribute("lat").toDoubleOrNull()
            val lon = e.getAttribute("lon").toDoubleOrNull()
            if (lat == null || lon == null || !Places.valid(LngLat(lon, lat))) { skipped++; continue }
            val type = child(e, "type")
            items += ImportItem(
                name = child(e, "name") ?: "", lat = lat, lon = lon,
                note = child(e, "desc") ?: child(e, "cmt") ?: "",
                lists = listOfNotNull(type),
            )
        }
        return ParsedPlaces(items, emptyList(), skipped)
    }

    private fun child(e: Element, tag: String): String? {
        val n = e.getElementsByTagName(tag)
        for (i in 0 until n.length) {
            val el = n.item(i)
            if (el.parentNode === e) return el.textContent?.trim()?.takeIf { it.isNotEmpty() }
        }
        return null
    }
}
