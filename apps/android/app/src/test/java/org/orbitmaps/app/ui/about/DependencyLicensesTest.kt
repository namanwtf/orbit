package org.orbitmaps.app.ui.about

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.File

/**
 * Checks the licence list generated from this variant's runtime classpath
 * (orbitLicenses<Variant>, tools/licenses/licenses.gradle.kts). Fails the build
 * when a runtime dependency has no recognised licence, or a licence whose full
 * text is not bundled in assets/licenses.
 */
class DependencyLicensesTest {

    private val json: File by lazy {
        val path = System.getProperty("orbit.licenses.json")
            ?: fail("orbit.licenses.json is not set: run the tests through Gradle (testDebugUnitTest)") as Nothing
        File(path).also { assertTrue("missing generated licence list $it", it.isFile) }
    }

    private val texts: File by lazy {
        File(System.getProperty("orbit.licenses.texts") ?: "src/main/assets/licenses")
    }

    private val list: DependencyList by lazy { DependencyList.parse(json.readText()) }

    @Test
    fun everyRuntimeDependencyHasARecognisedLicence() {
        val bad = list.dependencies.filter { d ->
            !d.recognised || d.spdx == null || d.use.isEmpty() || d.use.any { LicenseTexts[it] == null }
        }
        if (bad.isNotEmpty()) {
            fail(
                "Runtime dependencies without a recognised licence (check the POM, then extend spdxOf() in " +
                    "tools/licenses/licenses.gradle.kts or bundle the licence text):\n  " +
                    bad.joinToString("\n  ") { "${it.coordinates}: ${it.spdx ?: "unknown"}" },
            )
        }
    }

    @Test
    fun listCoversTheMainLibraries() {
        assertTrue("suspiciously short list: ${list.dependencies.size}", list.dependencies.size >= 50)
        val coords = list.dependencies.map { "${it.group}:${it.name}" }.toSet()
        for (c in listOf(
            "org.maplibre.gl:android-sdk-opengl",
            "com.stadiamaps.ferrostar:core",
            "io.github.rallista:valhalla-mobile",
            "com.squareup.okhttp3:okhttp",
            "org.jetbrains.kotlin:kotlin-stdlib",
            "androidx.compose.runtime:runtime",
            "org.orbitmaps:search-core",
            "org.orbitmaps:guidance-core",
            "org.orbitmaps:transit-core",
            // Packaged by core library desugaring, not by the runtime classpath.
            "com.android.tools:desugar_jdk_libs",
        )) {
            assertTrue("$c is missing from the licence list", c in coords)
        }
        assertFalse("a BOM is not a component of the APK", coords.any { it.endsWith("-bom") })
    }

    @Test
    fun knownLicencesAreReadCorrectly() {
        fun use(coord: String) = list.dependencies.first { "${it.group}:${it.name}" == coord }.use
        assertEquals(listOf("BSD-2-Clause"), use("org.maplibre.gl:android-sdk-opengl"))
        assertEquals(listOf("BSD-3-Clause"), use("com.stadiamaps.ferrostar:core"))
        assertEquals(listOf("MIT"), use("io.github.rallista:valhalla-mobile"))
        assertEquals(listOf("Apache-2.0"), use("com.squareup.okhttp3:okhttp"))
        assertEquals(listOf("GPL-2.0-with-classpath-exception"), use("com.android.tools:desugar_jdk_libs"))
        val orbit = list.dependencies.filter { it.orbit }
        assertEquals(3, orbit.size)
        assertTrue(orbit.all { it.use == listOf(LicenseTexts.ORBIT) })
    }

