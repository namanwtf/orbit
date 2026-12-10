package org.orbitmaps.search

import java.io.ByteArrayOutputStream
import java.io.File
import java.io.StringReader
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The binary index (FORMAT.md) answers exactly as the index the app builds from the same pack file:
 * same entries, order, scores and matched names, key by key; it keeps the rest of the file the app
 * uses; and a file that is truncated, corrupt, of another version or written from other word lists
 * fails to open with [IndexFormatException] instead of answering otherwise.
 */
class BinaryIndexTest {
    private val fixtureJson: String by lazy {
        javaClass.getResourceAsStream("/fixture-index.json")!!.reader(Charsets.UTF_8).use { it.readText() }
            .replaceFirst("\"items\":", "\"tags\":{},\"items\":")
    }

    private fun write(json: String): ByteArray = ByteArrayOutputStream().also { PackIndex.write(StringReader(json), it) }.toByteArray()

    private fun open(bytes: ByteArray): PackIndex = PackIndex.open(ByteBuffer.wrap(bytes))

    /** Every query typed key by key, near and nowhere, gives the same hits from both. */
    private fun assertSameAnswers(json: SearchIndex, bin: SearchIndex, queries: List<Pair<String, LngLat?>>) {
        assertEquals(json.size, bin.size)
        assertEquals(json.places, bin.places)
        assertEquals(json.vocabularySize, bin.vocabularySize)
        var hits = 0
        for ((q, near) in queries) for (i in 1..q.length) {
            val typed = q.substring(0, i)
            for (limit in intArrayOf(8, 24)) {
                val a = json.search(typed, near, limit)
                hits += a.size
                assertEquals(a, bin.search(typed, near, limit), "\"$typed\" near $near")
            }
        }
        assertTrue(hits > 0, "the queries found nothing")
    }

    /** Names of the index as typed: whole, half, with two letters swapped, with one left out. */
    private fun typedNames(index: SearchIndex, n: Int, near: List<LngLat?>, seed: Int): List<Pair<String, LngLat?>> {
        val rnd = Random(seed)
        val out = ArrayList<Pair<String, LngLat?>>()
        repeat(n) {
            val name = index.data.name(rnd.nextInt(index.size))
            val at = near[rnd.nextInt(near.size)]
            out += name to at
            if (name.length > 5) {
                val i = 1 + rnd.nextInt(name.length - 3)
                out += (name.substring(0, i) + name[i + 1] + name[i] + name.substring(i + 2)) to at
                out += name.removeRange(i, i + 1) to at
            }
        }
        return out
    }

    @Test
    fun fixtureAnswersAsJson() {
        val json = LoadProbe.appIndex(StringReader(fixtureJson))
        val bin = open(write(fixtureJson)).index
        val bench = Fixtures.benchmark().filter { it.region == "fixture" }.map { it.query to it.near }
        val near = listOf(null, LngLat(77.03, 28.46), LngLat(4.89, 52.37))
        assertSameAnswers(json, bin, bench + typedNames(json, 150, near, 1))
    }

    @Test
    fun builderOutputAnswersAsJson() {
        val f = System.getProperty("orbit.builderOutput")?.let(::File)?.takeIf { it.isFile } ?: return
        val text = f.readText()
        val json = LoadProbe.appIndex(StringReader(text))
        val pack = open(write(text))
        assertSameAnswers(json, pack.index, typedNames(json, 200, listOf(null, LngLat(77.03, 28.46)), 2))
        assertSameSide(text, pack)
    }

    @Test
    fun syntheticPackAnswersAsJson() {
        val text = synthetic(20_000, Random(5))
        val json = LoadProbe.appIndex(StringReader(text))
        val pack = open(write(text))
        val near = listOf(null, LngLat(4.85, 52.35), LngLat(77.05, 28.45))
        assertSameAnswers(json, pack.index, typedNames(json, 400, near, 3) + listOf(
            "linnaeus 2" to null, "sector 29" to near[2], "शिव मंदिर" to null, "shiv mandir" to near[2], "Москва" to null,
            "moskva" to null, "old north" to null, "cafe street" to null, "café" to near[1], "h-34 sector" to near[2],
        ))
        assertSameSide(text, pack)
    }

