package org.orbitmaps.app.update

/**
 * One versionCode per ABI (app/build.gradle.kts, abiVersionDigits; docs/fdroid.md). A
 * release has one base code, the literal versionCode in defaultConfig (update.json's
 * "versionCode", BuildConfig.BASE_VERSION_CODE), and each ABI's APK is installed with
 * base * 10 + the ABI's digit. Releases before the scheme installed the base code itself,
 * at most [LAST_SHARED_CODE].
 *
 * The updater compares base codes only ([UpdatePolicy.isNewer] with BuildConfig.BASE_VERSION_CODE,
 * never the installed per-ABI code): an install from before the scheme compares its own
 * code (a base code) with update.json's base code and still sees each newer release;
 * Android then installs the per-ABI APK, whose code is higher still. Plain
 * Kotlin, unit-tested; the digits must match the build script, update_manifest.py and the
 * release workflows (infra/scripts/test_android_workflow.py checks them).
 */
object VersionCodes {
    const val STEP = 10

    /** The highest versionCode shipped before per-ABI codes: every release shared it across ABIs. */
    const val LAST_SHARED_CODE = 58

    /** ABI to digit, in the build script's order: a phone that runs several ABIs prefers the highest. */
    val ABI_DIGITS: Map<String, Int> = linkedMapOf("armeabi-v7a" to 1, "arm64-v8a" to 2, "x86_64" to 3)

    /** The versionCode of [abi]'s APK of release [base], or null for an ABI Orbit does not build. */
    fun forAbi(base: Int, abi: String): Int? = ABI_DIGITS[abi]?.let { base * STEP + it }
}
