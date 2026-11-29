package org.orbitmaps.app.update

import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.orbitmaps.app.OnlineTestServer
import org.orbitmaps.app.packs.TinyHttpServer
import org.orbitmaps.app.settings.OnlineAccess
import java.security.MessageDigest
import kotlin.random.Random

class UpdateClientTest {
    @get:Rule val tmp = TemporaryFolder()

    private val http = OkHttpClient()
    private val client = UpdateClient(http)

    private fun sha256(b: ByteArray) = MessageDigest.getInstance("SHA-256").digest(b).joinToString("") { "%02x".format(it) }

    @Test
    fun theCheckIsAPlainGetWithTheNeutralUserAgentOnly() = runBlocking {
        OnlineTestServer(body = """{"v":1,"versionCode":458,"versionName":"0.1.0-abcdef1-test-signed","apks":{}}""").use { server ->
            val m = client.fetchManifest("${server.baseUrl}/releases/download/android-test-latest/update.json")
            assertEquals(458, m.versionCode)
            val r = server.requests.single()
            assertEquals("GET", r.method)
            // The URL as configured: no query, nothing appended.
            assertEquals("/releases/download/android-test-latest/update.json", r.target)
            assertEquals("Orbit (+https://github.com/namanwtf/orbit)", r.headers["user-agent"])
            assertEquals(OnlineAccess.NEUTRAL_USER_AGENT, r.headers["user-agent"])
            assertEquals("", r.body)
            // Nothing that names this phone or this build: no version, no cookie, no id header.
            val sent = r.headers.filterKeys { it != "host" }.entries.joinToString("\n") { "${it.key}: ${it.value}" }
            assertFalse(sent, Regex("[0-9]+\\.[0-9]+\\.[0-9]+").containsMatchIn(sent))
            assertEquals(setOf("host", "connection", "accept-encoding", "user-agent"), r.headers.keys)
        }
    }

    @Test
    fun checkErrorsAreReported() = runBlocking {
        OnlineTestServer(status = 404, body = "Not Found").use { server ->
            try {
                client.fetchManifest("${server.baseUrl}/update.json")
                fail("expected HTTP 404")
            } catch (e: UpdateHttpException) {
                assertEquals(404, e.code)
            }
        }
        OnlineTestServer(body = "<html>").use { server ->
            try {
                client.fetchManifest("${server.baseUrl}/update.json")
                fail("expected a format error")
            } catch (_: UpdateFormatException) {
            }
        }
        try {
            client.fetchManifest("not a url")
            fail("expected an error")
        } catch (_: java.io.IOException) {
        }
    }

    @Test
    fun downloadChecksSizeAndSha256AndReportsProgress() = runBlocking {
        val bytes = Random(7).nextBytes(300_000)
        TinyHttpServer(mutableMapOf("orbit-arm64-v8a.apk" to bytes)).use { server ->
            val apk = ApkEntry("orbit-arm64-v8a.apk", server.baseUrl + "orbit-arm64-v8a.apk", bytes.size.toLong(), sha256(bytes))
            val target = tmp.root.resolve("updates/orbit-458-arm64-v8a.apk")
            var last = 0L
            val file = client.download(apk, target) { done, total ->
                assertTrue(done >= last)
                assertEquals(bytes.size.toLong(), total)
                last = done
            }
            assertEquals(target, file)
            assertArrayEquals(bytes, file.readBytes())
            assertEquals(bytes.size.toLong(), last)
            assertFalse(tmp.root.resolve("updates/orbit-458-arm64-v8a.apk.part").exists())
            // Already there and checked: no second request.
            val before = server.requests.size
            client.download(apk, target) { _, _ -> }
            assertEquals(before, server.requests.size)
        }
    }

    @Test
    fun anInterruptedDownloadResumesWithARangeRequest() = runBlocking {
        val bytes = Random(8).nextBytes(500_000)
        TinyHttpServer(mutableMapOf("a.apk" to bytes)).use { server ->
            val apk = ApkEntry("a.apk", server.baseUrl + "a.apk", bytes.size.toLong(), sha256(bytes))
            val target = tmp.root.resolve("a.apk")
            server.truncate = "a.apk" to 200_000
            server.truncateTimes.set(1)
            try {
                client.download(apk, target) { _, _ -> }
                fail("expected the cut connection to fail")
            } catch (_: java.io.IOException) {
            }
            assertTrue(tmp.root.resolve("a.apk.part").length() in 1 until bytes.size.toLong())
            client.download(apk, target) { _, _ -> }
            assertArrayEquals(bytes, target.readBytes())
            assertTrue(server.requests.last(), server.requests.last().startsWith("a.apk bytes="))
        }
    }

