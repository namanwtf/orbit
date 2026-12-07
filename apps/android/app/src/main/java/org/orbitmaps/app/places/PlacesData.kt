package org.orbitmaps.app.places

import org.orbitmaps.app.geo.LngLat
import org.orbitmaps.app.geo.haversine
import org.json.JSONArray
import org.json.JSONObject

/** Home and Work are single slots; any number of places can be starred. */
enum class PlaceRole(val id: String) {
    HOME("home"),
    WORK("work"),
    STARRED("starred");

    companion object {
        fun parse(id: String?): PlaceRole = entries.firstOrNull { it.id == id } ?: STARRED
    }
}

data class SavedPlace(
    val id: String,
    val name: String,
    val kind: String?,
    val lat: Double,
    val lon: Double,
    val role: PlaceRole,
    val savedAt: Long,
    /** The user's own words about the place; empty for none. */
    val note: String = "",
    /** Ids of the [PlaceList]s the place is in (a place can be in several). */
    val lists: List<String> = emptyList(),
) {
    val position: LngLat get() = LngLat(lon, lat)
}

/** A named list of saved places with a colour (the list's markers on the map) and a per-list map switch. */
data class PlaceList(
    val id: String,
    val name: String,
    /** A [ListColors] id. */
    val color: String = ListColors.DEFAULT,
    /** Show this list's places on the map. */
    val onMap: Boolean = true,
)

/** The colours a list can have: fixed, so every marker sprite is known up front. */
object ListColors {
    val PALETTE: List<Pair<String, String>> = listOf(
        "teal" to "#0d9488",
        "blue" to "#2563eb",
        "indigo" to "#4f46e5",
        "purple" to "#9333ea",
        "pink" to "#db2777",
        "red" to "#dc2626",
        "orange" to "#ea580c",
        "amber" to "#d97706",
        "green" to "#16a34a",
        "slate" to "#475569",
    )
    const val DEFAULT = "blue"

    fun hex(id: String): String = PALETTE.firstOrNull { it.first == id }?.second ?: PALETTE[1].second

    /** [id] when it is a palette colour, else null. */
    fun valid(id: String?): String? = PALETTE.firstOrNull { it.first == id }?.first

    /** The palette colour nearest to a `#rrggbb` text (for lists read from a file), or null for anything else. */
    fun fromHex(text: String?): String? {
        val t = text?.trim()?.lowercase() ?: return null
        PALETTE.firstOrNull { it.second == t }?.let { return it.first }
        if (!Regex("#[0-9a-f]{6}").matches(t)) return null
        fun rgb(h: String) = Triple(h.substring(1, 3).toInt(16), h.substring(3, 5).toInt(16), h.substring(5, 7).toInt(16))
        val (r, g, b) = rgb(t)
        return PALETTE.minByOrNull { (_, h) ->
            val (r2, g2, b2) = rgb(h)
            (r - r2) * (r - r2) + (g - g2) * (g - g2) + (b - b2) * (b - b2)
        }?.first
    }
}

/** A destination the user routed to. */
data class RecentPlace(
    val name: String,
    val kind: String?,
    val lat: Double,
    val lon: Double,
    val usedAt: Long,
) {
    val position: LngLat get() = LngLat(lon, lat)
}

/**
 * Everything Orbit remembers about places, kept only on the phone
 * (see [PlacesStore]): saved places (Home, Work, starred) and the most
 * recent destinations, newest first.
 */
data class PlacesData(
    val saved: List<SavedPlace> = emptyList(),
    val recents: List<RecentPlace> = emptyList(),
    /** Off: no destination is remembered (and the list is emptied). */
    val keepRecents: Boolean = true,
    val lists: List<PlaceList> = emptyList(),
) {
    val home: SavedPlace? get() = saved.firstOrNull { it.role == PlaceRole.HOME }
    val work: SavedPlace? get() = saved.firstOrNull { it.role == PlaceRole.WORK }

    /** Starred places that are in no list (those in a list are shown with their list). */
    val starred: List<SavedPlace> get() = saved.filter { it.role == PlaceRole.STARRED && it.lists.isEmpty() }

    fun inList(listId: String): List<SavedPlace> = saved.filter { listId in it.lists }

    fun list(id: String): PlaceList? = lists.firstOrNull { it.id == id }

    /** The list called [name] (ignoring case and surrounding spaces), if any. */
    fun listNamed(name: String): PlaceList? = lists.firstOrNull { it.name.equals(name.trim(), ignoreCase = true) }

    /**
     * The saved place that a place called [name] at [p] is: one on the very spot
     * (within [EXACT_SPOT_M]), or one with the same name (ignoring case) within
     * [SAME_SPOT_M]. A differently named place next door (a cafe beside Home) is
     * not it. Without a [name], only the very spot counts.
     */
    fun savedAt(p: LngLat, name: String? = null): SavedPlace? {
        var best: SavedPlace? = null
        var bestD = Double.MAX_VALUE
        for (s in saved) {
            val d = haversine(s.position, p)
            if (d < bestD && Places.sameSpot(d, s.name, name, SAME_SPOT_M)) { best = s; bestD = d }
        }
        return best
    }

    companion object {
        const val MAX_RECENTS = 20

        /** Two pins this close are the same spot whatever they are called. */
        const val EXACT_SPOT_M = 2.0

        /** A saved place with the same name this close is the same place. */
        const val SAME_SPOT_M = 15.0

        /** The same name this close is the same place (an index entry and a pin on its entrance). */
        const val SAME_NAME_M = 150.0
    }
}