    @Test
    fun detailsOfTakesTheLastThatHoldsSomething() {
        val json = """{"v":3,"tags":{"amenity=cafe":[0,1]},"loc":["Gurgaon 122001"],"items":[
            ["Cafe One","food",77.1,28.4,30,{"p":"+91 1","l":0}],
            ["Cafe One","food",77.1,28.4,30,{"h":"Mo-Su"}],
            ["Cafe One","food",77.1,28.4,30,{"p":"  "}],
            ["H-34, Sector 29, Gurgaon","address",77.2,28.5,10],
            ["H-35, Sector 29, Gurgaon","address",77.2,28.5,10,{"a":"H-35"}]]}"""
        val pack = open(write(json))
        val key = PlaceKey.of("Cafe One", "food", 77.1, 28.4)
        assertEquals("Mo-Su", pack.detailsOf(key) { (it["h"] as? String)?.ifBlank { null } ?: (it["p"] as? String)?.ifBlank { null } })
        assertEquals("+91 1", pack.detailsOf(key) { (it["p"] as? String)?.ifBlank { null } })
        assertNull(pack.detailsOf(key) { (it["w"] as? String) })
        assertEquals(listOf("Gurgaon 122001"), pack.loc())
        // the plain address is not kept; the one with details is
        assertEquals(4, pack.rows)
        assertEquals("H-35, Sector 29, Gurgaon", pack.rowName(3))
        assertTrue(pack.hasAddresses)
    }

    @Test
    fun rowsTheEntriesCannotGiveBackAreKeptWhole() {
        // more decimals than an entry keeps, a rank past a byte, a blank name; details of every kind of value
        val text = """{"v":3,"tags":{"shop=x":[1,2]},"items":[
            ["Cafe One","food",77.1,28.4,30,{"p":"+91 1","n":12,"x":-0.0,"y":1.5e300,"q":-7,"f":0.25,"z":[true,false,null,"Cafe One"],"w":{"p":"+91 1","e":{}}}],
            ["Precise","shop",4.123456789,52.987654321,7],
            ["Ranked","shop",4.1,52.9,1000],
            ["  ","shop",4.1,52.9,3,{"a":[]}],
            ["South West","stop",-179.99999,-89.5,0],
            ["Cafe One","food",77.1,28.4,30,{"p":"+91 1"}]]}"""
        val pack = open(write(text))
        assertSameSide(text, pack)
        assertEquals((-0.0).toRawBits(), (pack.rowDetails(0)!!["x"] as Double).toRawBits())
    }

    @Test
    fun packedIntsReadBackEveryValue() {
        val rnd = Random(11)
        for (n in listOf(0, 1, 63, 64, 65, 200, 1000)) {
            // blocks of every width: constant, small, mixed and the whole int range
            val a = IntArray(n) { i ->
                when ((i / 64) % 4) {
                    0 -> 42
                    1 -> rnd.nextInt(100)
                    2 -> rnd.nextInt(1 shl rnd.nextInt(1, 31))
                    else -> if (i % 2 == 0) Int.MIN_VALUE else Int.MAX_VALUE
                }
            }
            val b = IntArray(n) { rnd.nextInt() }
            val ints = Bytes().also { Packed.write(a, n, it) }.toArray()
            val reader = PackedInts(ByteBuffer.wrap(ints).order(ByteOrder.LITTLE_ENDIAN), Section(0, ints.size.toLong()))
            assertEquals(n, reader.size)
            for (i in 0 until n) assertEquals(a[i], reader[i], "value $i of $n")
            val pairs = Bytes().also { PackedPairs.write(a, b, it) }.toArray()
            val pr = PackedPairsReader(ByteBuffer.wrap(pairs).order(ByteOrder.LITTLE_ENDIAN), Section(0, pairs.size.toLong()))
            assertEquals(n, pr.size)
            for (i in 0 until n) {
                pr.get(i)
                assertEquals(a[i], pr.first, "first $i of $n")
                assertEquals(b[i], pr.second, "second $i of $n")
            }
            assertFailsWith<IndexOutOfBoundsException> { reader[n] }
            if (n > 0) {
                // a block whose bits would run past the section is refused when opened
                val bad = ints.copyOf()
                ByteBuffer.wrap(bad).order(ByteOrder.LITTLE_ENDIAN).putInt(12, (1 shl 26) or 32)
                assertFailsWith<IndexFormatException> { PackedInts(ByteBuffer.wrap(bad).order(ByteOrder.LITTLE_ENDIAN), Section(0, bad.size.toLong())) }
            }
        }
    }

    @Test
    fun refusesWhatItCannotWriteFaithfully() {
        assertFailsWith<IllegalStateException> { write("""{"v":3,"tags":{},"tags":{},"items":[["A","shop",1.0,2.0,3]]}""") }
        assertFailsWith<IllegalStateException> { write("""{"v":3,"tags":{},"items":[["A","shop",1.0,2.0,3]],"loc":["x"]}""") }
    }

