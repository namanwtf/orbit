package org.orbitmaps.app.e2e

import org.orbitmaps.app.geo.LngLat
import org.orbitmaps.app.packs.PackFile
import org.orbitmaps.app.packs.PackKind
import org.orbitmaps.app.packs.RegionPack
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import java.util.zip.GZIPOutputStream

/**
 * A downloaded region like a state's extract around the test region (ScenarioE2ETest.regionCutToItsBoxDrawnInFull):
 * its box holds the whole Amsterdam test region, but its map has no roads, buildings or names there, as Haryana's
 * box holds Noida and East Delhi while its map has nothing of them. It is a catalogue region (a continent and a
 * parent: an extract, not cut to its box). Written straight into the pack folder as PackStore keeps a region
 * (region.json and the map file), never downloaded, and removed again by [remove].
 *
 * Its map is a valid PMTiles file with one tile, zoom 0, holding an empty "water" layer: MapLibre opens it
 * and draws nothing from it at any zoom, as a state's map draws nothing outside the state.
 */
object WideRegion {
    const val ID = "e2e-wide-extract"
    const val NAME = "Wide test extract"
    const val FILE = "$ID.pmtiles"

    /** The Netherlands' box: it holds the whole test region. */
    val BBOX = listOf(3.3, 50.7, 7.3, 53.6)

    fun install(root: File): RegionPack {
        val dir = File(root, ID).apply { mkdirs() }
        val bytes = emptyMap()
        File(dir, FILE).writeBytes(bytes)
        val sha = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
        val pack = RegionPack(
            id = ID,
            name = NAME,
            bbox = BBOX,
            center = listOf((BBOX[0] + BBOX[2]) / 2, (BBOX[1] + BBOX[3]) / 2),
            version = "20261214",
            files = mapOf(PackKind.MAP to PackFile(FILE, bytes.size.toLong(), sha)),
            country = "NL",
            continent = "europe",
            parent = "netherlands",
        )
        File(dir, "region.json").writeText(pack.toJson().toString(1))
        return pack
    }

    fun remove(root: File) {
        File(root, ID).takeIf { it.parentFile?.canonicalPath == root.canonicalPath }?.deleteRecursively()
    }

    fun holds(p: LngLat): Boolean = p.lon >= BBOX[0] && p.lon <= BBOX[2] && p.lat >= BBOX[1] && p.lat <= BBOX[3]

    /** PMTiles v3 (gzip inside): one zoom-0 tile with an empty "water" layer, the header's bounds [BBOX]. */
    private fun emptyMap(): ByteArray {
        // The tile: layers { name "water", extent 4096, version 2 } and no features.
        val layer = byteArrayOf(0x0A, 0x05) + "water".toByteArray() + byteArrayOf(0x28, 0x80.toByte(), 0x20, 0x78, 0x02)
        val tile = gzip(byteArrayOf(0x1A, layer.size.toByte()) + layer)
        // The root directory: one entry, tile id 0 (zoom 0), run length 1, the tile's length, offset 0 (written + 1).
        val dir = gzip(varint(1) + varint(0) + varint(1) + varint(tile.size.toLong()) + varint(1))
        val meta = gzip("""{"name":"$NAME","format":"pbf","vector_layers":[{"id":"water","fields":{}}]}""".toByteArray())
        val header = ByteBuffer.allocate(127).order(ByteOrder.LITTLE_ENDIAN)
        header.put("PMTiles".toByteArray()).put(3)
        val dirAt = 127L
        val metaAt = dirAt + dir.size
        val tilesAt = metaAt + meta.size
        header.putLong(dirAt).putLong(dir.size.toLong())
        header.putLong(metaAt).putLong(meta.size.toLong())
        header.putLong(0).putLong(0) // no leaf directories
        header.putLong(tilesAt).putLong(tile.size.toLong())
        header.putLong(1).putLong(1).putLong(1) // addressed tiles, tile entries, tile contents
        header.put(1) // clustered
        header.put(2) // internal compression: gzip
        header.put(2) // tile compression: gzip
        header.put(1) // tile type: MVT
        header.put(0).put(0) // min and max zoom
        header.putInt(e7(BBOX[0])).putInt(e7(BBOX[1])).putInt(e7(BBOX[2])).putInt(e7(BBOX[3]))
        header.put(0).putInt(e7((BBOX[0] + BBOX[2]) / 2)).putInt(e7((BBOX[1] + BBOX[3]) / 2))
        return header.array() + dir + meta + tile
    }

    private fun e7(deg: Double): Int = Math.round(deg * 1e7).toInt()

    private fun varint(v: Long): ByteArray {
        val out = ByteArrayOutputStream()
        var x = v
        while (x >= 0x80) {
            out.write(((x and 0x7F) or 0x80).toInt())
            x = x ushr 7
        }
        out.write(x.toInt())
        return out.toByteArray()
    }

    private fun gzip(b: ByteArray): ByteArray = ByteArrayOutputStream().also { o -> GZIPOutputStream(o).use { it.write(b) } }.toByteArray()
}
