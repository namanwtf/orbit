package org.orbitmaps.app.packs

import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import java.security.MessageDigest
import kotlin.random.Random

/**
 * [PmTilesDelta.apply] of the `.pmd` format: hand-built byte vectors prove it rebuilds the exact
 * expected bytes and SHA-256 for pure-COPY, pure-LITERAL, mixed and big-varint deltas, and that every
 * failure mode (bad magic, base mismatch, truncation, unknown op, trailing bytes, COPY past the end of
 * OLD, a rebuilt-SHA mismatch, an over-cap output) throws and leaves no output file. A separate test
 * reads a delta the repo's Python tool produced ([gen_delta_fixture.py]) and checks the Kotlin apply
 * reproduces NEW byte for byte — byte-exact Python↔Kotlin format compatibility.
 */
class PmTilesDeltaTest {
    private lateinit var dir: File
    private var counter = 0

    private val magic = byteArrayOf(0x4F, 0x50, 0x4D, 0x44, 0x01)

    @Before
    fun setUp() {
        dir = Files.createTempDirectory("pmd").toFile()
    }

    @After
    fun tearDown() {
        dir.deleteRecursively()
    }

    private fun sha(b: ByteArray): ByteArray = MessageDigest.getInstance("SHA-256").digest(b)
    private fun shaHex(b: ByteArray): String = sha(b).joinToString("") { "%02x".format(it) }

    /** Unsigned LEB128, as the format and [slim_tiles.put_varint] write it. */
    private fun varint(value: Long): ByteArray {
        val out = ByteArrayOutputStream()
        var v = value
        while (true) {
            val b = (v and 0x7F).toInt()
            v = v ushr 7
            if (v != 0L) out.write(b or 0x80) else { out.write(b); break }
        }
        return out.toByteArray()
    }

    private sealed class Op
    private class Copy(val off: Long, val len: Long) : Op()
    private class Lit(val bytes: ByteArray) : Op()

    /** NEW = blobs ++ each op's bytes in order (COPY takes from [old], LITERAL carries its own). */
    private fun expected(old: ByteArray, blobs: List<ByteArray>, ops: List<Op>): ByteArray {
        val out = ByteArrayOutputStream()
        blobs.forEach(out::write)
        for (op in ops) when (op) {
            is Copy -> out.write(old.copyOfRange(op.off.toInt(), (op.off + op.len).toInt()))
            is Lit -> out.write(op.bytes)
        }
        return out.toByteArray()
    }

    /** A well-formed delta for [old]; override [m]/[oldSha]/[newSha] to tamper a single field. */
    private fun build(
        old: ByteArray,
        blobs: List<ByteArray>,
        ops: List<Op>,
        m: ByteArray = magic,
        oldSha: ByteArray? = null,
        newSha: ByteArray? = null,
    ): ByteArray {
        val ns = newSha ?: sha(expected(old, blobs, ops))
        val out = ByteArrayOutputStream()
        out.write(m)
        out.write(oldSha ?: sha(old))
        out.write(ns)
        for (b in blobs) { out.write(varint(b.size.toLong())); out.write(b) }
        out.write(varint(ops.size.toLong()))
        for (op in ops) when (op) {
            is Copy -> { out.write(varint(0)); out.write(varint(op.off)); out.write(varint(op.len)) }
            is Lit -> { out.write(varint(1)); out.write(varint(op.bytes.size.toLong())); out.write(op.bytes) }
        }
        return out.toByteArray()
    }

    private fun files(old: ByteArray, delta: ByteArray): Triple<File, File, File> {
        val n = counter++
        val o = File(dir, "old-$n").apply { writeBytes(old) }
        val d = File(dir, "delta-$n.pmd").apply { writeBytes(delta) }
        return Triple(o, d, File(dir, "out-$n"))
    }

