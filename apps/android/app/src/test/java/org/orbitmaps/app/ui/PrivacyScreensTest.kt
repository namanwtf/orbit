package org.orbitmaps.app.ui

import android.content.ClipDescription
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class PrivacyScreensTest {
    @Test
    fun recentsPreviewIsBlankOnlyInPrivateModeOnAndroid13AndLater() {
        assertEquals(false, RecentsPreview.screenshotEnabled(privateMode = true, sdk = 33))
        assertEquals(false, RecentsPreview.screenshotEnabled(privateMode = true, sdk = 36))
        assertEquals(true, RecentsPreview.screenshotEnabled(privateMode = false, sdk = 33))
        // Before Android 13 there is no switch: nothing is changed.
        assertNull(RecentsPreview.screenshotEnabled(privateMode = true, sdk = 32))
        assertNull(RecentsPreview.screenshotEnabled(privateMode = false, sdk = 26))
    }

    private val sources: List<File> by lazy {
        val root = listOf(File("src/main/java"), File("app/src/main/java")).first { it.isDirectory }
        root.walkTopDown().filter { it.isFile && it.extension == "kt" }.toList()
    }

    @Test
    fun screenshotsStayAllowed() {
        // Bug reports need screenshots: the recents card is hidden, the screen is not secured.
        for (f in sources) assertFalse(f.name, "FLAG_SECURE" in f.readText())
        assertTrue(sources.any { "setRecentsScreenshotEnabled" in it.readText() })
    }

    @Test
    fun copiesAreMarkedSensitive() {
        assertEquals(ClipDescription.EXTRA_IS_SENSITIVE, SensitiveClipboard.EXTRA_IS_SENSITIVE)
        assertEquals("android.content.extra.IS_SENSITIVE", SensitiveClipboard.EXTRA_IS_SENSITIVE)
    }

    @Test
    fun everyCopyGoesThroughTheSensitiveClipboard() {
        val copying = sources.filter { f ->
            val text = f.readText()
            "setPrimaryClip" in text || "LocalClipboard" in text || "ClipEntry" in text
        }.map { it.name }
        assertEquals(listOf("SensitiveClipboard.kt"), copying)
        assertTrue(sources.single { it.name == "PlaceCardExtras.kt" }.readText().contains("SensitiveClipboard.copy("))
    }
}
