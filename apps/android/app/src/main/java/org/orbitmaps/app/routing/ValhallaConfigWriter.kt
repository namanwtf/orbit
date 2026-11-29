package org.orbitmaps.app.routing

import org.json.JSONObject
import java.io.File
import java.io.IOException

/**
 * Writes the Valhalla config for one region: valhalla-mobile's bundled defaults
 * (output of Valhalla's own valhalla_build_config for the engine version it
 * ships), pointed at the region's tile tar and stripped of everything that could
 * reach outside app storage or the network.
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
        val config = JSONObject(defaults.toString()) // deep copy
        val mjolnir = config.optJSONObject("mjolnir") ?: JSONObject().also { config.put("mjolnir", it) }
        mjolnir.put("tile_extract", tar.absolutePath)
        mjolnir.put("tile_dir", tileDir.absolutePath)
        mjolnir.put("max_cache_size", MAX_CACHE_BYTES)
        for (k in NETWORK_KEYS + ABSENT_INPUTS) mjolnir.remove(k)
        // No elevation tiles in packs: without the key Valhalla reports heights as null.
        config.optJSONObject("additional_data")?.remove("elevation")
        // Logs go nowhere on Android; keep them plain.
        config.optJSONObject("logging")?.put("color", false)
        return config
    }

    /**
     * Writes [FILE_NAME] next to [tar] (atomically) unless an identical file is
     * already there. Returns the config file.
     */
    fun write(tar: File, defaultsJson: String = bundledDefaults()): File {
        val dir = tar.absoluteFile.parentFile ?: throw IOException("No folder for ${tar.path}")
        // Android's org.json escapes every "/" as "\/": valid JSON, but undo it so the
        // paths in the file read as paths.
        val json = build(JSONObject(defaultsJson), tar.absoluteFile, File(dir, "valhalla-tiles")).toString(1).replace("\\/", "/")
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
}