    /** apply succeeds: returns NEW's bytes and checks the sha, the rebuilt bytes and that no ".part" is left. */
    private fun applyOk(old: ByteArray, delta: ByteArray, expectNew: ByteArray, max: Long = expectNew.size.toLong()): ByteArray {
        val (o, d, out) = files(old, delta)
        val sha = PmTilesDelta.apply(o, d, out, max)
        assertEquals("rebuilt sha", shaHex(expectNew), sha)
        assertArrayEquals("rebuilt bytes", expectNew, out.readBytes())
        assertFalse("no .part left", File(out.parentFile, out.name + ".part").exists())
        return out.readBytes()
    }

    /** apply rejects: throws [PackIntegrityException] and leaves no output file and no ".part". */
    private fun applyRejects(old: ByteArray, delta: ByteArray, max: Long = 1L shl 30) {
        val (o, d, out) = files(old, delta)
        try {
            PmTilesDelta.apply(o, d, out, max)
            fail("expected a PackIntegrityException")
        } catch (_: PackIntegrityException) {
        }
        assertFalse("no output file", out.exists())
        assertFalse("no .part left", File(out.parentFile, out.name + ".part").exists())
    }

    @Test
    fun pureCopyRebuildsFromOld() {
        val old = Random(1).nextBytes(500)
        val blobs = listOf("HEADER".toByteArray(), "ROOT".toByteArray(), ByteArray(0), "LEAVES".toByteArray())
        val ops = listOf(Copy(0, 200), Copy(300, 200)) // skip the middle 100 bytes of OLD
        val exp = expected(old, blobs, ops)
        applyOk(old, build(old, blobs, ops), exp)
    }

    @Test
    fun pureLiteralCarriesItsOwnBytes() {
        val old = Random(2).nextBytes(64)
        val blobs = listOf(ByteArray(0), ByteArray(0), ByteArray(0), ByteArray(0))
        val payload = "the new map body, carried verbatim".toByteArray()
        val ops = listOf(Lit(payload))
        applyOk(old, build(old, blobs, ops), expected(old, blobs, ops))
    }

    @Test
    fun mixedMultiOpRebuildsExactly() {
        val old = Random(3).nextBytes(1000)
        val blobs = listOf("H".toByteArray(), "RR".toByteArray(), "META".toByteArray(), "LL".toByteArray())
        val ops = listOf(
            Copy(0, 100),
            Lit("inserted".toByteArray()),
            Copy(500, 123),
            Lit("more".toByteArray()),
            Copy(900, 100),
        )
        applyOk(old, build(old, blobs, ops), expected(old, blobs, ops))
    }

    @Test
    fun largeOffsetsAndLengthsUseMultiByteVarints() {
        // OLD big enough that offsets and lengths cross the 1- and 2-byte varint boundaries (128, 16384).
        val old = Random(4).nextBytes(40_000)
        val blobs = listOf(Random(5).nextBytes(20_000), ByteArray(0), ByteArray(0), ByteArray(0))
        val ops = listOf(Copy(16_384, 16_384), Copy(130, 300), Lit(Random(6).nextBytes(500)))
        // Sanity: these really do encode as multi-byte varints.
        assertEquals(3, varint(16_384).size)
        assertEquals(2, varint(300).size)
        applyOk(old, build(old, blobs, ops), expected(old, blobs, ops))
    }

    @Test
    fun badMagicIsRejected() {
        val old = Random(7).nextBytes(100)
        applyRejects(old, build(old, listOf(ByteArray(0), ByteArray(0), ByteArray(0), ByteArray(0)), listOf(Copy(0, 50)), m = byteArrayOf(0x4F, 0x50, 0x4D, 0x44, 0x02)))
    }

    @Test
    fun aBaseMismatchIsRejected() {
        val old = Random(8).nextBytes(100)
        val blobs = listOf(ByteArray(0), ByteArray(0), ByteArray(0), ByteArray(0))
        val ops = listOf(Lit("x".toByteArray()))
        // The delta names a different OLD than the one we apply it to.
        applyRejects(old, build(old, blobs, ops, oldSha = sha(Random(9).nextBytes(100))))
        // And applying a delta built for another OLD against this OLD is likewise refused.
        val other = Random(10).nextBytes(100)
        applyRejects(old, build(other, blobs, listOf(Lit("x".toByteArray()))))
    }

