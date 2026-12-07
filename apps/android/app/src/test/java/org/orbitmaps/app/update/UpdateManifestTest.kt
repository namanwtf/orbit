package org.orbitmaps.app.update

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdateManifestTest {
    private val sha = "a".repeat(64)
    private val base = "https://github.com/namanwtf/orbit/releases/download/android-test-latest/"

    private fun apk(abi: String, bytes: Long = 40_123_456, sha256: String = sha) =
        """"$abi":{"name":"orbit-$abi.apk","url":"${base}orbit-$abi.apk","bytes":$bytes,"sha256":"$sha256"}"""

    /** What CI writes (infra/scripts/update_manifest.py), with every ABI. */
    private val full = """
        {"v":1,"channel":"beta","versionCode":457,"versionName":"0.1.0-1a2b3c4-test-signed","commit":"1a2b3c4",
         "published":"2026-11-29T10:00:00Z","notes":"Test builds update themselves.",
         "apks":{${apk("arm64-v8a")},${apk("armeabi-v7a", 35_000_000)},${apk("x86_64", 41_000_000)}}}
    """.trimIndent()

    @Test
    fun parsesWhatCiWrites() {
        val m = UpdateManifest.parse(full)
        assertEquals(457, m.versionCode)
        assertEquals("0.1.0-1a2b3c4-test-signed", m.versionName)
        assertEquals("beta", m.channel)
        assertEquals("1a2b3c4", m.commit)
        assertEquals("2026-11-29T10:00:00Z", m.published)
        assertEquals("Test builds update themselves.", m.notes)
        assertEquals(setOf("arm64-v8a", "armeabi-v7a", "x86_64"), m.apks.keys)
        val arm = m.apks.getValue("arm64-v8a")
        assertEquals("orbit-arm64-v8a.apk", arm.name)
        assertEquals("${base}orbit-arm64-v8a.apk", arm.url)
        assertEquals(40_123_456L, arm.bytes)
        assertEquals(sha, arm.sha256)
    }

    @Test
    fun unknownFieldsAreIgnored() {
        val m = UpdateManifest.parse(
            """{"v":1,"versionCode":3,"future":{"x":[1,2]},"signature":"zzz","minSdk":26,
               "apks":{"arm64-v8a":{"name":"orbit-arm64-v8a.apk","url":"${base}orbit-arm64-v8a.apk","bytes":10,"sha256":"$sha","delta":true}}}""",
        )
        assertEquals(3, m.versionCode)
        assertEquals(10L, m.apks.getValue("arm64-v8a").bytes)
        // Missing optional fields get plain defaults.
        assertEquals("build 3", m.versionName)
        assertEquals("", m.notes)
    }

    @Test
    fun aMissingAbiMeansNoApkForThatPhone() {
        val m = UpdateManifest.parse("""{"v":1,"versionCode":9,"apks":{${apk("arm64-v8a")}}}""")
        assertNull(m.apkFor(listOf("armeabi-v7a", "armeabi")))
        assertNull(UpdateManifest.parse("""{"v":1,"versionCode":9}""").apkFor(listOf("arm64-v8a")))
        assertEquals("arm64-v8a", m.apkFor(listOf("arm64-v8a", "armeabi-v7a"))!!.first)
    }

    @Test
    fun badEntriesAreLeftOutAndTheOthersKept() {
        val m = UpdateManifest.parse(
            """{"v":1,"versionCode":9,"apks":{
                ${apk("arm64-v8a", sha256 = "not-a-sha")},
                ${apk("armeabi-v7a", sha256 = "b".repeat(63))},
                ${apk("x86", bytes = 0)},
                "riscv64":{"name":"orbit.apk","url":"ftp://example.org/orbit.apk","bytes":5,"sha256":"$sha"},
                "mips":{"name":"../evil.apk","url":"${base}evil.apk","bytes":5,"sha256":"$sha"},
                "x86_64":{"name":"orbit-x86_64.apk","url":"${base}orbit-x86_64.apk","bytes":5,"sha256":"${"C".repeat(64)}"}}}""",
        )
        assertEquals(setOf("x86_64"), m.apks.keys)
        // Upper-case hex is accepted and compared in lower case.
        assertEquals("c".repeat(64), m.apks.getValue("x86_64").sha256)
    }

    @Test
    fun aFileOrbitCannotReadIsRefused() {
        assertThrows(UpdateFormatException::class.java) { UpdateManifest.parse("<html>not found</html>") }
        assertThrows(UpdateFormatException::class.java) { UpdateManifest.parse("""{"v":2,"versionCode":9}""") }
        assertThrows(UpdateFormatException::class.java) { UpdateManifest.parse("""{"versionCode":9}""") }
        assertThrows(UpdateFormatException::class.java) { UpdateManifest.parse("""{"v":1,"versionCode":"9"}""") }
        assertThrows(UpdateFormatException::class.java) { UpdateManifest.parse("""{"v":1,"versionCode":0}""") }
        assertThrows(UpdateFormatException::class.java) { UpdateManifest.parse("""{"v":1,"versionCode":3000000000}""") }
        assertThrows(UpdateFormatException::class.java) { UpdateManifest.parse("""{"v":1}""") }
    }

    @Test
    fun abiSelectionFollowsThePhonesOrder() {
        val m = UpdateManifest.parse(full)
        // Build.SUPPORTED_ABIS lists the preferred ABI first.
        assertEquals("arm64-v8a", m.apkFor(listOf("arm64-v8a", "armeabi-v7a", "armeabi"))!!.first)
        // A 32-bit phone.
        assertEquals("armeabi-v7a", m.apkFor(listOf("armeabi-v7a", "armeabi"))!!.first)
        // The emulator (x86_64 with arm translation listed after it).
        assertEquals("x86_64", m.apkFor(listOf("x86_64", "x86", "arm64-v8a"))!!.first)
        // First match in the phone's list, not in the file's.
        assertEquals("armeabi-v7a", m.apkFor(listOf("x86", "armeabi-v7a", "arm64-v8a"))!!.first)
        assertNull(m.apkFor(emptyList()))
    }

    @Test
    fun notesAreCapped() {
        val m = UpdateManifest.parse("""{"v":1,"versionCode":2,"notes":"${"x".repeat(5000)}"}""")
        assertEquals(UpdateManifest.MAX_NOTES, m.notes.length)
    }

    @Test
    fun storedCopyReadsBackTheSame() {
        val m = UpdateManifest.parse(full)
        assertEquals(m, UpdateManifest.parse(m.toJson()))
        assertTrue(m.toJson().contains("\"v\":1"))
    }

    @Test
    fun readsAndKeepsThePackage() {
        val withPkg = full.replace("\"versionCode\":457,", "\"versionCode\":457,\"package\":\"org.orbitmaps.app.beta\",")
        val m = UpdateManifest.parse(withPkg)
        assertEquals("org.orbitmaps.app.beta", m.packageName)
        assertEquals("org.orbitmaps.app.beta", UpdateManifest.parse(m.toJson()).packageName)
        assertNull(UpdateManifest.parse(full).packageName)
        assertNull(UpdateManifest.parse(withPkg.replace("org.orbitmaps.app.beta", "not a package")).packageName)
    }

    @Test
    fun readsAndKeepsTheSigner() {
        val cert = "0123456789ABCDEF".repeat(4)
        val withSigner = full.replace("\"versionCode\":457,", "\"versionCode\":457,\"signer\":\"$cert\",")
        val m = UpdateManifest.parse(withSigner)
        assertEquals(cert.lowercase(), m.signer)
        assertEquals(cert.lowercase(), UpdateManifest.parse(m.toJson()).signer)
        // An older file without one, or a value that is not a SHA-256: no signer (today's behaviour).
        assertNull(UpdateManifest.parse(full).signer)
        assertNull(UpdateManifest.parse(withSigner.replace(cert, "abc")).signer)
        // The colon form apksigner can also print.
        assertEquals(cert.lowercase(), UpdateManifest.signer(cert.chunked(2).joinToString(":")))
    }
}
