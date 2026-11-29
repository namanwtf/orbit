package org.orbitmaps.app.packs

import android.content.res.AssetManager
import org.orbitmaps.search.JsonReader
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.InputStreamReader
import java.security.MessageDigest

/**
 * Read-only files that ship inside the app (Android: the APK's assets; tests:
 * a map or a directory).
 */
interface BundledFiles {
    /** The file at [path] ("world/world-base.json"), or null when it is not bundled. */
    fun open(path: String): InputStream?

    /** Names of the files directly in [dir] (empty when there is no such directory). */
    fun list(dir: String): List<String>
}

/** The APK's assets. [open] and [list] read the APK: call them off the main thread. */
class AssetFiles(private val assets: AssetManager) : BundledFiles {
    override fun open(path: String): InputStream? = try {
        assets.open(path)
    } catch (e: IOException) {
        null
    }

    override fun list(dir: String): List<String> = try {
        assets.list(dir)?.toList().orEmpty()
    } catch (e: IOException) {
        emptyList()
    }
}

/** One file of the world base, as world-base.json lists it. */
data class WorldBaseFile(val kind: String, val name: String, val bytes: Long, val sha256: String) {
    /** Path inside the bundled files ("world/world.pmtiles"). */
    val path: String get() = "${WorldBase.DIR}/$name"
}

/**
 * The small world bundled with the app (infra/README.md, "World base"): a
 * world map (PMTiles, OpenMapTiles layers, z0–[maxZoom], drawn by the same
 * style as the region packs), a world place index and region borders, so the
 * map is never blank: first start, offline, Private mode. Built by
 * .github/workflows/world-base.yml; the Android build copies the files listed
 * in infra/world-base/world-base.lock into assets/world/, with a
 * world-base.json naming them.
 *
 * The feature is detected at run time: a build made with
 * `-Porbit.worldBase=skip`, offline, or before the first published world base
 * has no assets/world/, and [detect] returns [NONE] ([available] false); the
 * app then works as before (online world map, or downloaded regions only).
 *
 * The map is read in place from the APK, where it is stored uncompressed
 * (`noCompress "pmtiles"`): MapLibre Native's PMTiles source fetches byte
 * ranges through its resource loader, which serves `asset://` URLs from the
 * APK with seeks ([mapUrl]). [copyMapTo] is the fallback should a MapLibre
 * version not read ranges from assets: one copy per world base version in
 * the app's files, read as `pmtiles://file://`.
 */