    @Test
    fun aWrongFileIsDeletedNotInstalled() = runBlocking {
        val bytes = Random(9).nextBytes(10_000)
        TinyHttpServer(mutableMapOf("a.apk" to bytes)).use { server ->
            val target = tmp.root.resolve("a.apk")
            // Bad SHA-256.
            try {
                client.download(ApkEntry("a.apk", server.baseUrl + "a.apk", bytes.size.toLong(), "0".repeat(64)), target) { _, _ -> }
                fail("expected a checksum error")
            } catch (_: UpdateIntegrityException) {
            }
            assertFalse(target.exists())
            assertFalse(tmp.root.resolve("a.apk.part").exists())
            // Longer than update.json says: stopped while it streams.
            try {
                client.download(ApkEntry("a.apk", server.baseUrl + "a.apk", 5_000, sha256(bytes.copyOf(5_000))), target) { _, _ -> }
                fail("expected a size error")
            } catch (_: UpdateIntegrityException) {
            }
            assertFalse(target.exists())
            // Missing on the server.
            try {
                client.download(ApkEntry("b.apk", server.baseUrl + "b.apk", 10, "0".repeat(64)), tmp.root.resolve("b.apk")) { _, _ -> }
                fail("expected HTTP 404")
            } catch (e: UpdateHttpException) {
                assertEquals(404, e.code)
            }
        }
    }
    @Test
    fun aNewerBuildAtTheSameUrlIsRefusedAtOnceAndLeavesNoPartialFile() = runBlocking {
        val offered = Random(10).nextBytes(300_000)
        val newer = Random(11).nextBytes(310_000)
        val files = mutableMapOf("a.apk" to offered)
        TinyHttpServer(files).use { server ->
            val apk = ApkEntry("a.apk", server.baseUrl + "a.apk", offered.size.toLong(), sha256(offered))
            val target = tmp.root.resolve("a.apk")
            val part = tmp.root.resolve("a.apk.part")
            // Half of the offered build is on the phone, then CI publishes a newer build at the same URL.
            server.truncate = "a.apk" to 100_000
            server.truncateTimes.set(1)
            try {
                client.download(apk, target) { _, _ -> }
                fail("expected the cut connection to fail")
            } catch (_: java.io.IOException) {
            }
            assertTrue(part.length() in 1 until offered.size.toLong())
            files["a.apk"] = newer
            // Resumed: Content-Range says the whole file is another size.
            try {
                client.download(apk, target) { _, _ -> }
                fail("expected a size error")
            } catch (e: UpdateIntegrityException) {
                assertTrue(e.message, e.message!!.contains("310000"))
            }
            assertFalse("never resumed from another build's bytes", part.exists())
            assertFalse(target.exists())
            // From the start: Content-Length says the same.
            try {
                client.download(apk, target) { _, _ -> }
                fail("expected a size error")
            } catch (_: UpdateIntegrityException) {
            }
            assertFalse(part.exists())
        }
    }

    @Test
    fun aSameSizeNewerBuildFailsItsChecksumAndLeavesNoPartialFile() = runBlocking {
        val offered = Random(12).nextBytes(200_000)
        val newer = Random(13).nextBytes(200_000)
        val files = mutableMapOf("a.apk" to offered)
        TinyHttpServer(files).use { server ->
            val apk = ApkEntry("a.apk", server.baseUrl + "a.apk", offered.size.toLong(), sha256(offered))
            val target = tmp.root.resolve("a.apk")
            server.truncate = "a.apk" to 50_000
            server.truncateTimes.set(1)
            runCatching { client.download(apk, target) { _, _ -> } }
            files["a.apk"] = newer
            try {
                client.download(apk, target) { _, _ -> }
                fail("expected a checksum error")
            } catch (_: UpdateIntegrityException) {
            }
            assertFalse(tmp.root.resolve("a.apk.part").exists())
            assertFalse(target.exists())
        }
    }

    @Test
    fun theWholeSizeOfARangeAnswer() {
        assertEquals(300L, UpdateClient.rangeTotal("bytes 100-299/300"))
        assertEquals(null, UpdateClient.rangeTotal("bytes 100-299/*"))
        assertEquals(null, UpdateClient.rangeTotal(null))
    }
}
