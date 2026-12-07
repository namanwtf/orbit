package org.orbitmaps.app.ui.theme

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Text is drawn in the text inks, read from the sources: the plain `accent`,
 * `warning`, `danger` and `good` are for route lines, rings and other large
 * marks, and on the day theme's light panels they are below 4.5:1 as text
 * (see [OrbitContrastTest] and docs/accessibility.md). A `Text(...)` call that
 * colours its words with one of them should use `accentInk`, `warningInk`,
 * `dangerInk` or `goodInk` instead.
 */
class TextInkTest {
    private val root = listOf(File("src/main/java/org/orbitmaps/app"), File("app/src/main/java/org/orbitmaps/app")).first { it.isDirectory }

    /** A plain mark colour of the theme (`colors.accent`, `c.warning`…), not its `Ink`, `Fill` or `Deep` variant. */
    private val plain = Regex("""\b(?:colors|c|LocalOrbitColors\.current)\.(accent|warning|danger|good)\b(?![A-Za-z])""")

    /** The argument list of each `Text(` call in [source], with its line number. */
    private fun textCalls(source: String): List<Pair<Int, String>> {
        val out = ArrayList<Pair<Int, String>>()
        for (m in Regex("""\bText\(""").findAll(source)) {
            var i = m.range.last + 1
            var depth = 1
            while (depth > 0 && i < source.length) {
                when (source[i]) {
                    '(' -> depth++
                    ')' -> depth--
                }
                i++
            }
            val line = source.substring(0, m.range.first).count { it == '\n' } + 1
            out += line to source.substring(m.range.first, i)
        }
        return out
    }

    @Test
    fun textUsesTheInkTokensNotThePlainMarkColours() {
        val found = ArrayList<String>()
        root.walkTopDown().filter { it.isFile && it.extension == "kt" }.forEach { f ->
            for ((line, call) in textCalls(f.readText())) {
                plain.find(call)?.let { found += "${f.relativeTo(root)}:$line uses ${it.value} for text" }
            }
        }
        assertEquals(emptyList<String>(), found)
    }

    @Test
    fun theCheckFindsAPlainColourInATextCall() {
        val calls = textCalls("Text(\"Save\", color = colors.accent)\nText(\"Ok\", color = colors.accentInk, modifier = Modifier.padding(4.dp))")
        assertEquals(2, calls.size)
        assertTrue(plain.containsMatchIn(calls[0].second))
        assertTrue(!plain.containsMatchIn(calls[1].second))
    }
}