    @Test
    fun aFileWithoutTagsBeforeItsItemsHasNone() {
        // Packs from before the section, and one after the items (which the app does not use either).
        for (text in listOf(
            """{"v":1,"items":[["A","shop",1.0,2.0,3],["1, Main Street","address",1.0,2.0,1]]}""",
            """{"v":2,"items":[["A","shop",1.0,2.0,3]],"tags":{"shop=bakery":[0]}}""",
        )) {
            val pack = open(write(text))
            assertNull(pack.tags())
            assertSameSide(text, pack)
        }
        // An empty section is a section.
        val empty = """{"v":3,"tags":{},"items":[["A","shop",1.0,2.0,3]]}"""
        assertEquals(emptyMap(), open(write(empty)).tags())
    }

    @Test
    fun typoTreeYieldsEveryWordTheScanCanAccept() {
        val text = synthetic(5_000, Random(9))
        val data = open(write(text)).index.data
        val vocab = List(data.vocabSize) { data.word(it).toString() }
        val skels = List(data.skelSize) { data.skel(it).toString() }
        val fuzzy = Fuzzy()
        val rnd = Random(4)
        fun accepted(token: String, words: List<String>, k: Int) = words.indices.filter { w ->
            val word = words[w]
            val la = token.length
            word.length >= la - k && fuzzy.compare(token, word, k) &&
                (fuzzy.full <= k && word.length <= la + k || fuzzy.prefix <= k && word.length > la)
        }
        repeat(300) {
            val base = vocab[rnd.nextInt(vocab.size)]
            val token = when (rnd.nextInt(3)) {
                0 -> base
                1 -> if (base.length > 2) base.removeRange(1, 2) else base + "x"
                else -> base.take(maxOf(1, base.length - 1)) + "q"
            }
            for (k in 1..2) {
                val got = ArrayList<Int>()
                data.typoCandidates(token, k) { got += it }
                assertEquals(got.sorted(), got, "ascending for $token")
                assertEquals(got.size, got.toSet().size, "once each for $token")
                assertTrue(got.containsAll(accepted(token, vocab, k)), "every candidate of \"$token\" (k=$k)")
            }
            val sk = TextNormalizer.skeleton(token) ?: return@repeat
            val got = ArrayList<Int>()
            data.skelTypoCandidates(sk) { got += it }
            assertEquals(got.sorted(), got)
            assertTrue(got.containsAll(accepted(sk, skels, 1)), "every skeleton candidate of \"$sk\"")
        }
    }

    @Test
    fun truncatedFileFailsToOpen() {
        val bytes = write(fixtureJson)
        for (cut in listOf(0, 7, 63, 64, 100, bytes.size / 3, bytes.size / 2, bytes.size - 8, bytes.size - 1)) {
            assertFailsWith<IndexFormatException>("cut at $cut") { open(bytes.copyOf(cut)) }
        }
    }

    @Test(timeout = 60_000)
    fun corruptFileFailsCleanly() {
        val bytes = write(synthetic(3_000, Random(2)))
        val rnd = Random(8)
        var refused = 0
        repeat(400) {
            val bad = bytes.copyOf()
            val at = rnd.nextInt(bad.size)
            bad[at] = (bad[at].toInt() xor (1 shl rnd.nextInt(8))).toByte()
            try {
                val pack = open(bad)
                // opened (the flip was in data the checks do not cover): it answers, or throws, and does not hang
                for (q in listOf("linnaeus", "sector 2", "shiv", "moskva", "cafe stret")) pack.index.search(q, null, 8)
            } catch (e: IndexFormatException) {
                refused++
            } catch (e: RuntimeException) {
                // a read outside the data: the app falls back to the pack's search file
            }
        }
        assertTrue(refused > 0)
        // the header and section table are covered by a checksum
        for (at in listOf(9, 13, 17, 41, 45, 70, 90)) {
            val bad = bytes.copyOf()
            bad[at] = (bad[at].toInt() xor 0x10).toByte()
            assertFailsWith<IndexFormatException>("byte $at") { open(bad) }
        }
    }

