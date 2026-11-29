package org.orbitmaps.app.packs

import org.json.JSONArray
import org.json.JSONObject
import java.io.InputStreamReader

/**
 * The compact offline region index bundled in the APK (assets/world/
 * region-index.json, written by infra/scripts/packs_manifest.py index from the
 * published packs.json). It lists every downloadable region's id, name, box,
 * centre, default-download size and tree fields — not the pack files
 * themselves — so the Offline regions catalogue, "Near you" and the "Download
 * this region?" prompt work with zero network.
 *
 * The index is only a lightweight stand-in for discovery: the regions it
 * returns carry a single synthetic "map" file whose byte count is the download
 * size ([SIZE_FILE]), enough for [RegionCatalog], [RegionLocator] and
 * [RegionBanner] to show and size a region, but not to download it. When the
 * network is available the live manifest ([PackStore.fetchManifest]) is
 * fetched and takes over — it has the authoritative URLs, hashes and sizes —
 * so an actual download always uses the live manifest (AppViewModel.download
 * fetches it first when only the bundled index is loaded).
 *
 * Format (v1), one region per line:
 *
 *     {"v":1,"generated":"<ISO8601>","regions":[
 *       {"id","name","bbox":[w,s,e,n],"center":[lon,lat],"dl":<bytes>,
 *        "c":country?,"k":continent?,"p":parent?,"path":[…]?,"cc":[…]?,"sup":[…]?}]}
 *
 * Plain Kotlin (no Android types): unit-tested on the JVM.
 */
object RegionIndex {
    const val VERSION = 1

    /** The bundled index's path in assets ("world/region-index.json"). */
    const val ASSET = "${WorldBase.DIR}/region-index.json"

    /** The name of the synthetic "map" file that carries a region's download size. */
    private const val SIZE_FILE_SUFFIX = ".dl"

    /** A placeholder hash for the synthetic size file: never used to verify a download. */
    private const val PLACEHOLDER_SHA = "0000000000000000000000000000000000000000000000000000000000000000"

    /**
     * The bundled index's regions, or an empty list when none is bundled or it
     * cannot be read. Reads the APK: call it off the main thread, once.
     */
    fun detect(files: BundledFiles): List<RegionPack> =
        try {
            files.open(ASSET)?.use { parse(InputStreamReader(it, Charsets.UTF_8).readText()) }.orEmpty()
        } catch (e: Exception) {
            emptyList()
        }

    /**
     * The regions of a region-index.json. A wrong version, or a malformed
     * region, is skipped rather than failing the whole list: a stray entry
     * from a newer builder never hides the rest. Returns an empty list for a
     * bad or empty document.
     */
    fun parse(json: String): List<RegionPack> {
        val root = runCatching { JSONObject(json) }.getOrNull() ?: return emptyList()
        if (root.optInt("v", 0) != VERSION) return emptyList()
        val regions = root.optJSONArray("regions") ?: return emptyList()
        val out = ArrayList<RegionPack>(regions.length())
        for (i in 0 until regions.length()) {
            val o = regions.optJSONObject(i) ?: continue
            runCatching { region(o) }.getOrNull()?.let(out::add)
        }
        return out
    }

    private fun region(o: JSONObject): RegionPack {
        val id = o.getString("id")
        val bbox = o.getJSONArray("bbox").toDoubles()
        val center = o.getJSONArray("center").toDoubles()
        val dl = o.optLong("dl", 0L).coerceAtLeast(1L)
        // One synthetic "map" file so the region reports its download size
        // ([RegionPack.downloadBytesFor]); it is never downloaded (see the class doc).
        val file = PackFile(name = id + SIZE_FILE_SUFFIX, bytes = dl, sha256 = PLACEHOLDER_SHA)
        return RegionPack(
            id = id,
            name = o.optString("name", id),
            bbox = bbox,
            center = center,
            version = "",
            files = mapOf(PackKind.MAP to file),
            country = RegionPack.parseCountry(o.opt("c")),
            continent = RegionPack.parseSlug(o.opt("k")),
            parent = RegionPack.parseSlug(o.opt("p")),
            path = strings(o.opt("path")),
            countries = strings(o.opt("cc")).mapNotNull { RegionPack.parseCountry(it) }.distinct(),
            supersededBy = RegionPack.parseSupersededBy(o.opt("sup"), id),
        )
    }

    private fun strings(raw: Any?): List<String> = (raw as? JSONArray)?.let { a ->
        (0 until a.length()).mapNotNull { (a.opt(it) as? String)?.trim()?.takeIf(String::isNotEmpty) }
    }.orEmpty()

    private fun JSONArray.toDoubles(): List<Double> = (0 until length()).map { getDouble(it) }
}
