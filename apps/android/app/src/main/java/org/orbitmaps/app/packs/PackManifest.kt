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
 * a smaller download (see [PackFile.gzip]), and "xz":{name,bytes,sha256}: an xz
 * copy, smaller still (see [PackFile.xz]). Manifests without them still parse.
 *
 * A file (and its gzip copy) may carry "url": the absolute http(s) address to
 * download it from. World-catalog regions live in per-continent releases, not
 * next to packs.json, so their files have one; without it a file comes from the
 * manifest's base URL + "/" + name, as before ([PackFile.downloadUrl]).
 *
 * World-catalog regions may also carry "continent" (a slug such as "europe"),
 * "parent" (the id of the group they belong to, e.g. "germany-bayern"), "path"
 * (display names of that group's levels, e.g. ["Germany", "Bayern"]) and
 * "countries" (ISO codes of an extract that spans several countries). All are
 * optional; the region browser ([RegionCatalog]) derives the continent from
 * the country when a manifest has none.
 *
 * "superseded_by" (optional) lists the ids of the regions that replace one the
 * world catalog has split (["netherlands-drenthe", …] on "netherlands"), all in
 * the same manifest; the parts carry the old id as their "parent". A
 * superseded region's files stay published, so an installed copy keeps
 * working; the app no longer offers it for download and offers its parts
 * instead ([Supersession]). Absent, empty or malformed: a normal region.
 *
 * "deck_ramp_units" (optional) is the scale a flyover deck's "ramp" tile attribute is a share of
 * the full height in (see [RegionPack.deckRampUnits]). Manifests from before the field have none,
 * and the map reads those packs' ramps at the scale they were authored on then.
 *
 * "built_at" (optional) is when the region's files were built, ISO 8601 in UTC
 * ("2026-12-06T09:14:00Z"). "version" is the date of the OpenStreetMap data,
 * and a region rebuilt from the same data (new search places, say) keeps it;
 * "built_at" then tells the two builds apart for people ([UpdateNote]). Manifests
 * without it, or with a malformed one, still parse (no build date shown).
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

/**
 * What a pack file is for: the map, place search, road features, and the Valhalla tile tar for on-device
 * routing. [TERRAIN] (Terrarium elevation tiles for a hillshade) and [CONTOURS] (contour lines) are
 * optional parts the user adds per region; they are not in [DEFAULT] and not counted in a region's
 * download size.
 *
 * [SEARCH_INDEX] is place search as a binary index built from the search file ("search-index-v2",
 * packages/search-core/FORMAT.md), with everything else the app takes from that file: where a region
 * has one, it is downloaded instead of [SEARCH] ([RegionPack.serving]) and opened in place. Packs
 * built before it have none, and the app downloads and reads [SEARCH] as before. The first layout of
 * the binary index ("search-index", read by 1.1.49 alone) is a kind this app does not know.
 */
enum class PackKind(val key: String) {
    MAP("map"),
    SEARCH("search"),
    FEATURES("features"),
    ROUTING("routing"),
    TERRAIN("terrain"),
    CONTOURS("contours"),
    SEARCH_INDEX("search-index-v2");

    companion object {
        fun fromKey(key: String): PackKind? = entries.firstOrNull { it.key == key }

        /**
         * Files the app downloads by default: everything it can use offline (routing included). Place search is
         * one file of the two: the binary index where the region has one, else the search file ([RegionPack.serving]).
         */
        val DEFAULT = setOf(MAP, SEARCH, FEATURES, ROUTING, SEARCH_INDEX)

        /** The optional terrain download: elevation tiles and contour lines, always together. */
        val TERRAIN_SET = setOf(TERRAIN, CONTOURS)

        /**
         * The PMTiles files the map reads by URL (pmtiles://file://…). MapLibre keeps an archive's header
         * and directory per URL for the life of the process, so these are stored under a name of their own
         * for each version ([PackStore.storedName]): an update is a new URL, never new bytes behind an old one.
         */
        val READ_BY_MAP = setOf(MAP, TERRAIN, CONTOURS)
    }
}

/**
 * One pack file: [name], [bytes] and [sha256] describe the file as published,
 * uncompressed. [gzip], when the manifest lists one, is a gzip copy published next
 * to it for a smaller download; the store fetches that instead, decompresses it as
 * it arrives and still checks [bytes] and [sha256] of the result. [xz] is an xz copy:
 * smaller than the gzip copy, so the store fetches it first, decompresses it the same
 * way into the same stored form ([CompactStorage.choose]) and falls back to the gzip
 * copy when it is not on the server or does not check out.
 *
 * In region.json (a region on the phone) [name] is the name the file is stored
 * under and [stored] the form it is kept in ([PackStorage]; plain for every file
 * stored before compact storage).
 */
data class PackFile(
    val name: String,
    val bytes: Long,
    val sha256: String,
    val gzip: PackFile? = null,
    /** Absolute http(s) URL to download this file from; null: next to the manifest (see [downloadUrl]). */
    val url: String? = null,
    /** How the file is kept on the phone (region.json only; the store decides it when it downloads the file). */
    val stored: PackStorage = PackStorage.PLAIN,
    /**
     * The manifest's xz copy ("xz"). Downloaded before [gzip] when both are listed.
     */
    val xz: PackFile? = null,
    /**
     * The manifest's delta ("delta"), on the MAP file only: a small file that rebuilds THIS map (this
     * entry's own [bytes]/[sha256]) from one specific previous published map ([PackDelta.base]). The store
     * uses it only on an update where the map already on the phone has exactly that base SHA-256; any
     * problem falls back to the full download. Null for every other file and for manifests without one.
     */
    val delta: PackDelta? = null,
) {
    init {
        // File names come from the network: never let one escape the region folder.
        require(name.isNotBlank() && !name.contains('/') && !name.contains('\\') && name != "." && name != "..") {
            "Invalid pack file name: $name"
        }
        require(sha256.matches(Regex("[0-9a-fA-F]{64}"))) { "Invalid sha256 for $name" }
        // A file kept as its gzip copy is stored under the copy's name.
        require(gzip == null || (gzip.gzip == null && (gzip.name != name || stored == PackStorage.GZIP) && gzip.bytes > 0)) { "Invalid gzip copy of $name" }
        require(url == null || parseUrl(url) == url) { "Invalid download URL for $name" }
        require(xz == null || (xz.gzip == null && xz.xz == null && xz.name != name && xz.bytes > 0)) { "Invalid xz copy of $name" }
    }

    /** Bytes the store downloads for this file: the xz copy's, else the gzip copy's, when there is one. */
    val downloadBytes: Long get() = xz?.bytes ?: gzip?.bytes ?: bytes

    /**
     * Where to download this file from: its own [url] when the manifest gives
     * one, else [baseUrl] (the folder packs.json came from) + "/" + [name]. The
     * file is stored under [name] either way.
     */
    fun downloadUrl(baseUrl: String): String = url ?: PackStore.join(baseUrl, name)

    fun toJson(): JSONObject = JSONObject().put("name", name).put("bytes", bytes).put("sha256", sha256)
        .also { o -> if (gzip != null) o.put("gzip", gzip.toJson()) }
        .also { o -> if (url != null) o.put("url", url) }
        .also { o -> if (stored != PackStorage.PLAIN) o.put("stored", stored.key) }
        .also { o -> if (xz != null) o.put("xz", xz.toJson()) }
        .also { o -> if (delta != null) o.put("delta", delta.toJson()) }

    companion object {
        private val URL = Regex("https?://[^/\\s?#]+(/\\S*)?", RegexOption.IGNORE_CASE)

        /**
         * The manifest's "url" when it is an absolute http(s) URL, else null: a
         * missing or malformed value (another scheme, a relative path, blanks)
         * falls back to the manifest's base URL rather than hiding the region.
         */
        fun parseUrl(raw: Any?): String? = (raw as? String)?.trim()?.takeIf { it.matches(URL) }

        /**
         * File [o] of [kind]. Null [kind] (a copy, or a file of a kind this app does not know) reads no xz copy.
         */
        fun fromJson(o: JSONObject, kind: PackKind? = null): PackFile {
            val name = o.getString("name")
            val stored = PackStorage.fromKey(o.optString("stored", ""))
            // A malformed copy (e.g. from a newer builder) is ignored: the plain file still works.
            fun copy(key: String) = o.optJSONObject(key)?.let { g ->
                runCatching { PackFile(g.getString("name"), g.getLong("bytes"), g.getString("sha256").lowercase(), url = parseUrl(g.opt("url"))) }
                    .getOrNull()
            }
            val gzip = copy("gzip")?.takeIf { (it.name != name || stored == PackStorage.GZIP) && it.bytes > 0 }
            val xz = if (kind != null) copy("xz")?.takeIf { it.name != name && it.bytes > 0 } else null
            // A delta applies to the MAP only. A malformed one is ignored (the map still downloads full): never throw.
            val delta = if (kind == PackKind.MAP) o.optJSONObject("delta")?.let { d ->
                runCatching {
                    PackDelta(d.getString("name"), d.getLong("bytes"), d.getString("sha256").lowercase(), d.getString("base").lowercase(), parseUrl(d.opt("url")))
                }.getOrNull()?.takeIf { it.bytes > 0 && it.name != name }
            } else null
            return PackFile(name, o.getLong("bytes"), o.getString("sha256").lowercase(), gzip, parseUrl(o.opt("url")), stored, xz, delta)
        }
    }
}

/**
 * The MAP file's delta ("delta" in packs.json): a small file that rebuilds the map entry's own
 * [sha256]/[bytes] from the one previous published map whose full SHA-256 is [base]. [name], [bytes] and
 * [sha256] describe the delta BLOB itself (verified on download, like a gzip/xz copy); [base] is the
 * 64-hex SHA-256 of the OLD map it applies to. [name] follows the copy convention (map name + ".pmd").
 * Only ever one delta, against the immediately-previous map; no chains ([PmTilesDelta]).
 */
data class PackDelta(
    val name: String,
    val bytes: Long,
    val sha256: String,
    /** The 64-hex SHA-256 of the OLD published map this delta rebuilds the new map from. */
    val base: String,
    /** Absolute http(s) URL to download the delta from; null: next to the manifest (see [downloadUrl]). */
    val url: String? = null,
) {
    init {
        require(name.isNotBlank() && !name.contains('/') && !name.contains('\\') && name != "." && name != "..") {
            "Invalid delta name: $name"
        }
        require(sha256.matches(Regex("[0-9a-fA-F]{64}"))) { "Invalid delta sha256 for $name" }
        require(base.matches(Regex("[0-9a-fA-F]{64}"))) { "Invalid delta base for $name" }
        require(url == null || PackFile.parseUrl(url) == url) { "Invalid delta URL for $name" }
    }

    /** Where to download the delta from: its own [url] when the manifest gives one, else [baseUrl] + "/" + [name]. */
    fun downloadUrl(baseUrl: String): String = url ?: PackStore.join(baseUrl, name)

    fun toJson(): JSONObject = JSONObject().put("name", name).put("bytes", bytes).put("sha256", sha256).put("base", base)
        .also { o -> if (url != null) o.put("url", url) }

    companion object {
        /** The delta file name suffix: the map file name + this ("delhi-ncr.pmtiles.pmd"). */
        const val PMD_SUFFIX = ".pmd"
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
    /** World-catalog continent slug ("europe", "north-america", …); null in older manifests (see [RegionCatalog]). */
    val continent: String? = null,
    /** Id of the group the region belongs to (e.g. "germany-bayern"), not itself a region; null for a whole country. */
    val parent: String? = null,
    /** Display names of the group's levels, country first (e.g. ["Germany", "Bayern"]); empty for a whole country. */
    val path: List<String> = emptyList(),
    /** ISO codes of an extract that spans several countries (it then has no [country]). */
    val countries: List<String> = emptyList(),
    /** Ids of the regions that replace this one since the world catalog split it; empty for a normal region. */
    val supersededBy: List<String> = emptyList(),
    /** When the files were built ("2026-12-06T09:14:00Z", UTC; "built_at"); null in older manifests. See [builtDate]. */
    val builtAt: String? = null,
    /**
     * How the region's map was cut from its source ("source"."clip" in packs.json): [CLIP_BOX] for a
     * hand-made region cut to its box (Delhi NCR, Amsterdam), "none" or "polygon" for a catalogue
     * extract of a state or country, whose box is only the extract's bounding box. Null in older
     * manifests and installs. See [fillsBox].
     */
    val clip: String? = null,
    /**
     * The region's deck ramp-unit scale ("deck_ramp_units"): the units a flyover deck's `ramp` tile
     * attribute is a share of the full height in. Null when the manifest declares none — every pack
     * published before the field, whose ramps are on the twentieths scale; the map reads those at
     * [org.orbitmaps.app.map.DeckHeight.V4_RAMP_UNITS] ([org.orbitmaps.app.map.DeckHeight.rampUnits]).
     * A pack built now declares it (the hundredths scale), so its ramps render at the right height.
     */
    val deckRampUnits: Int? = null,
) {
    init {
        require(id.matches(Regex("[a-z0-9][a-z0-9_-]{0,63}"))) { "Invalid region id: $id" }
        require(bbox.size == 4) { "bbox must have 4 numbers" }
        require(center.size == 2) { "center must have 2 numbers" }
        require(country == null || country.matches(COUNTRY)) { "Invalid country code: $country" }
    }

    /** The day [builtAt] names, as people read it ("6 Dec 2026", UTC); null without one. */
    val builtDate: String? get() = builtAt?.let { PackDate.format(it.take(10).replace("-", "")) }

    /** Replaced by smaller regions ([supersededBy]): never offered for a new download or an update. */
    val superseded: Boolean get() = supersededBy.isNotEmpty()

    /**
     * The region's map has data everywhere in its box: a hand-made region cut to its box ([clip] is
     * [CLIP_BOX]). A catalogue extract (a state, a country) does not: its box also covers the
     * neighbours around it, where it has no roads, buildings or names (Haryana's box holds Noida and
     * East Delhi). Installs from before [clip] was kept: a region outside the world catalogue (no
     * [continent], no [parent]), as every box-cut region of packs.json is.
     */
    val fillsBox: Boolean get() = clip?.let { it == CLIP_BOX } ?: (continent == null && parent == null)

    /** True when [lon], [lat] lie inside the region's box (edges included). */
    fun contains(lon: Double, lat: Double): Boolean = lon >= bbox[0] && lon <= bbox[2] && lat >= bbox[1] && lat <= bbox[3]

    /**
     * The kinds of [kinds] this region's download takes: place search once, as the binary index when the region
     * has one ([PackKind.SEARCH] is then only for apps that do not read it), or as the search file when it has
     * none or when the phone could not read this very binary index ([unreadableIndex], its SHA-256: another
     * format version, word lists or Unicode tables than this app's), which a later build of it replaces.
     */
    fun serving(kinds: Set<PackKind>, unreadableIndex: String? = null): Set<PackKind> {
        if (PackKind.SEARCH_INDEX !in kinds) return kinds
        val index = files[PackKind.SEARCH_INDEX] ?: return kinds - PackKind.SEARCH_INDEX
        return if (index.sha256 == unreadableIndex && PackKind.SEARCH in files) kinds - PackKind.SEARCH_INDEX + PackKind.SEARCH else kinds - PackKind.SEARCH
    }

    /** Bytes [kinds] take on the device once installed: compactly where gzip copies are published ([CompactStorage]). */
    fun bytesFor(kinds: Set<PackKind>): Long = serving(kinds).let { k -> files.filterKeys { it in k }.entries.sumOf { (kind, f) -> CompactStorage.installedBytes(kind, f) } }

    /** Bytes downloaded to install [kinds]: less than [bytesFor] where gzip or xz copies are published. */
    fun downloadBytesFor(kinds: Set<PackKind>): Long = serving(kinds).let { k -> files.filterKeys { it in k }.values.sumOf { it.downloadBytes } }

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
            .also { o -> if (continent != null) o.put("continent", continent) }
            .also { o -> if (parent != null) o.put("parent", parent) }
            .also { o -> if (path.isNotEmpty()) o.put("path", JSONArray(path)) }
            .also { o -> if (countries.isNotEmpty()) o.put("countries", JSONArray(countries)) }
            .also { o -> if (supersededBy.isNotEmpty()) o.put("superseded_by", JSONArray(supersededBy)) }
            .also { o -> if (builtAt != null) o.put("built_at", builtAt) }
            .also { o -> if (clip != null) o.put("source", JSONObject().put("clip", clip)) }
            .also { o -> if (deckRampUnits != null) o.put("deck_ramp_units", deckRampUnits) }
    }

    companion object {
        private val COUNTRY = Regex("[A-Z]{2}")
        private val SLUG = Regex("[a-z0-9]+(-[a-z0-9]+)*")
        private val ID = Regex("[a-z0-9][a-z0-9_-]{0,63}")
        private val BUILT = Regex("[0-9]{4}-[0-9]{2}-[0-9]{2}(T[0-9:.]+(Z|[+-][0-9]{2}:?[0-9]{2})?)?")

        /** [clip] of a region cut to its box. */
        const val CLIP_BOX = "bbox"

        /**
         * The manifest's "country" as an upper-case alpha-2 code. Missing, blank or
         * malformed values give null rather than an error, so one bad field from a
         * newer builder does not hide the whole region; the bounding-box lookup in
         * guidance/CountryLocator decides instead.
         */
        fun parseCountry(raw: Any?): String? =
            (raw as? String)?.trim()?.uppercase(java.util.Locale.ROOT)?.takeIf { it.matches(COUNTRY) }

        /** A lowercase slug ("europe", "germany-bayern"); anything else gives null. */
        fun parseSlug(raw: Any?): String? = (raw as? String)?.trim()?.takeIf { it.length <= 64 && it.matches(SLUG) }

        /**
         * The manifest's "superseded_by": the region ids it lists (valid ids,
         * not [self], each once). Missing, not a list, or naming no valid id
         * gives an empty list: a malformed mark never hides a region.
         */
        fun parseSupersededBy(raw: Any?, self: String): List<String> =
            strings(raw).filter { it.matches(ID) && it != self }.distinct()

        /**
         * The manifest's "built_at": an ISO 8601 date or date-time whose day is a real date, kept as
         * written. Missing or malformed gives null, never an error (the region shows no build date).
         */
        fun parseBuilt(raw: Any?): String? = (raw as? String)?.trim()
            ?.takeIf { it.length <= 40 && it.matches(BUILT) && PackDate.format(it.take(10).replace("-", "")) != null }

        /**
         * The manifest's "deck_ramp_units": a positive whole number in a sane range (the authored
         * hundredths scale is 100). Missing, zero, negative, out of range or not a number gives null,
         * never an error, so one bad field from a newer builder does not hide the region; the map then
         * reads the pack's ramps at [org.orbitmaps.app.map.DeckHeight.V4_RAMP_UNITS].
         */
        fun parseRampUnits(raw: Any?): Int? = when (raw) {
            is Number -> raw.toInt().takeIf { it.toDouble() == raw.toDouble() && it in 1..10_000 }
            else -> null
        }

        /** The non-blank strings of a JSON array; anything else gives an empty list. */
        private fun strings(raw: Any?): List<String> = (raw as? JSONArray)?.let { a ->
            (0 until a.length()).mapNotNull { (a.opt(it) as? String)?.trim()?.takeIf(String::isNotEmpty) }
        }.orEmpty()

        fun fromJson(o: JSONObject): RegionPack {
            val filesObj = o.getJSONObject("files")
            val files = buildMap {
                for (key in filesObj.keys()) {
                    val kind = PackKind.fromKey(key) ?: continue // unknown kinds from newer builders are ignored
                    put(kind, PackFile.fromJson(filesObj.getJSONObject(key), kind))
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
                continent = parseSlug(o.opt("continent")),
                parent = parseSlug(o.opt("parent")),
                path = strings(o.opt("path")),
                countries = strings(o.opt("countries")).mapNotNull(::parseCountry).distinct(),
                supersededBy = parseSupersededBy(o.opt("superseded_by"), o.getString("id")),
                builtAt = parseBuilt(o.opt("built_at")),
                clip = parseSlug(o.optJSONObject("source")?.opt("clip")),
                deckRampUnits = parseRampUnits(o.opt("deck_ramp_units")),
            )
        }
    }
}

private fun JSONArray.toDoubles(): List<Double> = (0 until length()).map { getDouble(it) }