    /** [bytes] with the header long or int at [at] set to [v] and the checksum made right again. */
    private fun patched(bytes: ByteArray, at: Int, v: Long, long: Boolean): ByteArray {
        val out = bytes.copyOf()
        val b = ByteBuffer.wrap(out).order(ByteOrder.LITTLE_ENDIAN)
        if (long) b.putLong(at, v) else b.putInt(at, v.toInt())
        val tableEnd = BinaryFormat.HEADER + b.getInt(40) * BinaryFormat.SECTION_ENTRY
        b.putInt(BinaryFormat.CRC_AT, BinaryIndexWriter.headerCrc(out, tableEnd))
        return out
    }

    @Test
    fun otherVersionFailsToOpen() {
        val bytes = write(fixtureJson)
        open(bytes)
        // an intact file this code does not read: told apart from a damaged one (the app then asks for the search file)
        val e = assertFailsWith<IndexMismatchException> { open(patched(bytes, 8, BinaryFormat.VERSION + 1L, long = false)) }
        assertTrue("version" in e.message!!)
        val v1 = assertFailsWith<IndexMismatchException> { open(patched(bytes, 8, 1L, long = false)) } // the first layout
        assertTrue("version 1" in v1.message!!)
        assertFailsWith<IndexMismatchException> { open(patched(bytes, 24, 12345L, long = true)) } // other word lists or logic
        assertFailsWith<IndexMismatchException> { open(patched(bytes, 32, 12345L, long = true)) } // other Unicode tables
        val notPack = bytes.copyOf().also { it[0] = 'X'.code.toByte() }
        assertFailsWith<IndexFormatException> { open(notPack) }
        // a damaged version field fails the header checksum: damage, not another version
        val flipped = bytes.copyOf().also { it[8] = (it[8].toInt() xor 4).toByte() }
        val damaged = assertFailsWith<IndexFormatException> { open(flipped) }
        assertTrue(damaged !is IndexMismatchException)
    }

    /**
     * What the builder writes for the fixture. When this changes, the index builder's output changed: bump
     * [BinaryFormat.INDEX_LOGIC_VERSION] (so phones read the pack's JSON rather than a binary index written by
     * other logic) unless only the binary layout changed (then bump [BinaryFormat.VERSION]) or the word lists did (the
     * fingerprint already covers those), and update the hash.
     */
    @Test
    fun goldenFixture() {
        val sha = MessageDigest.getInstance("SHA-256").digest(write(fixtureJson)).joinToString("") { "%02x".format(it) }
        assertEquals(GOLDEN, sha, "the binary index of the fixture changed: see goldenFixture")
    }