/** Pure edits of [PlacesData]; the caller persists the result. */
object Places {
    /**
     * Saves a place under [role]. Saving the same place as an existing saved
     * place ([PlacesData.savedAt]: the very spot, or the same name close by)
     * changes that entry (no duplicates). Home and Work keep one place each:
     * the previous one is dropped, unless it is the place being saved.
     */
    fun save(
        data: PlacesData,
        name: String,
        kind: String?,
        p: LngLat,
        role: PlaceRole,
        now: Long,
        newId: () -> String,
    ): PlacesData {
        if (!valid(p)) return data
        val existing = data.savedAt(p, cleanName(name))
        // An existing place keeps its note and lists.
        val entry = (existing ?: SavedPlace(newId(), "", null, p.lat, p.lon, role, now)).copy(
            name = cleanName(name),
            kind = kind ?: existing?.kind,
            lat = p.lat,
            lon = p.lon,
            role = role,
        )
        val others = data.saved.filter { it.id != entry.id && (role == PlaceRole.STARRED || it.role != role) }
        return data.copy(saved = others + entry)
    }

    fun remove(data: PlacesData, id: String): PlacesData = data.copy(saved = data.saved.filter { it.id != id })

    // ---- Lists and notes -----------------------------------------------------------

    /** A new list; a name already in use (ignoring case) returns [data] unchanged: look it up with [PlacesData.listNamed] first. */
    fun createList(data: PlacesData, name: String, color: String?, newId: () -> String): PlacesData {
        val clean = cleanListName(name) ?: return data
        if (data.listNamed(clean) != null || data.lists.size >= MAX_LISTS) return data
        val c = ListColors.valid(color) ?: ListColors.PALETTE[data.lists.size % ListColors.PALETTE.size].first
        return data.copy(lists = data.lists + PlaceList(newId(), clean, c, true))
    }

    fun renameList(data: PlacesData, id: String, name: String): PlacesData {
        val clean = cleanListName(name) ?: return data
        if (data.lists.any { it.id != id && it.name.equals(clean, ignoreCase = true) }) return data
        return data.copy(lists = data.lists.map { if (it.id == id) it.copy(name = clean) else it })
    }

    fun setListColor(data: PlacesData, id: String, color: String): PlacesData {
        val c = ListColors.valid(color) ?: return data
        return data.copy(lists = data.lists.map { if (it.id == id) it.copy(color = c) else it })
    }

    fun setListOnMap(data: PlacesData, id: String, onMap: Boolean): PlacesData =
        data.copy(lists = data.lists.map { if (it.id == id) it.copy(onMap = onMap) else it })

    /** Deletes the list only: its places stay saved. */
    fun deleteList(data: PlacesData, id: String): PlacesData = data.copy(
        lists = data.lists.filter { it.id != id },
        saved = data.saved.map { if (id in it.lists) it.copy(lists = it.lists - id) else it },
    )

    fun addToList(data: PlacesData, placeId: String, listId: String): PlacesData {
        if (data.list(listId) == null) return data
        return data.copy(saved = data.saved.map { if (it.id == placeId && listId !in it.lists) it.copy(lists = it.lists + listId) else it })
    }

    fun removeFromList(data: PlacesData, placeId: String, listId: String): PlacesData =
        data.copy(saved = data.saved.map { if (it.id == placeId && listId in it.lists) it.copy(lists = it.lists - listId) else it })

    /** Saves the place into [listId]: as a new saved place, or as one more list of the place already there. */
    fun saveToList(data: PlacesData, name: String, kind: String?, p: LngLat, listId: String, now: Long, newId: () -> String): PlacesData {
        if (!valid(p) || data.list(listId) == null) return data
        val existing = data.savedAt(p, cleanName(name))
        if (existing != null) return addToList(data, existing.id, listId)
        val entry = SavedPlace(newId(), cleanName(name), kind, p.lat, p.lon, PlaceRole.STARRED, now, lists = listOf(listId))
        return data.copy(saved = data.saved + entry)
    }