    @Test
    fun truncatedMidOpIsRejected() {
        val old = Random(11).nextBytes(200)
        val blobs = listOf("H".toByteArray(), ByteArray(0), ByteArray(0), ByteArray(0))
        val full = build(old, blobs, listOf(Copy(0, 100), Lit(Random(12).nextBytes(80))))
        // Cut the delta inside the trailing literal body.
        applyRejects(old, full.copyOfRange(0, full.size - 40))
    }

    @Test
    fun anUnknownOpTagIsRejected() {
        val old = Random(13).nextBytes(100)
        val out = ByteArrayOutputStream()
        out.write(magic)
        out.write(sha(old))
        out.write(sha(ByteArray(0)))
        repeat(4) { out.write(varint(0)) } // four empty blobs
        out.write(varint(1)) // one op
        out.write(varint(2)) // op tag 2: not COPY or LITERAL
        out.write(varint(0))
        applyRejects(old, out.toByteArray())
    }

    @Test
    fun trailingBytesAfterTheLastOpAreRejected() {
        val old = Random(14).nextBytes(100)
        val blobs = listOf(ByteArray(0), ByteArray(0), ByteArray(0), ByteArray(0))
        applyRejects(old, build(old, blobs, listOf(Copy(0, 50))) + byteArrayOf(0))
    }

    @Test
    fun copyPastTheEndOfOldIsRejected() {
        val old = Random(15).nextBytes(100)
        val out = ByteArrayOutputStream()
        out.write(magic)
        out.write(sha(old))
        out.write(sha(ByteArray(0)))
        repeat(4) { out.write(varint(0)) }
        out.write(varint(1))
        out.write(varint(0)) // COPY
        out.write(varint(50)) // off
        out.write(varint(100)) // len: 50 + 100 > 100
        applyRejects(old, out.toByteArray())
    }

    @Test
    fun aRebuiltShaMismatchIsRejected() {
        val old = Random(16).nextBytes(300)
        val blobs = listOf("H".toByteArray(), ByteArray(0), ByteArray(0), ByteArray(0))
        val ops = listOf(Copy(0, 100), Lit("tail".toByteArray()))
        // A delta whose recorded NEW sha does not match what it actually rebuilds to.
        applyRejects(old, build(old, blobs, ops, newSha = sha("something else".toByteArray())))
    }

    @Test
    fun outputBeyondTheCapIsRejected() {
        val old = Random(17).nextBytes(500)
        val blobs = listOf(ByteArray(0), ByteArray(0), ByteArray(0), ByteArray(0))
        val ops = listOf(Copy(0, 400), Lit(Random(18).nextBytes(100))) // 500 bytes out
        val exp = expected(old, blobs, ops)
        applyOk(old, build(old, blobs, ops), exp, max = exp.size.toLong()) // exactly the cap is fine
        applyRejects(old, build(old, blobs, ops), max = exp.size.toLong() - 1) // one under: refused, no output
    }

    /** Hex-text resource ([gen_delta_fixture.py] writes these), whitespace stripped, to raw bytes. */
    private fun hexResource(name: String): ByteArray {
        val hex = javaClass.getResource("/packs-delta/$name")!!.readText().filter { !it.isWhitespace() }
        return ByteArray(hex.length / 2) { ((hex[it * 2].digitToInt(16) shl 4) or hex[it * 2 + 1].digitToInt(16)).toByte() }
    }

    @Test
    fun rebuildsTheRealToolDeltaByteForByte() {
        // old.hex / delta.hex / new.hex come from the repo's own pmtiles_delta.py diff (gen_delta_fixture.py):
        // a real OLD->NEW delta, so this is the byte-exact Python<->Kotlin format-compatibility check.
        val old = hexResource("old.hex")
        val delta = hexResource("delta.hex")
        val new = hexResource("new.hex")
        assertTrue("fixture delta smaller than the new map", delta.size < new.size)
        applyOk(old, delta, new)
    }
}
