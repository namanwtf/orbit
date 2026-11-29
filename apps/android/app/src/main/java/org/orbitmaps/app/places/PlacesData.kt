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
) {
    val position: LngLat get() = LngLat(lon, lat)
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
) {
    val home: SavedPlace? get() = saved.firstOrNull { it.role == PlaceRole.HOME }
    val work: SavedPlace? get() = saved.firstOrNull { it.role == PlaceRole.WORK }
    val starred: List<SavedPlace> get() = saved.filter { it.role == PlaceRole.STARRED }

    /** The saved place at [p] (same spot within [SAME_SPOT_M]), if any. */
    fun savedAt(p: LngLat): SavedPlace? =
        saved.filter { haversine(it.position, p) <= SAME_SPOT_M }.minByOrNull { haversine(it.position, p) }

    companion object {
        const val MAX_RECENTS = 20

        /** Two pins this close are the same spot whatever they are called. */
        const val SAME_SPOT_M = 15.0

        /** The same name this close is the same place (an index entry and a pin on its entrance). */
        const val SAME_NAME_M = 150.0
    }
}

/** Pure edits of [PlacesData]; the caller persists the result. */
object Places {
    /**
     * Saves a place under [role]. Saving at the spot of an existing saved place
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
        val existing = data.savedAt(p)
        val entry = SavedPlace(
            id = existing?.id ?: newId(),
            name = cleanName(name),
            kind = kind ?: existing?.kind,
            lat = p.lat,
            lon = p.lon,
            role = role,
            savedAt = existing?.savedAt ?: now,
        )
        val others = data.saved.filter { it.id != entry.id && (role == PlaceRole.STARRED || it.role != role) }
        return data.copy(saved = others + entry)
    }

    fun remove(data: PlacesData, id: String): PlacesData = data.copy(saved = data.saved.filter { it.id != id })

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
     * same place (the same spot, or the same name close by) is moved up and
     * takes the new name, so the list never shows a place twice. Keeps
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
        return d <= PlacesData.SAME_SPOT_M || (d <= PlacesData.SAME_NAME_M && r.name.equals(name, ignoreCase = true))
    }

    fun valid(p: LngLat): Boolean = p.lat.isFinite() && p.lon.isFinite() && p.lat in -90.0..90.0 && p.lon in -180.0..180.0

    private fun cleanName(name: String): String = name.trim().take(MAX_NAME).ifEmpty { UNNAMED }

    const val MAX_NAME = 120
    const val UNNAMED = "Pinned place"
}

/**
 * The places file format (version 1):
 *
 * ```json
 * {"version": 1, "keepRecents": true,
 *  "saved":   [{"id": "…", "name": "…", "kind": "cafe", "lat": 52.37, "lon": 4.89, "role": "home", "savedAt": 1764300000000}],
 *  "recents": [{"name": "…", "kind": null, "lat": 52.37, "lon": 4.89, "usedAt": 1764300000000}]}
 * ```
 *
 * Reading is lenient: an entry with a bad position is skipped, an unknown
 * role reads as starred, a second Home or Work becomes starred, and fields
 * a newer version adds are ignored.
 */
object PlacesJson {
    const val VERSION = 1

    fun encode(d: PlacesData): String {
        val saved = JSONArray()
        for (s in d.saved) {
            saved.put(
                JSONObject()
                    .put("id", s.id).put("name", s.name).put("kind", s.kind ?: JSONObject.NULL)
                    .put("lat", s.lat).put("lon", s.lon).put("role", s.role.id).put("savedAt", s.savedAt),
            )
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
            .put("saved", saved)
            .put("recents", recents)
            .toString()
    }

    /** Throws on a file that is not a places object at all (truncated, garbage). */
    fun decode(text: String): PlacesData {
        val o = JSONObject(text)
        if (!o.has("saved") && !o.has("recents")) throw IllegalArgumentException("not a places file")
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
                saved += SavedPlace(id, name(e), kind(e), p.lat, p.lon, role, e.optLong("savedAt", 0L))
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
