package org.orbitmaps.transit

import org.orbitmaps.transit.internal.VarintReader
import java.io.ByteArrayOutputStream
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
import kotlin.test.fail

/**
 * Corrupt packs (with valid CRCs, so the parser itself meets the bad bytes) are refused with a
 * [PackFormatException], never a runtime exception or an allocation sized by a corrupt count.
 */
class CorruptPackTest {
    private fun varints(vararg values: Long): ByteArray {
        val out = ByteArrayOutputStream()
        for (value in values) {
            var v = value
            while (v >= 0x80) {
                out.write(((v and 0x7F) or 0x80).toInt())
                v = v ushr 7
            }
            out.write(v.toInt())
        }
        return out.toByteArray()
    }

    private fun withSection(tag: String, raw: ByteArray): ByteArray =
        PackBytes.container(PackBytes.sections().also { it[tag] = raw })

    @Test
    fun `skip refuses a length that would overflow the position`() {
        val r = VarintReader(ByteArray(10), 5)
        assertFailsWith<PackFormatException> { r.skip(Int.MAX_VALUE) }
        assertFailsWith<PackFormatException> { r.skip(Int.MAX_VALUE - 2) }
        assertFailsWith<PackFormatException> { r.skip(-1) }
        assertEquals(5, r.skip(5))
        assertFailsWith<PackFormatException> { r.skip(1) }
    }

    @Test
    fun `a count larger than its section is refused before anything is sized from it`() {
        assertFailsWith<PackFormatException> { VarintReader(varints(Int.MAX_VALUE.toLong(), 1, 2)).count() }
        assertEquals(2, VarintReader(varints(2, 0, 0)).count())
        assertFailsWith<PackFormatException> { VarintReader(varints(2, 0, 0)).count(9) }
        // Stops, routes, strings, agencies: a 6-byte section asking for 2^31 - 1 items.
        for (tag in listOf("STOP", "ROUT", "STRS", "AGCY", "PATT")) {
            assertFailsWith<PackFormatException>(tag) { TransitPack.read(withSection(tag, varints(Int.MAX_VALUE.toLong(), 0))) }
        }
    }

    @Test
    fun `a calendar whose size overflows is refused at read, not during routing`() {
        val cal = PackBytes.sections().getValue("CAL ")
        val baseDay = VarintReader(cal).uLong()
        // 2^27 bytes per service × 32 services = 2^32 bytes: 0 once wrapped to an Int.
        assertFailsWith<PackFormatException> { TransitPack.read(withSection("CAL ", varints(baseDay, 1L shl 30, 32))) }
        // (numDays + 7) overflowing on its own.
        assertFailsWith<PackFormatException> { TransitPack.read(withSection("CAL ", varints(baseDay, Int.MAX_VALUE.toLong(), 8))) }
        // A first service day no calendar has.
        assertFailsWith<PackFormatException> { TransitPack.read(withSection("CAL ", varints(Long.MAX_VALUE / 2, 7, 0))) }
    }

    @Test
    fun `an agency naming a string that does not exist is a format error`() {
        assertFailsWith<PackFormatException> { TransitPack.read(withSection("AGCY", varints(1, 999_999, 0, 0, 0))) }
    }

    @Test
    fun `truncated and garbled sections only ever give format errors`() {
        val sections = PackBytes.sections()
        val rnd = Random(7)
        var refused = 0
        repeat(400) { n ->
            val tag = sections.keys.elementAt(rnd.nextInt(sections.size))
            val raw = sections.getValue(tag)
            val bad = when (n % 4) {
                0 -> raw.copyOf(rnd.nextInt(raw.size + 1))
                1 -> raw.copyOf().also { b -> if (b.isNotEmpty()) repeat(1 + rnd.nextInt(8)) { b[rnd.nextInt(b.size)] = rnd.nextInt(256).toByte() } }
                2 -> rnd.nextBytes(rnd.nextInt(64))
                else -> raw.copyOf().also { b -> if (b.size > 5) varints(rnd.nextLong(0, Int.MAX_VALUE.toLong())).copyInto(b, rnd.nextInt(b.size - 5)) }
            }
            val pack = try {
                TransitPack.read(PackBytes.container(sections.toMutableMap().also { it[tag] = bad }))
            } catch (e: PackFormatException) {
                refused++
                return@repeat
            } catch (e: Throwable) {
                fail("$tag case $n: ${e.javaClass.simpleName} ${e.message}")
            }
            // Read anyway (a change the format allows): what it holds can be shown.
            try {
                for (i in 0 until pack.stopCount) pack.stop(i)
                for (i in 0 until pack.routeCount) pack.route(i)
                assertTrue(!pack.lastServiceDay.isBefore(pack.firstServiceDay.minusDays(1)))
            } catch (e: Throwable) {
                fail("$tag case $n read but failed later: ${e.javaClass.simpleName} ${e.message}")
            }
        }
        assertTrue(refused > 100, "only $refused of 400 refused")
    }

    @Test
    fun `a cut file is a format error`() {
        val bytes = PackBytes.fixture
        val rnd = Random(3)
        repeat(100) {
            val cut = bytes.copyOf(rnd.nextInt(bytes.size))
            try {
                TransitPack.read(cut)
            } catch (e: PackFormatException) {
            } catch (e: Throwable) {
                fail("cut at ${cut.size}: ${e.javaClass.simpleName} ${e.message}")
            }
        }
    }
}