    companion object {
        /** What the place index takes from the file besides the search index comes back as the file has it. */
        internal fun assertSameSide(text: String, pack: PackIndex) {
            class Row(val index: Int, val name: String, val kind: String, val lon: Double, val lat: Double, val rank: Int, val details: Map<*, *>?)
            val rows = ArrayList<Row>()
            var tags: Map<String, IntArray>? = null
            var loc: List<String> = emptyList()
            var version = 0
            var addresses = false
            PackJson.read(StringReader(text), object : PackJson.Sink {
                override val wantsTags: Boolean get() = rows.isEmpty()
                override fun version(v: Int) { version = v }
                override fun tags(section: Map<String, IntArray>) { tags = section }
                override fun loc(list: List<String>) { loc = list }
                override fun row(index: Int, name: TextBuffer, kind: String, lon: Double, lat: Double, rank: Int, latin: String?, details: Map<*, *>?) {
                    if (kind == "address") addresses = true
                    rows += Row(index, name.toString(), kind, lon, lat, rank, details)
                }
            })
            val tagged = tags.orEmpty().values.flatMap { it.asIterable() }.toSet()
            val kept = rows.filter { it.kind != "address" || it.details != null || it.index in tagged }
            assertEquals(kept.size, pack.rows)
            for ((r, row) in kept.withIndex()) {
                assertEquals(row.index, pack.rowIndex(r))
                assertEquals(row.name, pack.rowName(r))
                assertEquals(row.kind, pack.rowKind(r))
                assertEquals(row.lon.toRawBits(), pack.rowLon(r).toRawBits())
                assertEquals(row.lat.toRawBits(), pack.rowLat(r).toRawBits())
                assertEquals(row.rank, pack.rowRank(r))
                assertEquals(row.details, pack.rowDetails(r))
            }
            assertEquals(tags?.keys?.toList(), pack.tags()?.keys?.toList())
            for ((t, p) in tags.orEmpty()) assertContentEquals(p, pack.tags()!!.getValue(t))
            assertEquals(loc, pack.loc())
            assertEquals(version, pack.version)
            assertEquals(addresses, pack.hasAddresses)
            // details by place: the last row of the place whose details give something
            val byKey = HashMap<Long, Map<*, *>>()
            for (row in rows) if (row.details != null && row.details["p"] != null) byKey[PlaceKey.of(row.name, row.kind, row.lon, row.lat)] = row.details
            for (row in rows) {
                val key = PlaceKey.of(row.name, row.kind, row.lon, row.lat)
                assertEquals(byKey[key], pack.detailsOf(key) { d -> d.takeIf { it["p"] != null } })
            }
        }

        const val GOLDEN = "77a56edb9e84eaa3418594a0e2b47ea432649e4508d405d497c0fcb52c571120"

        /** A pack file: addresses on shared streets, places with variants in other scripts, details, tags, odd names. */
        fun synthetic(n: Int, rnd: Random): String {
            val streets = listOf(
                "Linnaeusstraat, Amsterdam", "Sector 29, Gurgaon", "1e Jan Steenstraat, Amsterdam", "Café Street, Paris",
                "Old (North) Road, Delhi", "King's Way, London", "Hauptstr., Berlin", "Amstel,  Amsterdam", "R. K. Puram, New Delhi",
            )
            val places = listOf(
                "Shiv Mandir" to "शिव मंदिर", "Moscow Cafe" to "Москва", "Hauz Khas (Yellow Line)" to null, "The Great India Place" to null,
                "Kotak Mahindra Bank" to null, "Café de Jaren" to null, "Big Bazaar" to null, "Starbucks" to null, "Apollo Pharmacy" to null,
                "12 Spice Kitchen" to null, "Nehru Place" to "नेहरू प्लेस", "Sint-Nicolaaskerk" to null, "Ω Omega" to null,
            )
            val kinds = listOf("shop", "food", "metro", "area", "landmark", "worship", "road", "amenity", "city")
            val sb = StringBuilder("""{"v":3,"tags":{"amenity=cafe":[1,5,9,40],"shop=supermarket":[2,7]},"loc":["Gurgaon 122001","Amsterdam"],"items":[""")
            for (i in 0 until n) {
                if (i > 0) sb.append(',')
                val lon = 4.8 + rnd.nextInt(3000) / 1e4 + if (rnd.nextBoolean()) 72.2 else 0.0
                val lat = 28.4 + rnd.nextInt(3000) / 1e4 + if (lon < 10) 24.0 else 0.0
                if (i % 5 != 0) {
                    val head = listOf("2", "4A", "H-34", "12-3/4", "7 bis", "B-12 (rear)", "99")[rnd.nextInt(7)]
                    val row = mutableListOf<Any?>("$head, ${streets[rnd.nextInt(streets.size)]}", "address", lon, lat, 10)
                    if (rnd.nextInt(50) == 0) row += mapOf("a" to head, "l" to 1.0)
                    json(row, sb)
                } else {
                    val (name, other) = places[rnd.nextInt(places.size)]
                    val kind = kinds[rnd.nextInt(kinds.size)]
                    val rank = rnd.nextInt(10, 95)
                    val row = mutableListOf<Any?>(if (rnd.nextInt(30) == 0) " " else "$name ${i % 97}", kind, lon, lat, rank)
                    if (rnd.nextInt(4) == 0) row += mapOf("p" to "+91 ${rnd.nextInt(1000)}", "h" to "Mo-Su 09:00-21:00", "c" to "north_indian;cafe")
                    json(row, sb)
                    if (other != null) {
                        sb.append(',')
                        json(listOf(other, kind, lon, lat, rank, name), sb)
                    }
                }
            }
            return sb.append("]}").toString()
        }

        private fun json(v: Any?, sb: StringBuilder) {
            when (v) {
                null -> sb.append("null")
                is String -> {
                    sb.append('"')
                    for (c in v) when (c) {
                        '"' -> sb.append("\\\"")
                        '\\' -> sb.append("\\\\")
                        else -> sb.append(c)
                    }
                    sb.append('"')
                }
                is Number, is Boolean -> sb.append(v)
                is List<*> -> {
                    sb.append('[')
                    v.forEachIndexed { i, x -> if (i > 0) sb.append(','); json(x, sb) }
                    sb.append(']')
                }
                is Map<*, *> -> {
                    sb.append('{')
                    var first = true
                    for ((k, x) in v) {
                        if (!first) sb.append(',')
                        first = false
                        json(k as String, sb)
                        sb.append(':')
                        json(x, sb)
                    }
                    sb.append('}')
                }
                else -> error("not JSON: $v")
            }
        }
    }
}
