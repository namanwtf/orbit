package org.orbitmaps.app.update

import android.content.pm.PackageInstaller

/** Whether the downloaded APK can replace the app on the phone. */
enum class SignatureMatch { SAME, OTHER_PACKAGE, OTHER_KEY, UNKNOWN }

/**
 * Install-time rules, plain Kotlin: does the downloaded APK update this app
 * (same package, same signing key), and what to tell the user for each
 * PackageInstaller result. The constants are compile-time ints, so this runs
 * on the JVM in tests.
 */
object InstallRules {
    /**
     * [installedCerts] / [apkCerts]: SHA-256 digests of the signing
     * certificates; empty when Android did not say (then the installer decides).
     */
    fun compare(installedPackage: String, installedCerts: Set<String>, apkPackage: String?, apkCerts: Set<String>): SignatureMatch = when {
        apkPackage == null -> SignatureMatch.UNKNOWN
        apkPackage != installedPackage -> SignatureMatch.OTHER_PACKAGE
        installedCerts.isEmpty() || apkCerts.isEmpty() -> SignatureMatch.UNKNOWN
        installedCerts.intersect(apkCerts).isEmpty() -> SignatureMatch.OTHER_KEY
        else -> SignatureMatch.SAME
    }

    /** Why the APK will not install over this app, or null when it can (or Android has to decide). */
    fun refusal(match: SignatureMatch, installedPackage: String, apkPackage: String?): String? = when (match) {
        SignatureMatch.SAME, SignatureMatch.UNKNOWN -> null
        SignatureMatch.OTHER_PACKAGE ->
            "This copy of Orbit is $installedPackage and the download is $apkPackage, a different app to Android, so it cannot " +
                "update this one. Install the test build from the release page instead."
        SignatureMatch.OTHER_KEY ->
            "The new test build is signed with a different key than the Orbit on this phone, so Android would refuse it. " +
                "To switch, uninstall this Orbit first (downloaded regions are deleted with it), then install the test build " +
                "from the release page."
    }

    /** The message for a PackageInstaller status that is not success or "waiting for you". */
    fun failureMessage(status: Int, detail: String?): String {
        val why = when (status) {
            PackageInstaller.STATUS_FAILURE_ABORTED -> return "Update cancelled. Tap Install to try again."
            PackageInstaller.STATUS_FAILURE_BLOCKED -> "Android blocked the install (a device policy or Play Protect)."
            PackageInstaller.STATUS_FAILURE_CONFLICT ->
                "It conflicts with the Orbit on this phone, usually because it is signed with a different key. " +
                    "Uninstall this Orbit first, then install the test build from the release page."
            PackageInstaller.STATUS_FAILURE_INCOMPATIBLE -> "It is not compatible with this phone."
            PackageInstaller.STATUS_FAILURE_INVALID -> "The APK is not valid."
            PackageInstaller.STATUS_FAILURE_STORAGE -> "Not enough storage to install it."
            else -> "The installer reported an error."
        }
        val extra = detail?.trim()?.takeIf { it.isNotEmpty() }?.let { " ($it)" } ?: ""
        return "Update not installed: $why$extra"
    }
}