data class WorldBase(
    val version: String?,
    val builtAt: String?,
    val maxZoom: Int?,
    val files: List<WorldBaseFile>,
) {
    /** A world map is bundled: the map is never blank. */
    val available: Boolean get() = map != null

    val map: WorldBaseFile? get() = file(KIND_MAP)
    val search: WorldBaseFile? get() = file(KIND_SEARCH)
    val borders: WorldBaseFile? get() = file(KIND_BORDERS)

    fun file(kind: String): WorldBaseFile? = files.firstOrNull { it.kind == kind }

    /** The bundled map's path in the assets ("world/world.pmtiles"), or null. */
    val mapAsset: String? get() = map?.path

    /** The style source URL that reads the bundled map in place, or null without one. */
    val mapUrl: String? get() = mapAsset?.let { "pmtiles://asset://$it" }

    /** Changes when a new world base is bundled (a style reload is needed). */
    val key: String get() = "world|${version ?: "?"}|${map?.sha256 ?: "-"}"

    /**
     * Copies the bundled map to [dir] once per version (an app update brings a
     * new one; older copies are deleted) and returns the copy, or null without
     * a map. Checks the copy's size and SHA-256 against world-base.json, and
     * records the version and SHA-256 it was checked against next to it
     * (`<copy>.ok`): an existing copy is used again only when its size and
     * that record match world-base.json, so a copy of another build that
     * happens to have the same size is replaced. Disk I/O: call it off the
     * main thread.
     */
    fun copyMapTo(files: BundledFiles, dir: File): File? {
        val m = map ?: return null
        val name = "world-${(version ?: "0").filter { it.isLetterOrDigit() }}-${m.sha256.take(12)}.pmtiles"
        val target = File(dir, name)
        val stamp = File(dir, "$name.ok")
        val expected = stampText(m)
        if (target.isFile && target.length() == m.bytes && stamp.isFile && runCatching { stamp.readText() }.getOrNull() == expected) return target
        dir.mkdirs()
        stamp.delete()
        val part = File(dir, "$name.part")
        val digest = MessageDigest.getInstance("SHA-256")
        val input = files.open(m.path) ?: return null
        input.use { src ->
            part.outputStream().use { out ->
                val buf = ByteArray(1 shl 16)
                while (true) {
                    val n = src.read(buf)
                    if (n < 0) break
                    digest.update(buf, 0, n)
                    out.write(buf, 0, n)
                }
            }
        }
        val sha = digest.digest().joinToString("") { "%02x".format(it) }
        if (part.length() != m.bytes || sha != m.sha256) {
            part.delete()
            throw IOException("bundled ${m.name} does not match world-base.json (${part.length()} bytes, sha256 $sha)")
        }
        target.delete()
        if (!part.renameTo(target)) {
            part.delete()
            throw IOException("could not store ${target.name}")
        }
        // Written last: a copy without its record (an interrupted copy) is made again.
        stamp.writeText(expected)
        dir.listFiles()
            ?.filter { (it.name.endsWith(".pmtiles") || it.name.endsWith(".pmtiles.ok")) && it.name.startsWith("world-") && it != target && it != stamp }
            ?.forEach { it.delete() }
        return target
    }

    /** What [copyMapTo] records about a checked copy: this world base's version and the map's size and SHA-256. */
    private fun stampText(m: WorldBaseFile): String = "version=${version.orEmpty()}\nbytes=${m.bytes}\nsha256=${m.sha256}\n"

    /** [copyMapTo] as a style source URL. */
    fun copiedMapUrl(files: BundledFiles, dir: File): String? = copyMapTo(files, dir)?.let { "pmtiles://file://${it.absolutePath}" }

    companion object {
        const val DIR = "world"
        const val MANIFEST = "$DIR/world-base.json"
        const val KIND_MAP = "map"
        const val KIND_SEARCH = "search"
        const val KIND_BORDERS = "borders"

        /** No world base bundled. */
        val NONE = WorldBase(version = null, builtAt = null, maxZoom = null, files = emptyList())

        /**
         * The bundled world base: world-base.json, keeping only the files that
         * are really there. [NONE] when nothing (or nothing readable) is
         * bundled. Reads the APK: call it off the main thread, once.
         */
        fun detect(files: BundledFiles): WorldBase {
            val present = files.list(DIR).toSet()
            if ("world-base.json" !in present) return NONE
            val parsed = try {
                files.open(MANIFEST)?.use { parse(InputStreamReader(it, Charsets.UTF_8)) }
            } catch (e: IllegalArgumentException) {
                null
            } catch (e: IOException) {
                null
            } ?: return NONE
            return parsed.copy(files = parsed.files.filter { it.name in present })
        }

        /**
         * world-base.json as the Android build writes it:
         * {"v":1,"version":..,"built_at":..,"maxzoom":..,"files":[{"kind","name","bytes","sha256"}]}.
         * Unknown fields and file kinds are kept or skipped, never an error.
         */
        fun parse(reader: java.io.Reader): WorldBase {
            val json = JsonReader(reader)
            var version: String? = null
            var builtAt: String? = null
            var maxZoom: Int? = null
            val out = ArrayList<WorldBaseFile>()
            json.beginObject()
            while (json.hasNext()) {
                when (json.nextName()) {
                    "version" -> version = json.nextValue()?.let { if (it is Double) it.toLong().toString() else it.toString() }
                    "built_at" -> builtAt = json.nextValue() as? String
                    "maxzoom" -> maxZoom = (json.nextValue() as? Double)?.toInt()
                    "files" -> {
                        if (json.peekKind() != JsonReader.Kind.ARRAY) {
                            json.skipValue()
                            continue
                        }
                        json.beginArray()
                        while (json.hasNext()) {
                            val m = json.nextValue() as? Map<*, *> ?: continue
                            val kind = m["kind"] as? String ?: continue
                            val name = m["name"] as? String ?: continue
                            // A plain file name: never a path out of assets/world/.
                            if (name.isEmpty() || '/' in name || name.startsWith(".")) continue
                            out += WorldBaseFile(
                                kind = kind,
                                name = name,
                                bytes = (m["bytes"] as? Double)?.toLong() ?: -1L,
                                sha256 = (m["sha256"] as? String).orEmpty(),
                            )
                        }
                        json.endArray()
                    }
                    else -> json.skipValue()
                }
            }
            json.endObject()
            return WorldBase(version, builtAt, maxZoom, out)
        }
    }
}
