package org.orbitmaps.app.i18n

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

/**
 * Every translated strings.xml (values-<lang>) must carry exactly the keys of the
 * default values/strings.xml: no key missing (that would fall back to English at
 * runtime, but silently) and no stray key (a typo, or a key removed from the
 * default). A pure-JVM test so it runs without the Android toolchain.
 *
 * Also guards the resource rules that the XML parser does not: an Android string
 * value may not contain an unescaped apostrophe, and none may be blank.
 */
class StringResourcesTest {
    private val resDir: File =
        listOf(File("src/main/res"), File("app/src/main/res")).first { it.isDirectory }

    /** The translated locales the app ships (mirrors ui/AppLocale.supported minus English). */
    private val expectedLocales = setOf("hi", "es", "fr", "de", "pt", "ar", "zh", "ja", "ru", "id")

    private fun keysOf(file: File): Map<String, String> {
        val doc = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(file)
        val nodes = doc.getElementsByTagName("string")
        val out = LinkedHashMap<String, String>()
        for (i in 0 until nodes.length) {
            val e = nodes.item(i) as Element
            out[e.getAttribute("name")] = e.textContent
        }
        return out
    }

    private fun localeDir(lang: String) = File(resDir, "values-$lang")

    @Test
    fun everyLocaleHasExactlyTheDefaultKeys() {
        val base = keysOf(File(resDir, "values/strings.xml")).keys
        assertTrue("default strings.xml has no keys", base.isNotEmpty())
        for (lang in expectedLocales) {
            val file = File(localeDir(lang), "strings.xml")
            assertTrue("missing $file", file.isFile)
            val keys = keysOf(file).keys
            assertEquals("$lang: key set differs from the default", base, keys)
        }
    }

    @Test
    fun noValueIsBlankOrHasAnUnescapedApostrophe() {
        val files = buildList {
            add(File(resDir, "values/strings.xml"))
            expectedLocales.forEach { add(File(localeDir(it), "strings.xml")) }
        }
        for (file in files) {
            for ((name, value) in keysOf(file)) {
                assertTrue("${file.parentFile.name}/$name is blank", value.isNotBlank())
                // aapt rejects a bare apostrophe; it must be written \' in the resource.
                assertFalse("${file.parentFile.name}/$name has an unescaped apostrophe", value.contains('\''))
            }
        }
    }

    @Test
    fun everyShippedLocaleDirIsExpected() {
        val present = resDir.listFiles { f -> f.isDirectory && f.name.startsWith("values-") }
            .orEmpty()
            .map { it.name.removePrefix("values-") }
            .filter { File(resDir, "values-$it/strings.xml").isFile }
            .toSet()
        assertEquals("the set of translated locales changed", expectedLocales, present)
    }
}