    fun setNote(data: PlacesData, id: String, note: String): PlacesData {
        val clean = note.trim().take(MAX_NOTE)
        return data.copy(saved = data.saved.map { if (it.id == id) it.copy(note = clean) else it })
    }

    private fun cleanListName(name: String): String? = name.trim().take(MAX_LIST_NAME).ifEmpty { null }

    fun rename(data: PlacesData, id: String, name: String): PlacesData {
        val clean = name.trim().take(MAX_NAME)
        if (clean.isEmpty()) return data
        return data.copy(saved = data.saved.map { if (it.id == id) it.copy(name = clean) else it })
    }

    /** Moves a saved place to another role (Home and Work stay single). */
    fun setRole(data: PlacesData, id: String, role: PlaceRole): PlacesData {
        val target = data.saved.firstOrNull { it.id == id } ?: return data
        return save(data, target.name, target.kind, target.position, role, target.savedAt) { target.id }
    }

    /**
     * Puts a destination at the top of the recents. An earlier entry for the
     * same place (the very spot, the same name close by, or a plain pin close
     * by) is moved up and takes the new name, so the list never shows a place twice. Keeps
     * [PlacesData.MAX_RECENTS]. Nothing is kept while recents are off.
     */
    fun addRecent(data: PlacesData, name: String, kind: String?, p: LngLat, now: Long): PlacesData {
        if (!data.keepRecents || !valid(p)) return data
        val clean = cleanName(name)
        val rest = data.recents.filterNot { samePlace(it, clean, p) }
        val entry = RecentPlace(clean, kind, p.lat, p.lon, now)
        return data.copy(recents = (listOf(entry) + rest).take(PlacesData.MAX_RECENTS))
    }

    fun removeRecent(data: PlacesData, r: RecentPlace): PlacesData = data.copy(recents = data.recents.filter { it != r })

    fun clearRecents(data: PlacesData): PlacesData = data.copy(recents = emptyList())

    fun setKeepRecents(data: PlacesData, keep: Boolean): PlacesData =
        if (keep) data.copy(keepRecents = true) else data.copy(keepRecents = false, recents = emptyList())

    private fun samePlace(r: RecentPlace, name: String, p: LngLat): Boolean {
        val d = haversine(r.position, p)
        // A plain pin has no name of its own: the named place found at it takes its entry.
        return sameSpot(d, r.name, name, PlacesData.SAME_NAME_M) || (d <= PlacesData.SAME_SPOT_M && r.name in PIN_NAMES)
    }

    /**
     * Whether an entry called [known] [d] metres from a place called [name] is
     * that place: on the very spot ([PlacesData.EXACT_SPOT_M]) whatever the
     * names, or within [nameM] with the same name (ignoring case). Shared by the
     * saved places, the recents and imports, so a neighbour never takes over an
     * entry's name and position.
     */
    fun sameSpot(d: Double, known: String, name: String?, nameM: Double): Boolean =
        d <= PlacesData.EXACT_SPOT_M || (name != null && d <= nameM && known.trim().equals(name.trim(), ignoreCase = true))

    /** Titles of a pin that is not a named place. */
    private val PIN_NAMES = setOf(UNNAMED, org.orbitmaps.app.search.PinDescription.DEFAULT_TITLE)

    fun valid(p: LngLat): Boolean = p.lat.isFinite() && p.lon.isFinite() && p.lat in -90.0..90.0 && p.lon in -180.0..180.0

    private fun cleanName(name: String): String = name.trim().take(MAX_NAME).ifEmpty { UNNAMED }

    const val MAX_NAME = 120
    const val MAX_LIST_NAME = 60
    const val MAX_NOTE = 1000
    const val MAX_LISTS = 200
    const val UNNAMED = "Pinned place"
}

/**
 * The places file format (version 2; version 1 files, without lists and
 * notes, read as places with none):
 *
 * ```json
 * {"version": 2, "keepRecents": true,
 *  "lists":   [{"id": "…", "name": "Want to go", "color": "teal", "onMap": true}],
 *  "saved":   [{"id": "…", "name": "…", "kind": "cafe", "lat": 52.37, "lon": 4.89, "role": "home", "savedAt": 1764300000000,
 *               "note": "ask for the corner table", "lists": ["…"]}],
 *  "recents": [{"name": "…", "kind": null, "lat": 52.37, "lon": 4.89, "usedAt": 1764300000000}]}
 * ```
 *
 * Reading is lenient: an entry with a bad position is skipped, an unknown
 * role reads as starred, a second Home or Work becomes starred, an unknown
 * list id on a place is dropped, and fields a newer version adds are ignored.
 */
