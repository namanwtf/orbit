package org.orbitmaps.app.update

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.orbitmaps.app.BuildConfig

class VersionCodesTest {
    private val sha = "a".repeat(64)

    /** update.json of release [base] as the release workflow writes it: base code on top, the per-ABI code in each APK. */
    private fun manifest(base: Int) = UpdateManifest.parse(
        """{"v":1,"channel":"release","versionCode":$base,"versionName":"1.1.$base","package":"org.orbitmaps.app",
           "apks":{${VersionCodes.ABI_DIGITS.keys.joinToString(",") { abi ->
            """"$abi":{"name":"orbit-1.1.$base-$abi.apk","url":"https://example.org/orbit-$abi.apk","bytes":10,"sha256":"$sha","versionCode":${VersionCodes.forAbi(base, abi)}}"""
        }}}}""",
    )

    @Test
    fun eachAbiGetsItsOwnCodeFromTheBase() {
        assertEquals(581, VersionCodes.forAbi(58, "armeabi-v7a"))
        assertEquals(582, VersionCodes.forAbi(58, "arm64-v8a"))
        assertEquals(583, VersionCodes.forAbi(58, "x86_64"))
        assertEquals(592, VersionCodes.forAbi(59, "arm64-v8a"))
        assertNull(VersionCodes.forAbi(58, "mips"))
        // One code per APK of a release, so a store can list all three.
        assertEquals(3, VersionCodes.ABI_DIGITS.keys.map { VersionCodes.forAbi(60, it) }.toSet().size)
    }

    @Test
    fun arm64IsPreferredOverArm32OnAPhoneThatRunsBoth() {
        assertTrue(VersionCodes.forAbi(59, "arm64-v8a")!! > VersionCodes.forAbi(59, "armeabi-v7a")!!)
    }

    @Test
    fun everyPerAbiCodeIsAboveEveryCodeShippedBefore() {
        // Releases up to 1.1.47 installed one shared code, at most 58. Android only installs a higher one.
        for (base in VersionCodes.LAST_SHARED_CODE..VersionCodes.LAST_SHARED_CODE + 50) {
            for (abi in VersionCodes.ABI_DIGITS.keys) {
                assertTrue("$base $abi", VersionCodes.forAbi(base, abi)!! > VersionCodes.LAST_SHARED_CODE)
            }
        }
        // And the next release's codes are above this release's, for every pair of ABIs.
        val now = VersionCodes.ABI_DIGITS.keys.maxOf { VersionCodes.forAbi(59, it)!! }
        val next = VersionCodes.ABI_DIGITS.keys.minOf { VersionCodes.forAbi(60, it)!! }
        assertTrue(next > now)
    }

    @Test
    fun anInstallFromBeforeTheSchemeStillSeesTheNextRelease() {
        // 1.1.47 compares its installed code (58, no ABI digit) with update.json's base code.
        assertTrue(UpdatePolicy.offerable(manifest(59), 58, "org.orbitmaps.app"))
        assertFalse(UpdatePolicy.offerable(manifest(58), 58, "org.orbitmaps.app"))
        // The APK it then installs has a code Android accepts over 58.
        val (abi, _) = manifest(59).apkFor(listOf("arm64-v8a", "armeabi-v7a"))!!
        assertTrue(VersionCodes.forAbi(59, abi)!! > 58)
    }

    @Test
    fun aNewInstallComparesItsBaseCodeNotItsPerAbiCode() {
        // Installed: release 59, arm64 APK (592). Compared as 59: the same release is not newer, the next one is.
        assertFalse(UpdatePolicy.offerable(manifest(59), 59, "org.orbitmaps.app"))
        assertTrue(UpdatePolicy.offerable(manifest(60), 59, "org.orbitmaps.app"))
        // Comparing the per-ABI code would hide every later release: 60 < 592.
        assertFalse(UpdatePolicy.isNewer(60, VersionCodes.forAbi(59, "arm64-v8a")!!))
    }

    @Test
    fun thePerAbiCodeInUpdateJsonIsIgnoredByTheParser() {
        // An older app reads the same file: an unknown field in an APK entry leaves the entry usable.
        val m = manifest(59)
        assertEquals(59, m.versionCode)
        assertEquals(VersionCodes.ABI_DIGITS.keys, m.apks.keys)
    }

    @Test
    fun theUpdaterComparesTheBuildsBaseCode() {
        assertEquals(BuildConfig.BASE_VERSION_CODE, Updates.INSTALLED_CODE)
    }
}