    @Test
    fun everyComponentHasACopyrightNotice() {
        // MIT, BSD and ISC require the component's own notice next to the licence text; the
        // generator always finds one (artifact licence file, POM, or the project's contributors).
        val bad = list.dependencies.filter { d -> d.copyright.isEmpty() || d.copyright.any { !it.startsWith("Copyright") } }
        if (bad.isNotEmpty()) {
            fail("Components without a copyright notice:\n  " + bad.joinToString("\n  ") { "${it.coordinates}: ${it.copyright}" })
        }
        for (d in list.dependencies) {
            assertTrue("${d.coordinates}: ${d.copyrightFrom}", d.copyrightFrom in setOf("artifact", "pom", "project"))
        }
        for (id in listOf("MIT", "BSD-2-Clause", "BSD-3-Clause", "ISC")) {
            assertTrue("$id lists the notices on its page", LicenseTexts[id]!!.listsNotices)
        }
        assertFalse(LicenseTexts[LicenseTexts.ORBIT]!!.listsNotices)
    }

    @Test
    fun copyrightNoticesComeFromTheArtifactThenThePom() {
        fun dep(coord: String) = list.dependencies.first { "${it.group}:${it.name}" == coord }
        // desugar_jdk_libs_configuration ships a LICENSE file in its jar.
        val r8 = dep("com.android.tools:desugar_jdk_libs_configuration")
        assertEquals("artifact", r8.copyrightFrom)
        assertEquals(listOf("Copyright (c) 2016, the R8 project authors."), r8.copyright)
        // MapLibre has no licence file in its AAR: the POM's developer, plus Mapbox (extraNotices).
        val maplibre = dep("org.maplibre.gl:android-sdk-opengl")
        assertEquals("pom", maplibre.copyrightFrom)
        assertEquals(listOf("Copyright (c) MapLibre", "Copyright (c) Mapbox"), maplibre.copyright)
        assertEquals("pom", dep("androidx.compose.runtime:runtime").copyrightFrom)
        assertTrue(dep("io.github.rallista:valhalla-mobile").copyright.single().contains("Rallista"))
        assertTrue(list.dependencies.filter { it.orbit }.all { it.copyright == listOf("Copyright (c) Orbit contributors") })
        // No line of licence terms is mistaken for a notice.
        val lines = list.dependencies.flatMap { it.copyright }
        assertFalse(lines.toString(), lines.any { "copyright notice" in it.lowercase() || "[yyyy]" in it || "copyright owner" in it })
    }

    @Test
    fun dualLicensedJnaIsUsedUnderApache() {
        val jna = list.dependencies.firstOrNull { it.group == "net.java.dev.jna" && it.name == "jna" } ?: return
        assertTrue(jna.spdx!!, " OR " in jna.spdx!!)
        assertEquals(listOf("Apache-2.0"), jna.use)
    }

    @Test
    fun everyBundledLicenceHasItsText() {
        for (l in LicenseTexts.all) {
            val f = File(texts, "${l.id}.txt")
            assertTrue("missing licence text $f", f.isFile)
            assertTrue("licence text $f is too short", f.readText().length > 500)
            assertEquals("licenses/${l.id}.txt", l.asset)
        }
        // No stray texts the screen cannot show.
        val ids = LicenseTexts.all.map { it.id }.toSet()
        val files = texts.listFiles { f -> f.name.endsWith(".txt") }.orEmpty().map { it.name.removeSuffix(".txt") }.toSet()
        assertEquals(ids, files)
        // The texts are licence texts, not placeholders.
        assertTrue(File(texts, "Apache-2.0.txt").readText().startsWith("Apache License"))
        assertTrue(File(texts, "OFL-1.1.txt").readText().contains("SIL OPEN FONT LICENSE"))
        assertTrue(File(texts, "GPL-2.0-with-classpath-exception.txt").readText().contains("\"CLASSPATH\" EXCEPTION"))
        assertFalse(File(texts, "MIT.txt").readText().contains("<year>"))
        // The terms only: each component's own notice is listed above them on the licence page.
        for (id in listOf("MIT", "BSD-2-Clause", "BSD-3-Clause", "ISC")) {
            assertFalse(id, File(texts, "$id.txt").readText().contains("copyright holders named"))
        }
    }

    @Test
    fun commitIsAShortHashOrEmpty() {
        assertNotNull(list.commit)
        assertTrue(list.commit, list.commit.isEmpty() || list.commit.matches(Regex("[0-9a-f]{7,12}")))
    }
}
