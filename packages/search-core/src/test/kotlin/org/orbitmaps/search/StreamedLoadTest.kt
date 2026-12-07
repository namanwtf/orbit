package org.orbitmaps.search

import java.lang.reflect.Modifier
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * Reading an index without a String per row gives exactly the index the
 * general code builds: addresses added from the reader's buffer, names
 * written as UTF-8 in place, columns grown in chunks, strings read into a
 * reused buffer or skipped unread.
 */
class StreamedLoadTest {
    private val random = Random(11)

    private val streets = listOf(
        "Linnaeusstraat, Amsterdam", "Sector 29, Gurgaon", "A B Street, Noida", "1e Jan Steenstraat, Amsterdam",
        "Café Street, Paris", "Old (North) Road, Delhi", "King's Way, London", "Weg 12, Zaandam", "-, Nowhere",
        "R. K. Puram, New Delhi", "Main Rd / Station Rd, Pune", "Amstel,  Amsterdam", "x", "Hauptstr., Berlin",
    )
    private val heads = listOf("2", "4A", "12-3/4", "H-34", "a b", "", " ", "7 bis", "1, 2", "B-12 (rear)", "O'Hara 3", "Ж 5", "99")

    /** Rows of a pack: mostly addresses (some not plain: brackets, accents, a Latin form), some places. */
    private fun rows(n: Int): List<List<Any?>> = List(n) { i ->
        val kind = if (i % 9 == 0) listOf("shop", "road", "metro", "area")[i % 4] else "address"
        val head = heads[random.nextInt(heads.size)]
        val street = streets[random.nextInt(streets.size)]
        val name = when (random.nextInt(12)) {
            0 -> street
            1 -> "$head,"
            2 -> ", $street"
            3 -> "$head, "
            else -> "$head, $street"
        }
        val rank = if (random.nextInt(5) == 0) random.nextInt(40, 90) else 10
        val latin = if (random.nextInt(40) == 0) "Latin Form $i" else if (random.nextInt(40) == 0) " " else null
        listOf(name, kind, 4.8 + random.nextInt(1000) / 1e4, 52.3 + random.nextInt(1000) / 1e4, rank, latin)
    }

    private fun json(rows: List<List<Any?>>): String = rows.joinToString(",", "{\"v\":3,\"region\":\"test\",\"items\":[", "]}") { r ->
        val cols = r.filterIndexed { i, v -> i < 5 || v != null }.map { v ->
            if (v is String) "\"" + v.replace("\\", "\\\\").replace("\"", "\\\"") + "\"" else v.toString()
        }
        cols.joinToString(",", "[", "]")
    }

    @Test
    fun addressesFromTheBufferIndexAsTheGeneralPathDoes() {
        val rows = rows(3_000)
        val fast = SearchIndex.Builder().addJson(json(rows)).build()
        val general = SearchIndex.Builder().also { it.plainAddresses = false }.addJson(json(rows)).build()
        assertEquals(internals(general), internals(fast))
        val queries = listOf("2 linnaeus", "sector 29", "ab street", "h 34", "cafe", "old road", "kings way", "rk puram", "hauptstrasse", "latin form 3")
        for (q in queries) for (i in 1..q.length) {
            val p = q.substring(0, i)
            assertEquals(general.search(p, LngLat(4.85, 52.35), 20), fast.search(p, LngLat(4.85, 52.35), 20), "\"$p\"")
            assertEquals(general.search(p, null, 20), fast.search(p, null, 20), "\"$p\"")
        }
    }

    @Test
    fun addingFromABufferAStringOrAnyTextIsTheSame() {
        val rows = rows(1_000)
        fun build(text: (String) -> CharSequence): SearchIndex {
            val b = SearchIndex.Builder()
            for (r in rows) b.add(text(r[0] as String), r[1] as String, r[2] as Double, r[3] as Double, r[4] as Int, r[5] as String?)
            return b.build()
        }
        val fromStrings = internals(build { it })
        assertEquals(fromStrings, internals(build { StringBuilder(it) }))
        val buffer = TextBuffer()
        assertEquals(fromStrings, internals(build { s -> JsonReader("\"$s\"".replace("\\", "\\\\").reader()).also { it.nextString(buffer) }; buffer }))
    }

