package org.orbitmaps.app.routing

import org.json.JSONObject
import org.orbitmaps.app.packs.ValhallaTiles
import java.io.File
import java.io.IOException

/**
 * Writes the Valhalla config for one region: valhalla-mobile's bundled defaults
 * (output of Valhalla's own valhalla_build_config for the engine version it
 * ships), pointed at the region's routing tiles and stripped of everything that
 * could reach outside app storage or the network.
 *
 * The tiles are either the pack's tile tar (memory-mapped by Valhalla) or a
 * folder of gzip-compressed tiles split out of it on download
 * ([org.orbitmaps.app.packs.PackStorage.TILES]), which Valhalla reads through
 * `tile_dir` and inflates into its tile cache when a route first needs a tile.
 *
 * Plain JVM code (org.json only) so it is unit-tested on the JVM.
 */
object ValhallaConfigWriter {
    const val FILE_NAME = "valhalla.json"

    /** Where valhalla-mobile keeps its defaults (a Java resource in its AAR). */
    private const val DEFAULTS_RESOURCE = "/com/valhalla/valhalla/default.json"

    /**
     * Tile cache cap. Valhalla's server default is 1 GB; tiles from the tar are memory
     * mapped, so the cache only holds the decoded tile objects a route touches.
     */
    const val MAX_CACHE_BYTES = 64L * 1024 * 1024

    /** Keys that make Valhalla fetch tiles over HTTP. None may survive. */
    private val NETWORK_KEYS = listOf("tile_url", "tile_url_gz", "tile_url_user_pw")

    /** Inputs Valhalla opens when present; packs carry none of them. */
    private val ABSENT_INPUTS = listOf("traffic_extract")

    fun bundledDefaults(): String =
        ValhallaConfigWriter::class.java.getResourceAsStream(DEFAULTS_RESOURCE)?.use { it.readBytes().decodeToString() }
            ?: throw IOException("$DEFAULTS_RESOURCE is missing: valhalla-mobile is not on the classpath")

    /**
     * The config for routing over [tar]. [tileDir] is where Valhalla would look for
     * loose tiles; it is never written and normally does not exist.
     */
    fun build(defaults: JSONObject, tar: File, tileDir: File): JSONObject {
        val config = base(defaults)
        val mjolnir = config.getJSONObject("mjolnir")
        mjolnir.put("tile_extract", tar.absolutePath)
        mjolnir.put("tile_dir", tileDir.absolutePath)
        mjolnir.put("max_cache_size", MAX_CACHE_BYTES)
        return config
    }

    /**
     * The config for routing over a folder of gzip-compressed tiles ([tileDir]), the largest of
     * which inflates to [largestTileBytes]. No tile extract: Valhalla reads `tile_dir`, which it
     * never writes to without a tile URL. Inflated tiles live in Valhalla's memory, so the cache
     * is an LRU one that, after each request, drops the tiles used longest ago until it is back
     * within [tilesCacheBytes] (soft control: never during a route, which would inflate a tile
     * again and again). Its cap must hold the largest tile, or Valhalla refuses to cache it.
     */
    fun buildForTiles(defaults: JSONObject, tileDir: File, largestTileBytes: Long): JSONObject {
        val config = base(defaults)
        val mjolnir = config.getJSONObject("mjolnir")
        mjolnir.remove("tile_extract")
        mjolnir.put("tile_dir", tileDir.absolutePath)
        mjolnir.put("use_lru_mem_cache", true)
        mjolnir.put("lru_mem_cache_hard_control", false)
        mjolnir.put("use_simple_mem_cache", false)
        mjolnir.put("max_cache_size", tilesCacheBytes(largestTileBytes))
        return config
    }

    /**
     * Tile cache cap for a tile folder: twice the largest tile, at least [MAX_CACHE_BYTES]. A city
     * pack fits whole (Amsterdam: 45 MB of tiles, the largest 35 MB); a bigger region keeps the
     * tiles of the last routes and inflates others again when a route reaches them.
     */
    fun tilesCacheBytes(largestTileBytes: Long): Long = maxOf(MAX_CACHE_BYTES, 2 * largestTileBytes)

    private fun base(defaults: JSONObject): JSONObject {
        val config = JSONObject(defaults.toString()) // deep copy
        val mjolnir = config.optJSONObject("mjolnir") ?: JSONObject().also { config.put("mjolnir", it) }
        for (k in NETWORK_KEYS + ABSENT_INPUTS) mjolnir.remove(k)
        // No elevation tiles in packs: without the key Valhalla reports heights as null.
        config.optJSONObject("additional_data")?.remove("elevation")
        // Logs go nowhere on Android; keep them plain.
        config.optJSONObject("logging")?.put("color", false)
        return config
    }

    /**
     * Writes [FILE_NAME] next to [routing] (atomically) unless an identical file is already
     * there: for a tile tar, or for a tile folder ([routing] is a directory). Returns the config file.
     */
    fun write(routing: File, defaultsJson: String = bundledDefaults()): File {
        val dir = routing.absoluteFile.parentFile ?: throw IOException("No folder for ${routing.path}")
        val config = if (routing.isDirectory) {
            buildForTiles(JSONObject(defaultsJson), routing.absoluteFile, ValhallaTiles.largestTile(routing))
        } else {
            build(JSONObject(defaultsJson), routing.absoluteFile, File(dir, "valhalla-tiles"))
        }
        // Android's org.json escapes every "/" as "\/": valid JSON, but undo it so the
        // paths in the file read as paths.
        val json = config.toString(1).replace("\\/", "/")
        val target = File(dir, FILE_NAME)
        if (target.isFile && target.readText() == json) return target
        val tmp = File(dir, "$FILE_NAME.tmp")
        tmp.writeText(json)
        if (!tmp.renameTo(target)) {
            target.delete()
            if (!tmp.renameTo(target)) throw IOException("Could not write ${target.path}")
        }
        return target
    }

    /** The tile tar a config points at (for checks and tests). */
    fun tileExtract(config: JSONObject): String? = config.optJSONObject("mjolnir")?.optString("tile_extract")?.takeIf { it.isNotEmpty() }

    /** The tile folder a config points at (for checks and tests). */
    fun tileDir(config: JSONObject): String? = config.optJSONObject("mjolnir")?.optString("tile_dir")?.takeIf { it.isNotEmpty() }
}
