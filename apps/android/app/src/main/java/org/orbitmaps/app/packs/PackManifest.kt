package org.orbitmaps.app.packs

import org.json.JSONArray
import org.json.JSONObject

/**
 * The region-pack manifest (packs.json) shared by the packs CI, the Android app
 * and the iOS app:
 *
 *     {"v":2,"generated":"<ISO8601>","regions":[{"id","name","bbox","center","version","country"?,
 *       "files":{"map":{name,bytes,sha256},"search":{…},"features":{…},"routing":{…}}}]}
 *
 * "country" is optional (manifests written before it existed still parse): the
 * ISO 3166-1 alpha-2 code of the country the region lies in, e.g. "NL" or "IN".
 * The app uses it for country rules (driving side, inferred speed limits, sign
 * style) at points inside the region's box.
 *
 * A file may also carry "gzip":{name,bytes,sha256}: a gzip copy of the file for
 * a smaller download (see [PackFile.gzip]). Manifests without it still parse.
 */
data class PackManifest(val version: Int, val generated: String, val regions: List<RegionPack>) {
    companion object {
        const val SUPPORTED_VERSION = 2

        fun parse(json: String): PackManifest {
            val root = JSONObject(json)
            val v = root.optInt("v", 0)
            require(v == SUPPORTED_VERSION) { "Unsupported packs.json version $v (expected $SUPPORTED_VERSION)" }
            val regions = root.getJSONArray("regions")
            return PackManifest(
                version = v,
                generated = root.optString("generated", ""),
                regions = (0 until regions.length()).map { RegionPack.fromJson(regions.getJSONObject(it)) },
            )
        }
    }
}

/** What a pack file is for: the map, place search, road features, and the Valhalla tile tar for on-device routing. */
enum class PackKind(val key: String) {
    MAP("map"),
    SEARCH("search"),
    FEATURES("features"),
    ROUTING("routing");

    companion object {
        fun fromKey(key: String): PackKind? = entries.firstOrNull { it.key == key }

        /** Files the app downloads by default: everything it can use offline (routing included). */
        val DEFAULT = setOf(MAP, SEARCH, FEATURES, ROUTING)
    }
}

/**
 * One pack file: [name], [bytes] and [sha256] describe the file as stored on the
 * device (and as published, uncompressed). [gzip], when the manifest lists one,
 * is a gzip copy published next to it for a smaller download; the store fetches
 * that instead, decompresses it as it arrives and still checks [bytes] and
 * [sha256] of the result.
 */
data class PackFile(val name: String, val bytes: Long, val sha256: String, val gzip: PackFile? = null) {
    init {
        // File names come from the network: never let one escape the region folder.
        require(name.isNotBlank() && !name.contains('/') && !name.contains('\\') && name != "." && name != "..") {
            "Invalid pack file name: $name"
        }
        require(sha256.matches(Regex("[0-9a-fA-F]{64}"))) { "Invalid sha256 for $name" }
        require(gzip == null || (gzip.gzip == null && gzip.name != name && gzip.bytes > 0)) { "Invalid gzip copy of $name" }
    }

    /** Bytes the store downloads for this file: the gzip copy's when there is one. */
    val downloadBytes: Long get() = gzip?.bytes ?: bytes

    fun toJson(): JSONObject = JSONObject().put("name", name).put("bytes", bytes).put("sha256", sha256)
        .also { o -> if (gzip != null) o.put("gzip", gzip.toJson()) }

    companion object {
        fun fromJson(o: JSONObject): PackFile {
            val name = o.getString("name")
            // A malformed copy (e.g. from a newer builder) is ignored: the plain file still works.
            val gzip = o.optJSONObject("gzip")?.let { g ->
                runCatching { PackFile(g.getString("name"), g.getLong("bytes"), g.getString("sha256").lowercase()) }
                    .getOrNull()?.takeIf { it.name != name && it.bytes > 0 }
            }
            return PackFile(name, o.getLong("bytes"), o.getString("sha256").lowercase(), gzip)
        }
    }
}

data class RegionPack(
    val id: String,
    val name: String,
    /** west, south, east, north */
    val bbox: List<Double>,
    /** lon, lat */
    val center: List<Double>,
    val version: String,
    val files: Map<PackKind, PackFile>,
    /** Upper-case ISO 3166-1 alpha-2 code of the region's country, when the manifest declares one. */
    val country: String? = null,
) {
    init {
        require(id.matches(Regex("[a-z0-9][a-z0-9_-]{0,63}"))) { "Invalid region id: $id" }
        require(bbox.size == 4) { "bbox must have 4 numbers" }
        require(center.size == 2) { "center must have 2 numbers" }
        require(country == null || country.matches(COUNTRY)) { "Invalid country code: $country" }
    }

    /** True when [lon], [lat] lie inside the region's box (edges included). */
    fun contains(lon: Double, lat: Double): Boolean = lon >= bbox[0] && lon <= bbox[2] && lat >= bbox[1] && lat <= bbox[3]

    /** Bytes [kinds] take on the device once installed. */
    fun bytesFor(kinds: Set<PackKind>): Long = files.filterKeys { it in kinds }.values.sumOf { it.bytes }

    /** Bytes downloaded to install [kinds]: less than [bytesFor] where gzip copies are published. */
    fun downloadBytesFor(kinds: Set<PackKind>): Long = files.filterKeys { it in kinds }.values.sumOf { it.downloadBytes }

    fun toJson(): JSONObject {
        val f = JSONObject()
        for ((k, v) in files) f.put(k.key, v.toJson())
        return JSONObject()
            .put("id", id)
            .put("name", name)
            .put("bbox", JSONArray(bbox))
            .put("center", JSONArray(center))
            .put("version", version)
            .put("files", f)
            .also { o -> if (country != null) o.put("country", country) }
    }

    companion object {
        private val COUNTRY = Regex("[A-Z]{2}")

        /**
         * The manifest's "country" as an upper-case alpha-2 code. Missing, blank or
         * malformed values give null rather than an error, so one bad field from a
         * newer builder does not hide the whole region; the bounding-box lookup in
         * guidance/CountryLocator decides instead.
         */
        fun parseCountry(raw: Any?): String? =
            (raw as? String)?.trim()?.uppercase(java.util.Locale.ROOT)?.takeIf { it.matches(COUNTRY) }

        fun fromJson(o: JSONObject): RegionPack {
            val filesObj = o.getJSONObject("files")
            val files = buildMap {
                for (key in filesObj.keys()) {
                    val kind = PackKind.fromKey(key) ?: continue // unknown kinds from newer builders are ignored
                    put(kind, PackFile.fromJson(filesObj.getJSONObject(key)))
                }
            }
            return RegionPack(
                id = o.getString("id"),
                name = o.optString("name", o.getString("id")),
                bbox = o.getJSONArray("bbox").toDoubles(),
                center = o.getJSONArray("center").toDoubles(),
                version = o.optString("version", ""),
                files = files,
                country = parseCountry(o.opt("country")),
            )
        }
    }
}

private fun JSONArray.toDoubles(): List<Double> = (0 until length()).map { getDouble(it) }