    @Test
    fun namesAreStoredAsUtf8LikeStringBytes() {
        val names = listOf("Café, Rue", "日本橋, 東京", "🍔 Burger, Main St", "lone \uD800 high, x", "lone \uDC00 low", "end \uD800", "ok")
        val b = EntryTable.Builder()
        for (n in names) b.add(n, -1, TextNormalizer.normalize(n), false, "shop", 1.0, 2.0, 3, null, null)
        val table = b.build()
        for ((e, n) in names.withIndex()) {
            assertEquals(String(n.toByteArray(Charsets.UTF_8), Charsets.UTF_8), table.name(e), "name of \"$n\"")
            assertEquals(TextNormalizer.normalize(n), table.normString(e))
        }
    }

    @Test
    fun chunkedColumnsGiveTheirValuesBack() {
        val ints = IntChunks()
        val bytes = ByteChunks()
        val shorts = ShortChunks()
        val n = 100_000
        for (i in 0 until n step 3) {
            ints[i] = i * 7
            bytes[i] = i.toByte()
            shorts[i] = (i * 3).toShort()
        }
        assertEquals(7 * 3, ints[3])
        assertEquals(0, ints[4])
        assertEquals(0, ints[10_000_000])
        val a = ints.toArray(n + 5)
        val b = bytes.toArray(n)
        val s = shorts.toArray(n)
        for (i in 0 until n) {
            val set = i % 3 == 0
            assertEquals(if (set) i * 7 else 0, a[i])
            assertEquals(if (set) i.toByte() else 0, b[i])
            assertEquals(if (set) (i * 3).toShort() else 0, s[i])
        }
        assertEquals(0, a[n + 4])
        assertEquals(0, ints.toArray(3).sum()) // emptied
        val list = IntChunks()
        repeat(20_000) { list.add(it) }
        assertEquals(20_000, list.size)
        assertEquals((0 until 20_000).toList(), list.toArray(list.size).toList())
    }

    @Test
    fun stringsReadIntoABufferOrSkippedLeaveTheReaderInStep() {
        // enough rows that strings straddle the reader's 16 KB buffer many times
        val values = List(20_000) { i ->
            when (i % 4) {
                0 -> "plain $i"
                1 -> "esc\\\"aped \\u00e9\\n $i"
                2 -> "x".repeat(i % 300)
                else -> ""
            }
        }
        val text = values.joinToString(",", "[", "]") { "[\"$it\",{\"skip\":\"$it\",\"n\":[1,\"a\\\"\"]},\"address\"]" }
        val expected = JsonReader(text.reader())
        val actual = JsonReader(text.reader())
        val buffer = TextBuffer()
        var kind = "address"
        expected.beginArray()
        actual.beginArray()
        while (expected.hasNext()) {
            assertTrue(actual.hasNext())
            expected.beginArray()
            actual.beginArray()
            val s = expected.nextString()
            actual.nextString(buffer)
            assertEquals(s, buffer.toString())
            assertTrue(buffer.contentEquals(s))
            expected.nextValue()
            actual.skipValue()
            assertEquals(expected.nextString(), "address")
            val k = actual.nextString(kind)
            assertSame(kind, k)
            kind = k
            expected.endArray()
            actual.endArray()
        }
        expected.endArray()
        actual.endArray()
        assertEquals("other", JsonReader("\"other\"".reader()).nextString("address"))
    }

    /** Every field of the index and of its entry table but the search scratch, as comparable values. */
    private fun internals(index: SearchIndex): List<Pair<String, Any?>> {
        val out = ArrayList<Pair<String, Any?>>()
        fun collect(o: Any, prefix: String) {
            for (f in o.javaClass.declaredFields) {
                if (Modifier.isStatic(f.modifiers) || f.name in SCRATCH) continue
                f.isAccessible = true
                val v = f.get(o)
                when {
                    v is EntryTable -> collect(v, "entries.")
                    v is Transliterator -> {}
                    v != null && v.javaClass.isArray -> out += prefix + f.name to java.util.Arrays.deepToString(arrayOf(v))
                    v is Number || v is String || v is Boolean || v == null -> out += prefix + f.name to v
                }
            }
        }
        collect(index, "")
        return out
    }

    private companion object {
        val SCRATCH = setOf(
            "fuzzy", "stamp", "mask", "sum", "tokenBest", "touched", "touchedCount", "generation", "wordStamp",
            "wordQLast", "wordQInner", "wordGeneration", "categoryBits", "stampedMembers", "categoryMembers", "cache",
        )
    }
}
