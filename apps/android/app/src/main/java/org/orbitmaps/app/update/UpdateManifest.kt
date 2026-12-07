package org.orbitmaps.app.update

import org.json.JSONException
import org.json.JSONObject

/** One APK of a build on offer, for one ABI. */
data class ApkEntry(val name: String, val url: String, val bytes: Long, val sha256: String)

/**
 * update.json, published by CI next to the APKs: the test channel's on the android-test-latest
 * pre-release (.github/workflows/android.yml), the official one on each release
 * (.github/workflows/release.yml, which also writes "signer"); infra/scripts/update_manifest.py:
 *
 *     {"v":1, "channel":"beta", "versionCode":457, "versionName":"0.1.0-1a2b3c4-test-signed",
 *      "commit":"1a2b3c4", "published":"2026-11-29T10:00:00Z", "notes":"…", "package":"org.orbitmaps.app.beta",
 *      "apks":{"arm64-v8a":{"name":"orbit-arm64-v8a.apk","url":"https://…","bytes":40123456,"sha256":"…"}, …}}
 *
 * Unknown fields are ignored (later versions of the file may add some). An APK
 * entry with a missing or bad field is left out rather than failing the file:
 * the other ABIs stay installable. Plain Kotlin over org.json, unit-tested.
 */
data class UpdateManifest(
    val versionCode: Int,
    val versionName: String,
    val channel: String,
    val commit: String,
    /** ISO 8601 UTC, as written by CI; shown as it is (date part). */
    val published: String,
    /** One paragraph, from CHANGELOG.md's Unreleased section. */
    val notes: String,
    /** ABI → APK, in the file's order. */
    val apks: Map<String, ApkEntry>,
    /** The applicationId of the APKs ("package" in the file); null in a file written before it existed. */
    val packageName: String? = null,
    /**
     * SHA-256 of the APKs' signing certificate, lower-case hex ("signer" in the file); null in a
     * file that does not give one (the test channel, or an official file written before it existed).
     */
    val signer: String? = null,
) {
    /** The APK for this phone: the first of [supportedAbis] (Build.SUPPORTED_ABIS, preferred first) the file has. */
    fun apkFor(supportedAbis: List<String>): Pair<String, ApkEntry>? =
        supportedAbis.firstNotNullOfOrNull { abi -> apks[abi]?.let { abi to it } }

    /** The same file again (kept on the phone so the offer survives a restart without a new check). */
    fun toJson(): String = JSONObject().apply {
        put("v", VERSION)
        put("channel", channel)
        put("versionCode", versionCode)
        put("versionName", versionName)
        put("commit", commit)
        put("published", published)
        put("notes", notes)
        if (packageName != null) put("package", packageName)
        if (signer != null) put("signer", signer)
        put("apks", JSONObject().apply {
            for ((abi, a) in apks) {
                put(abi, JSONObject().put("name", a.name).put("url", a.url).put("bytes", a.bytes).put("sha256", a.sha256))
            }
        })
    }.toString()

    companion object {
        const val VERSION = 1

        /** Longest notes kept (the dialog scrolls; the CI script trims them already). */
        const val MAX_NOTES = 2_000

        private val SHA256 = Regex("[0-9a-fA-F]{64}")
        private val PACKAGE = Regex("[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z][A-Za-z0-9_]*)+")
        private val ABI = Regex("[a-z0-9_-]{1,32}")
        private val APK_NAME = Regex("[A-Za-z0-9][A-Za-z0-9._-]*\\.apk")

        /** Throws [UpdateFormatException] for a file that is not an update.json Orbit can read. */
        fun parse(text: String): UpdateManifest {
            val doc = try {
                JSONObject(text)
            } catch (e: JSONException) {
                throw UpdateFormatException("update.json is not valid JSON")
            }
            val v = doc.optInt("v", -1)
            if (v != VERSION) throw UpdateFormatException("update.json version $v is not supported (this build reads $VERSION)")
            val code = doc.opt("versionCode")
            val versionCode = (code as? Number)?.toLong()?.takeIf { it in 1..Int.MAX_VALUE }?.toInt()
                ?: throw UpdateFormatException("update.json has no valid versionCode")
            val apks = LinkedHashMap<String, ApkEntry>()
            val list = doc.optJSONObject("apks")
            if (list != null) {
                for (abi in list.keys()) {
                    if (!ABI.matches(abi)) continue
                    val e = list.optJSONObject(abi) ?: continue
                    entry(e)?.let { apks[abi] = it }
                }
            }
            return UpdateManifest(
                versionCode = versionCode,
                versionName = doc.optString("versionName").trim().ifEmpty { "build $versionCode" }.take(80),
                channel = doc.optString("channel").trim().take(32),
                commit = doc.optString("commit").trim().take(40),
                published = doc.optString("published").trim().take(40),
                notes = doc.optString("notes").trim().take(MAX_NOTES),
                apks = apks,
                packageName = doc.optString("package").trim().take(255).takeIf { PACKAGE.matches(it) },
                signer = signer(doc.optString("signer")),
            )
        }

        /** "ab:cd:…" or "abcd…" (64 hex digits) to lower-case hex without colons; null for anything else. */
        fun signer(value: String?): String? =
            value?.trim()?.replace(":", "")?.takeIf { SHA256.matches(it) }?.lowercase()

        private fun entry(e: JSONObject): ApkEntry? {
            val name = e.optString("name").takeIf { APK_NAME.matches(it) } ?: return null
            val url = e.optString("url").trim()
            if (!(url.startsWith("https://") || url.startsWith("http://"))) return null
            val bytes = (e.opt("bytes") as? Number)?.toLong()?.takeIf { it > 0 } ?: return null
            val sha = e.optString("sha256").takeIf { SHA256.matches(it) }?.lowercase() ?: return null
            return ApkEntry(name, url, bytes, sha)
        }
    }
}

class UpdateFormatException(message: String) : Exception(message)
