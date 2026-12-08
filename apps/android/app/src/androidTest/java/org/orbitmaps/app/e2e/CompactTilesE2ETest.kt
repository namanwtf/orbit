package org.orbitmaps.app.e2e

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import org.orbitmaps.app.packs.PackFiles
import org.orbitmaps.app.packs.ValhallaTiles
import org.orbitmaps.app.routing.ValhallaConfigWriter
import org.orbitmaps.app.routing.ValhallaMobileEngine
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL

/**
 * Routes are the same over a region's tile tar and over the folder of gzip-compressed tiles
 * the app keeps instead ([org.orbitmaps.app.packs.PackStorage.TILES]): the test region's
 * routing tar is fetched from the pack server once, split while it streams in (as the app
 * does), and Valhalla (valhalla-mobile, the app's engine) answers the same fixed requests
 * over both. Every answer must be identical, byte for byte, errors included.
 *
 * Run on its own by tools/e2e/run-e2e.sh, after the drive test; writes metrics-compactTiles.json.
 */
@RunWith(AndroidJUnit4::class)
class CompactTilesE2ETest {
    private val args = E2eArgs.fromInstrumentation()
    private val report = E2eReport()
    private val dir = File(InstrumentationRegistry.getInstrumentation().targetContext.cacheDir, "compact-tiles-e2e")

    @After
    fun tearDown() {
        dir.deleteRecursively()
    }

    private fun get(url: String): HttpURLConnection = (URL(url).openConnection() as HttpURLConnection).apply {
        connectTimeout = 15_000
        readTimeout = 60_000
        if (responseCode != 200) throw AssertionError("$url: HTTP $responseCode")
    }

    /** Fixed trips in central Amsterdam (inside the small clip CI may build too), lat/lon. */
    private val trips = listOf(
        "Centraal to Vondelpark" to listOf(52.3791, 4.9003, 52.3580, 4.8686),
        "Dam to Rijksmuseum" to listOf(52.3731, 4.8926, 52.3600, 4.8852),
        "Museumplein to Artis" to listOf(52.3573, 4.8818, 52.3660, 4.9166),
        "Westerkerk to Waterlooplein" to listOf(52.3752, 4.8840, 52.3676, 4.9020),
        "Centraal to Schiphol" to listOf(52.3791, 4.9003, 52.3094, 4.7621),
    )
    private val costings = listOf("auto", "bicycle", "pedestrian", "motor_scooter")

    private fun request(p: List<Double>, costing: String, alternates: Int) = JSONObject()
        .put("locations", JSONArray().put(JSONObject().put("lat", p[0]).put("lon", p[1])).put(JSONObject().put("lat", p[2]).put("lon", p[3])))
        .put("costing", costing)
        .put("directions_options", JSONObject().put("units", "kilometers"))
        .put("alternates", alternates)
        .toString()

    private fun answers(config: File, requests: List<String>): List<String> {
        val engine = ValhallaMobileEngine.open(config)
        try {
            return requests.map { r -> runCatching { engine.route(r) }.getOrElse { "error: ${it.message}" } }
        } finally {
            engine.close()
        }
    }

    @Test
    fun routesOverTheTileFolderMatchTheTar() {
        Device.sh("rm -f ${args.outDir}/metrics-$NAME.json")
        try {
            compare()
        } catch (t: Throwable) {
            if (report.failures.isEmpty()) report.failures.add(t.toString())
        } finally {
            Device.writeFile("${args.outDir}/metrics-$NAME.json", report.toJson())
        }
        if (report.failures.isNotEmpty()) fail("Orbit e2e $NAME: ${report.failures.size} failed\n - " + report.failures.joinToString("\n - "))
    }

    private fun compare() {
        dir.deleteRecursively()
        val base = args.packsUrl.trimEnd('/') + "/"
        val (tar, folder, bbox) = report.step("download and split") {
            val manifest = get(base + "packs.json").inputStream.use { JSONObject(it.readBytes().decodeToString()) }
            val region = manifest.getJSONArray("regions").getJSONObject(0)
            val routing = region.getJSONObject("files").getJSONObject("routing")
            val name = routing.getString("name")
            val bbox = region.getJSONArray("bbox").let { b -> (0 until 4).map { b.getDouble(it) } }
            // The tar and its tiles, from one download.
            val tar = File(dir, "tar/$name").apply { parentFile!!.mkdirs() }
            val folder = File(dir, "tiles/${name.removeSuffix(".tar")}.tiles").apply { mkdirs() }
            val split = ValhallaTiles(folder)
            get(base + name).inputStream.use { input ->
                FileOutputStream(tar).use { out ->
                    val buf = ByteArray(256 * 1024)
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n)
                        split.write(buf, 0, n)
                    }
                }
            }
            val result = split.finish()
            split.close()
            report.check("tiles", "the tar splits into tiles", result.ok, result.tiles, "ok", result.problem ?: "")
            report.check("tiles", "whole tar downloaded", tar.length() == routing.getLong("bytes"), tar.length(), "${routing.getLong("bytes")} B")
            report.metric("region", "${region.getString("name")} (${region.getString("id")}, version ${region.optString("version")})")
            report.metric("tar_bytes", tar.length())
            report.metric("tile_folder_bytes", PackFiles.sizeOf(folder))
            report.metric("largest_tile_bytes", result.largestTile)
            report.check("tiles", "the folder is smaller than the tar", PackFiles.sizeOf(folder) < tar.length(), PackFiles.sizeOf(folder), "< ${tar.length()} B")
            Triple(tar, folder, bbox)
        }

        val inside = trips.filter { (_, p) -> listOf(p[0] to p[1], p[2] to p[3]).all { (lat, lon) -> lon in bbox[0]..bbox[2] && lat in bbox[1]..bbox[3] } }
        report.check("routes", "fixed trips inside the test region", inside.size >= 3, inside.size, ">= 3", inside.joinToString { it.first })
        val requests = inside.flatMap { (_, p) -> costings.map { c -> request(p, c, if (c == "auto") 2 else 0) } }
        val labels = inside.flatMap { (t, _) -> costings.map { c -> "$t ($c)" } }

        val overTar = report.step("route over the tar") {
            val t0 = System.nanoTime()
            answers(ValhallaConfigWriter.write(tar), requests).also { report.metric("tar_ms", (System.nanoTime() - t0) / 1_000_000) }
        }
        val overTiles = report.step("route over the tile folder") {
            val t0 = System.nanoTime()
            answers(ValhallaConfigWriter.write(folder), requests).also { report.metric("tile_folder_ms", (System.nanoTime() - t0) / 1_000_000) }
        }
        val routed = overTar.count { !it.startsWith("error:") }
        report.check("routes", "routes found over the tar", routed * 2 > requests.size, routed, "> half of ${requests.size}")
        for (i in requests.indices) {
            val same = overTar[i] == overTiles[i]
            val what = if (overTar[i].startsWith("error:")) overTar[i].take(120) else "${overTar[i].length} B of JSON"
            report.check("routes", "${labels[i]}: same answer over both", same, if (same) what else "differs", "identical")
        }
    }

    private companion object {
        const val NAME = "compactTiles"
    }
}
