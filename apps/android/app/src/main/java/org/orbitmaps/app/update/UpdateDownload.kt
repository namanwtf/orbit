package org.orbitmaps.app.update

import kotlinx.coroutines.CancellationException
import java.io.File

/**
 * Downloads the offered APK, and copes with the test channel's rolling URL: every build is
 * published at the same address while the saved update.json (versionCode, size, SHA-256) is
 * only refreshed by the daily check, so after a newer push the file at the URL is not the
 * offered one and its size or checksum fails ([UpdateIntegrityException]; the client has
 * deleted the partial file by then). The official feed names each APK by its release tag, but
 * an offer saved from an update.json of an older release may still name a URL that is gone
 * once a newer release is out: HTTP 404 or 410 ([UpdateHttpException]) is handled the same way.
 *
 * Then update.json is read again, once ([recheck]: null when it may not go online, Private
 * mode included, or the check failed), and when it offers a build newer than the one that
 * failed, with an APK for this phone ([apkFor]), that one is downloaded instead (once, with
 * the same size and checksum checks). Otherwise the original error stands. Nothing that
 * failed a check is ever returned. Plain Kotlin: unit-tested with fakes.
 */
class UpdateDownload(
    private val download: suspend (apk: ApkEntry, target: File) -> File,
    private val recheck: suspend () -> UpdateManifest?,
    /** This phone's APK in [UpdateManifest] and the file to download it to, or null when there is none. */
    private val apkFor: (UpdateManifest) -> Pair<ApkEntry, File>?,
) {
    /** The checked file, and the newer update.json it belongs to when the offered build was replaced. */
    data class Result(val file: File, val newer: UpdateManifest?)

    suspend fun run(versionCode: Int, apk: ApkEntry, target: File): Result {
        val first = try {
            return Result(download(apk, target), null)
        } catch (e: UpdateIntegrityException) {
            e
        } catch (e: UpdateHttpException) {
            if (!gone(e.code)) throw e
            e
        }
        val m = try {
            recheck()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        } ?: throw first
        if (!UpdatePolicy.isNewer(m.versionCode, versionCode)) throw first
        val (next, nextTarget) = apkFor(m) ?: throw first
        return Result(download(next, nextTarget), m)
    }

    companion object {
        /** The file is not at its URL any more (an older release's link): worth reading update.json again. */
        fun gone(httpCode: Int): Boolean = httpCode == 404 || httpCode == 410
    }
}
