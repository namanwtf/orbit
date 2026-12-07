package org.orbitmaps.app.update

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.File
import java.io.IOException

class UpdateDownloadTest {
    private fun apk(code: Int) = ApkEntry("orbit-arm64-v8a.apk", "https://example.invalid/android-test-latest/orbit-arm64-v8a.apk", 1_000L + code, "$code".padStart(64, '0'))

    private fun manifest(code: Int) = UpdateManifest(code, "0.1.0-$code", "test", "abc$code", "2026-11-29T12:00:00Z", "", mapOf("arm64-v8a" to apk(code)))

    private fun target(code: Int) = File("orbit-$code-arm64-v8a.apk")

    /** Stands in for UpdateClient.download: the server holds build [serving]; any other build fails its checks. */
    private class FakeServer(val serving: Int) {
        val asked = mutableListOf<Int>()
        suspend fun download(apk: ApkEntry, target: File): File {
            val code = apk.bytes.toInt() - 1_000
            asked += code
            if (code != serving) throw UpdateIntegrityException("${apk.name}: expected ${apk.bytes} B, got another build")
            return target
        }
    }

    private fun downloader(server: FakeServer, recheck: suspend () -> UpdateManifest?, checks: MutableList<Unit> = mutableListOf()) = UpdateDownload(
        download = server::download,
        recheck = { checks += Unit; recheck() },
        apkFor = { m -> m.apks["arm64-v8a"]?.let { it to target(m.versionCode) } },
    )

    @Test
    fun theOfferedBuildIsDownloadedWithoutASecondCheck() = runBlocking {
        val server = FakeServer(serving = 100)
        val checks = mutableListOf<Unit>()
        val r = downloader(server, { manifest(101) }, checks).run(100, apk(100), target(100))
        assertEquals(target(100), r.file)
        assertNull(r.newer)
        assertEquals(0, checks.size)
    }

    @Test
    fun aNewerBuildAtTheSameUrlIsCheckedOnceAndDownloaded() = runBlocking {
        val server = FakeServer(serving = 102)
        val checks = mutableListOf<Unit>()
        val r = downloader(server, { manifest(102) }, checks).run(100, apk(100), target(100))
        assertEquals(target(102), r.file)
        assertEquals(102, r.newer!!.versionCode)
        assertEquals(listOf(100, 102), server.asked)
        assertEquals(1, checks.size)
    }

    @Test
    fun noNewerOfferMeansTheOriginalError() = runBlocking {
        val server = FakeServer(serving = 102)
        // The same build again, Private mode (no check allowed: null), and a failed check.
        for (recheck in listOf<suspend () -> UpdateManifest?>({ manifest(100) }, { null }, { throw IOException("no connection") })) {
            try {
                downloader(server, recheck).run(100, apk(100), target(100))
                fail("expected the checksum error")
            } catch (e: UpdateIntegrityException) {
                assertTrue(e.message!!.contains("another build"))
            }
        }
        // Never a second download without a newer offer.
        assertEquals(listOf(100, 100, 100), server.asked)
    }

    @Test
    fun theNewerBuildFailingItsChecksIsNotRetriedAgain() = runBlocking {
        // update.json says 102 but the server already has 103: one re-check only, then the error.
        val server = FakeServer(serving = 103)
        val checks = mutableListOf<Unit>()
        try {
            downloader(server, { manifest(102) }, checks).run(100, apk(100), target(100))
            fail("expected the checksum error")
        } catch (_: UpdateIntegrityException) {
        }
        assertEquals(listOf(100, 102), server.asked)
        assertEquals(1, checks.size)
    }

    @Test
    fun otherErrorsAreNotRetried() = runBlocking {
        val checks = mutableListOf<Unit>()
        val d = UpdateDownload(
            download = { _, _ -> throw UpdateHttpException(503, "HTTP 503") },
            recheck = { checks += Unit; manifest(102) },
            apkFor = { m -> m.apks.values.first() to target(m.versionCode) },
        )
        try {
            d.run(100, apk(100), target(100))
            fail("expected HTTP 503")
        } catch (e: UpdateHttpException) {
            assertEquals(503, e.code)
        }
        assertEquals(0, checks.size)
    }

    @Test
    fun aNewerBuildWithoutAnApkForThisPhoneKeepsTheError() = runBlocking {
        val server = FakeServer(serving = 102)
        val d = UpdateDownload(server::download, { manifest(102) }, apkFor = { null })
        try {
            d.run(100, apk(100), target(100))
            fail("expected the checksum error")
        } catch (_: UpdateIntegrityException) {
        }
        assertEquals(listOf(100), server.asked)
    }

    @Test
    fun theResultIsTheCheckedFile() = runBlocking {
        val file = File("x.apk")
        val r = UpdateDownload({ _, _ -> file }, { null }, { null }).run(1, apk(1), target(1))
        assertSame(file, r.file)
    }

    @Test
    fun anOlderReleasesGoneLinkReadsUpdateJsonAgain() = runBlocking {
        // A saved offer for 101 names a URL that is gone (404 or 410) since 102 was published.
        for (code in listOf(404, 410)) {
            val asked = mutableListOf<Int>()
            val checks = mutableListOf<Unit>()
            val d = UpdateDownload(
                download = { a, t ->
                    val v = a.bytes.toInt() - 1_000
                    asked += v
                    if (v == 101) throw UpdateHttpException(code, "HTTP $code") else t
                },
                recheck = { checks += Unit; manifest(102) },
                apkFor = { m -> m.apks["arm64-v8a"]?.let { it to target(m.versionCode) } },
            )
            val r = d.run(101, apk(101), target(101))
            assertEquals(target(102), r.file)
            assertEquals(102, r.newer!!.versionCode)
            assertEquals(listOf(101, 102), asked)
            assertEquals(1, checks.size)
        }
    }

    @Test
    fun aGoneLinkWithNothingNewerKeepsTheHttpError() = runBlocking {
        val d = UpdateDownload(
            download = { _, _ -> throw UpdateHttpException(404, "HTTP 404") },
            recheck = { manifest(101) },
            apkFor = { m -> m.apks.values.first() to target(m.versionCode) },
        )
        try {
            d.run(101, apk(101), target(101))
            fail("expected HTTP 404")
        } catch (e: UpdateHttpException) {
            assertEquals(404, e.code)
        }
        assertTrue(UpdateDownload.gone(404))
        assertTrue(UpdateDownload.gone(410))
        assertFalse(UpdateDownload.gone(503))
        assertFalse(UpdateDownload.gone(403))
    }
}