object PlacesJson {
    const val VERSION = 2

    fun encode(d: PlacesData): String {
        val saved = JSONArray()
        for (s in d.saved) {
            saved.put(
                JSONObject()
                    .put("id", s.id).put("name", s.name).put("kind", s.kind ?: JSONObject.NULL)
                    .put("lat", s.lat).put("lon", s.lon).put("role", s.role.id).put("savedAt", s.savedAt)
                    .put("note", s.note).put("lists", JSONArray(s.lists)),
            )
        }
        val lists = JSONArray()
        for (l in d.lists) {
            lists.put(JSONObject().put("id", l.id).put("name", l.name).put("color", l.color).put("onMap", l.onMap))
        }
        val recents = JSONArray()
        for (r in d.recents) {
            recents.put(
                JSONObject()
                    .put("name", r.name).put("kind", r.kind ?: JSONObject.NULL)
                    .put("lat", r.lat).put("lon", r.lon).put("usedAt", r.usedAt),
            )
        }
        return JSONObject()
            .put("version", VERSION)
            .put("keepRecents", d.keepRecents)
            .put("lists", lists)
            .put("saved", saved)
            .put("recents", recents)
            .toString()
    }

    /** Throws on a file that is not a places object at all (truncated, garbage). */
    fun decode(text: String): PlacesData {
        val o = JSONObject(text)
        if (!o.has("saved") && !o.has("recents")) throw IllegalArgumentException("not a places file")
        val lists = ArrayList<PlaceList>()
        val listIds = HashSet<String>()
        o.optJSONArray("lists")?.let { a ->
            for (i in 0 until a.length()) {
                val e = a.optJSONObject(i) ?: continue
                val id = e.optString("id", "").ifEmpty { continue }
                val name = e.optString("name", "").trim().take(Places.MAX_LIST_NAME).ifEmpty { continue }
                if (!listIds.add(id)) continue
                lists += PlaceList(id, name, ListColors.valid(e.optString("color", "")) ?: ListColors.DEFAULT, e.optBoolean("onMap", true))
            }
        }
        val saved = ArrayList<SavedPlace>()
        val taken = HashSet<PlaceRole>()
        val ids = HashSet<String>()
        o.optJSONArray("saved")?.let { a ->
            for (i in 0 until a.length()) {
                val e = a.optJSONObject(i) ?: continue
                val p = position(e) ?: continue
                var role = PlaceRole.parse(e.optString("role", ""))
                if (role != PlaceRole.STARRED && !taken.add(role)) role = PlaceRole.STARRED
                var id = e.optString("id", "").ifEmpty { "p$i" }
                while (!ids.add(id)) id += "_"
                val inLists = ArrayList<String>()
                e.optJSONArray("lists")?.let { l ->
                    for (j in 0 until l.length()) {
                        val lid = l.optString(j, "")
                        if (lid in listIds && lid !in inLists) inLists += lid
                    }
                }
                val note = e.optString("note", "").trim().take(Places.MAX_NOTE)
                saved += SavedPlace(id, name(e), kind(e), p.lat, p.lon, role, e.optLong("savedAt", 0L), note, inLists)
            }
        }
        val recents = ArrayList<RecentPlace>()
        o.optJSONArray("recents")?.let { a ->
            for (i in 0 until a.length()) {
                val e = a.optJSONObject(i) ?: continue
                val p = position(e) ?: continue
                recents += RecentPlace(name(e), kind(e), p.lat, p.lon, e.optLong("usedAt", 0L))
            }
        }
        val keep = o.optBoolean("keepRecents", true)
        return PlacesData(
            saved = saved,
            recents = if (keep) recents.sortedByDescending { it.usedAt }.take(PlacesData.MAX_RECENTS) else emptyList(),
            keepRecents = keep,
            lists = lists,
        )
    }

    private fun position(e: JSONObject): LngLat? {
        val lat = e.optDouble("lat", Double.NaN)
        val lon = e.optDouble("lon", Double.NaN)
        return LngLat(lon, lat).takeIf { Places.valid(it) }
    }

    private fun name(e: JSONObject): String =
        e.optString("name", "").trim().take(Places.MAX_NAME).ifEmpty { Places.UNNAMED }

    private fun kind(e: JSONObject): String? = if (e.isNull("kind")) null else e.optString("kind", "").ifEmpty { null }
}
