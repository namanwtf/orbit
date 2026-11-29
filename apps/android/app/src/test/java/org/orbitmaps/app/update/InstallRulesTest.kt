package org.orbitmaps.app.update

import android.content.pm.PackageInstaller
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class InstallRulesTest {
    private val beta = "org.orbitmaps.app.beta"
    private val testKey = setOf("1".repeat(64))
    private val projectKey = setOf("2".repeat(64))

    @Test
    fun theSameKeyAndPackageUpdateInPlace() {
        assertEquals(SignatureMatch.SAME, InstallRules.compare(beta, testKey, beta, testKey))
        // A rotated key: the history holds the old certificate too.
        assertEquals(SignatureMatch.SAME, InstallRules.compare(beta, testKey, beta, testKey + projectKey))
        assertNull(InstallRules.refusal(SignatureMatch.SAME, beta, beta))
    }

    @Test
    fun anotherKeyOrPackageIsSaidPlainly() {
        assertEquals(SignatureMatch.OTHER_KEY, InstallRules.compare(beta, projectKey, beta, testKey))
        val key = InstallRules.refusal(SignatureMatch.OTHER_KEY, beta, beta)!!
        assertTrue(key, key.contains("different key"))
        // A debug build (org.orbitmaps.app.debug) cannot be updated by the test build.
        assertEquals(SignatureMatch.OTHER_PACKAGE, InstallRules.compare("org.orbitmaps.app.debug", testKey, beta, testKey))
        val pkg = InstallRules.refusal(SignatureMatch.OTHER_PACKAGE, "org.orbitmaps.app.debug", beta)!!
        assertTrue(pkg, pkg.contains("org.orbitmaps.app.debug") && pkg.contains(beta))
    }

    @Test
    fun unknownSignaturesAreLeftToTheInstaller() {
        assertEquals(SignatureMatch.UNKNOWN, InstallRules.compare(beta, testKey, null, emptySet()))
        assertEquals(SignatureMatch.UNKNOWN, InstallRules.compare(beta, emptySet(), beta, testKey))
        assertEquals(SignatureMatch.UNKNOWN, InstallRules.compare(beta, testKey, beta, emptySet()))
        assertNull(InstallRules.refusal(SignatureMatch.UNKNOWN, beta, beta))
    }

    @Test
    fun installerResultsReadAsSentences() {
        assertTrue(InstallRules.failureMessage(PackageInstaller.STATUS_FAILURE_CONFLICT, null).contains("different key"))
        assertEquals("Update cancelled. Tap Install to try again.", InstallRules.failureMessage(PackageInstaller.STATUS_FAILURE_ABORTED, "x"))
        assertEquals(
            "Update not installed: Not enough storage to install it. (INSTALL_FAILED_INSUFFICIENT_STORAGE)",
            InstallRules.failureMessage(PackageInstaller.STATUS_FAILURE_STORAGE, "INSTALL_FAILED_INSUFFICIENT_STORAGE"),
        )
        assertNotNull(InstallRules.failureMessage(12345, " "))
        assertEquals("Update not installed: The installer reported an error.", InstallRules.failureMessage(12345, " "))
    }
}
